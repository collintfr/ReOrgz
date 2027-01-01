//! The server's own copy of the notes, in a Git repository.
//!
//! After each step, this copy is exactly what the remote repository holds. A change that can't be
//! pushed is taken back, so there is never anything to merge here.

use std::collections::{BTreeMap, HashMap};
use std::path::{Path, PathBuf};
use std::process::{Output, Stdio};
use std::time::Duration;

use anyhow::{Context, Result, anyhow, bail};
use orgzly::Document;
use rules::Notebook;
use rules::notebook::is_ours;
use tokio::process::Command;

use crate::config::Git;

/// A server that doesn't answer must not hold up the chat for long.
const PATIENCE: Duration = Duration::from_secs(60);

/// Looking further back takes too long.
pub const MOST_VERSIONS: usize = 200;

pub struct Notes {
    git: Git,
    dir: PathBuf,
    /// Notebooks by name, each with the id that Git gives its text.
    known: HashMap<String, Known>,
}

struct Known {
    id: String,
    is_utf8: bool,
    doc: Document,
}

#[derive(Debug, PartialEq, Eq)]
pub enum Saved {
    Done,
    /// Someone else pushed first. The change is gone, and the copy now has theirs.
    Behind,
}

/// Quotes text for the shell that Git starts.
fn quoted(path: &Path) -> String {
    format!("'{}'", path.display().to_string().replace('\'', r"'\''"))
}

/// Reads UTF-8. Older files that aren't UTF-8 still keep every byte.
fn decode(bytes: Vec<u8>) -> (String, bool) {
    match String::from_utf8(bytes) {
        Ok(text) => (text, true),
        Err(e) => (e.into_bytes().into_iter().map(char::from).collect(), false),
    }
}

fn encode(text: String, is_utf8: bool) -> Vec<u8> {
    let old = if is_utf8 { None } else { text.chars().map(|c| u8::try_from(c).ok()).collect() };
    old.unwrap_or_else(|| text.into_bytes())
}

impl Notes {
    /// Opens the copy in `dir`, or makes an empty one.
    pub async fn open(git: Git, dir: PathBuf) -> Result<Notes> {
        std::fs::create_dir_all(&dir).with_context(|| format!("can't make {}", dir.display()))?;
        let dir = dir.canonicalize()?;
        let notes = Notes { git, dir, known: HashMap::new() };
        if !notes.dir.join(".git").exists() {
            notes.run(&["init", "--quiet"]).await?;
        }
        notes.run(&["config", "remote.origin.url", &notes.git.url]).await?;
        notes.run(&["config", "remote.origin.fetch", "+refs/heads/*:refs/remotes/origin/*"]).await?;
        // Git must not change a byte, whatever the repository's own files ask for.
        let info = notes.dir.join(".git/info");
        std::fs::create_dir_all(&info)?;
        std::fs::write(info.join("attributes"), "* -text !eol !filter !ident !working-tree-encoding\n")?;
        notes.run(&["symbolic-ref", "HEAD", &format!("refs/heads/{}", notes.git.branch)]).await?;
        Ok(notes)
    }

    fn remote(&self) -> String {
        format!("refs/remotes/origin/{}", self.git.branch)
    }

    async fn try_run(&self, args: &[&str]) -> Result<Output> {
        let mut command = Command::new("git");
        command.current_dir(&self.dir).stdin(Stdio::null()).kill_on_drop(true);
        // Settings of the machine must not change what happens here.
        command.env("GIT_CONFIG_NOSYSTEM", "1").env("GIT_CONFIG_GLOBAL", "/dev/null").env("GIT_TERMINAL_PROMPT", "0").env("LC_ALL", "C");
        for name in ["GIT_DIR", "GIT_WORK_TREE", "GIT_INDEX_FILE"] {
            command.env_remove(name);
        }
        for setting in ["core.symlinks=false", "core.autocrlf=false", "core.quotePath=false", "core.hooksPath=/dev/null", "commit.gpgSign=false"] {
            command.args(["-c", setting]);
        }
        command.args(["-c", "user.name=Thoughty", "-c", "user.email=thoughty@localhost"]);
        if let Some(key) = &self.git.ssh_key_file {
            // Trust the server the first time, and refuse it if its key changes later.
            let known = quoted(&self.dir.with_file_name("known_hosts"));
            let options = "-o IdentitiesOnly=yes -o BatchMode=yes -o ConnectTimeout=20 -o StrictHostKeyChecking=accept-new";
            command.env("GIT_SSH_COMMAND", format!("ssh -F /dev/null -i {} {options} -o UserKnownHostsFile={known}", quoted(key)));
        }
        if let Some(file) = &self.git.password_file {
            // Git runs this to sign in. The password never shows in the list of running programs.
            let helper = r#"!f() { printf 'username=%s\npassword=%s\n' "$REORGZ_USER" "$(cat "$REORGZ_PASSWORD_FILE")"; }; f"#;
            command.args(["-c", "credential.helper=", "-c", &format!("credential.helper={helper}")]);
            command.env("REORGZ_USER", self.git.user.as_deref().unwrap_or("git")).env("REORGZ_PASSWORD_FILE", file);
        }
        let output = tokio::time::timeout(PATIENCE, command.args(args).output()).await;
        output.map_err(|_| anyhow!("the Git server didn't answer in time"))?.context("can't start Git")
    }

    async fn run(&self, args: &[&str]) -> Result<String> {
        let output = self.try_run(args).await?;
        if !output.status.success() {
            bail!("git {}: {}", args[0], String::from_utf8_lossy(&output.stderr).trim());
        }
        Ok(String::from_utf8_lossy(&output.stdout).trim().to_owned())
    }

    async fn id_of(&self, name: &str) -> Option<String> {
        self.run(&["rev-parse", "--verify", "--quiet", &format!("{name}^{{commit}}")]).await.ok()
    }

    /// The latest commit, or empty text in a new repository.
    pub async fn commit(&self) -> String {
        self.id_of("HEAD").await.unwrap_or_default()
    }

    /// Gets the latest notes.
    pub async fn pull(&mut self) -> Result<()> {
        self.run(&["fetch", "--quiet", "--prune", "origin"]).await?;
        self.reset().await
    }

    /// Makes the copy the same as the remote repository was at the last fetch.
    async fn reset(&self) -> Result<()> {
        if self.id_of(&self.remote()).await.is_some() {
            self.run(&["reset", "--quiet", "--hard", &self.remote()]).await?;
        } else {
            if !self.run(&["for-each-ref", "refs/remotes/origin"]).await?.is_empty() {
                bail!("the repository has no branch named \"{}\"", self.git.branch);
            }
            // The repository is new, and has no commit yet.
            self.run(&["read-tree", "--empty"]).await?;
            self.run(&["update-ref", "-d", "HEAD"]).await?;
        }
        self.run(&["clean", "--quiet", "-ffdx"]).await?;
        Ok(())
    }

    /// Asks the Git server whether a commit would be welcome, without sending one.
    pub async fn try_push(&self) -> Result<()> {
        if self.commit().await.is_empty() {
            self.run(&["commit", "--quiet", "--allow-empty", "--no-verify", "-m", "Try"]).await?;
        }
        self.run(&["push", "--quiet", "--dry-run", "origin", &format!("HEAD:refs/heads/{}", self.git.branch)]).await.map(drop)
    }

    /// Reads every notebook. It reads again only the files that changed.
    pub async fn books(&mut self) -> Result<Vec<Notebook>> {
        let list = self.run(&["ls-files", "--stage", "-z"]).await?;
        let mut known = HashMap::new();
        // Each line is "100644 <id> 0\t<name>". Links and other repositories have other numbers.
        for (about, name) in list.split('\0').filter_map(|l| l.split_once('\t')) {
            let mut about = about.split(' ');
            let (Some("100644" | "100755"), Some(id), true) = (about.next(), about.next(), is_ours(name)) else { continue };
            let entry = match self.known.remove(name) {
                Some(old) if old.id == id => old,
                _ => {
                    let bytes = tokio::fs::read(self.dir.join(name)).await.with_context(|| format!("can't read {name}"))?;
                    let (text, is_utf8) = decode(bytes);
                    Known { id: id.to_owned(), is_utf8, doc: Document::parse(&text) }
                }
            };
            known.insert(name.to_owned(), entry);
        }
        self.known = known;
        let mut books: Vec<Notebook> = self.known.iter().map(|(name, k)| Notebook { name: name.clone(), doc: k.doc.clone() }).collect();
        books.sort_by_cached_key(|n| (n.name.to_lowercase(), n.name.clone()));
        Ok(books)
    }

    /// The older versions of a notebook, newest first: when each was saved, in seconds, and its commit.
    pub async fn versions(&self, name: &str) -> Result<Vec<(i64, String)>> {
        let list = self.run(&["--literal-pathspecs", "log", "--format=%ct %H", &format!("--max-count={MOST_VERSIONS}"), "--", name]).await?;
        Ok(list.lines().filter_map(|l| l.split_once(' ')).filter_map(|(at, id)| Some((at.parse().ok()?, id.to_owned()))).collect())
    }

    /// A notebook as it was in a commit, or `None` if it wasn't there.
    pub async fn version(&self, name: &str, commit: &str) -> Result<Option<Document>> {
        let output = self.try_run(&["show", &format!("{commit}:{name}")]).await?;
        Ok(output.status.success().then(|| Document::parse(&decode(output.stdout).0)))
    }

    /// Writes, commits and pushes in one step. If any part of that goes wrong, nothing changes.
    pub async fn save(&mut self, documents: &BTreeMap<String, Document>) -> Result<Saved> {
        let saved = self.try_save(documents).await;
        if !matches!(saved, Ok(Saved::Done)) {
            self.reset().await?;
        }
        saved
    }

    async fn try_save(&mut self, documents: &BTreeMap<String, Document>) -> Result<Saved> {
        for (name, doc) in documents {
            if !is_ours(name) {
                bail!("\"{name}\" isn't a valid name for a notebook");
            }
            let file = self.dir.join(name);
            if let Some(folder) = file.parent() {
                tokio::fs::create_dir_all(folder).await?;
            }
            let is_utf8 = self.known.get(name).is_none_or(|k| k.is_utf8);
            tokio::fs::write(file, encode(doc.text(), is_utf8)).await.with_context(|| format!("can't save {name}"))?;
        }
        let names: Vec<&str> = documents.keys().map(String::as_str).collect();
        // The repository's own rules may ignore an archive, but the user approved this change.
        self.run(&[&["--literal-pathspecs", "add", "--force", "--"], &names[..]].concat()).await?;
        if self.try_run(&["diff", "--cached", "--quiet"]).await?.status.success() {
            return Ok(Saved::Done);
        }
        self.run(&["commit", "--quiet", "--no-verify", "-m", &format!("Update {}", names.join(", "))]).await?;
        let commit = self.commit().await;
        let output = self.try_run(&["push", "--quiet", "origin", &format!("HEAD:refs/heads/{}", self.git.branch)]).await;
        if output.as_ref().is_ok_and(|o| o.status.success()) {
            return Ok(Saved::Done);
        }
        // The push may have worked even if its answer got lost, so look.
        let problem = output.map(|o| String::from_utf8_lossy(&o.stderr).trim().to_owned()).unwrap_or_else(|e| e.to_string());
        let old = self.id_of(&self.remote()).await;
        self.run(&["fetch", "--quiet", "--prune", "origin"]).await?;
        let new = self.id_of(&self.remote()).await;
        if new.is_some() && self.try_run(&["merge-base", "--is-ancestor", &commit, &self.remote()]).await?.status.success() {
            self.reset().await?;
            return Ok(Saved::Done);
        }
        if new != old { Ok(Saved::Behind) } else { Err(anyhow!("git push: {problem}")) }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn a_file_keeps_its_bytes() {
        let every: Vec<u8> = (0..=255).collect();
        for bytes in [every, "* Café ☕\r\n".into(), vec![b'*', b' ', 0xe9]] {
            let (text, is_utf8) = decode(bytes.clone());
            assert_eq!(bytes, encode(text, is_utf8));
        }
        // A new letter that doesn't fit the old encoding turns the file into UTF-8.
        assert_eq!("é☕".as_bytes(), encode("é☕".to_owned(), false));
    }
}
