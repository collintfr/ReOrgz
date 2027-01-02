//! Syncs the notebooks folder with a Git repository. Git can't use a picked folder directly, so it
//! works on a copy in the app's own storage. Each change goes to the notebooks folder first. If the
//! app stops halfway, the next sync finds the same change on both sides.

mod key;
mod link;
#[cfg(test)]
mod tests;

use std::cell::RefCell;
use std::collections::{BTreeMap, BTreeSet, HashMap};
use std::fmt::Debug;
use std::fs::{self, File};
use std::path::{Path, PathBuf};
use std::rc::Rc;
use std::sync::{Arc, Once};
use std::time::{Duration, UNIX_EPOCH};

use git2::build::CheckoutBuilder;
use git2::{
    Commit, ConfigLevel, Delta, Direction, FetchOptions, FetchPrune, IndexAddOption, ObjectType, Oid, PushOptions, RemoteRedirect, Repository,
    RepositoryInitOptions, RepositoryOpenFlags, ResetType, Signature, Sort, TreeWalkMode, TreeWalkResult,
};
use rules::sync::conflict_of;

pub use key::{new_key, public_line};

use crate::files::write_safely;
use crate::trust::Trust;
use crate::{SyncError, Synced};

#[derive(Clone, Debug, Default)]
#[cfg_attr(feature = "phone", derive(uniffi::Record))]
pub struct GitSettings {
    pub url: String,
    pub branch: String,
    pub user: String,
    pub token: String,
    /// The app's own SSH key, as [`new_key`] makes it.
    pub key: String,
    pub author_name: String,
    pub author_email: String,
    /// The key that each server showed the first time.
    pub known_hosts: HashMap<String, String>,
}

impl GitSettings {
    pub fn uses_ssh(&self) -> bool {
        let is_short = || {
            self.url
                .split_once('@')
                .is_some_and(|(user, rest)| !user.is_empty() && !user.contains('/') && rest.find(':') > Some(0) && rest.find(['/', ':']) == rest.find(':'))
        };
        self.url.starts_with("ssh://") || is_short()
    }
}

/// A file in the notebooks folder. `modified` counts milliseconds.
#[derive(Clone, Debug)]
#[cfg_attr(feature = "phone", derive(uniffi::Record))]
pub struct FolderFile {
    pub name: String,
    pub modified: i64,
    pub length: i64,
}

/// The notebooks folder during a sync.
#[cfg_attr(feature = "phone", uniffi::export(with_foreign))]
pub trait SyncFolder: Send + Sync {
    /// Lists every file, or returns nothing if the folder can't be opened.
    fn list(&self) -> Synced<Option<Vec<FolderFile>>>;
    fn read(&self, name: String) -> Synced<Vec<u8>>;
    /// Saves a file, or deletes it if there are no bytes.
    fn put(&self, name: String, bytes: Option<Vec<u8>>) -> Synced<()>;
    /// True if this is a notebook, which can merge.
    fn is_notebook(&self, name: String) -> bool;
    /// Merges two versions of a notebook. Returns nothing if the user must decide first.
    fn merge(&self, name: String, base: Option<Vec<u8>>, ours: Vec<u8>, theirs: Vec<u8>) -> Synced<Option<Vec<u8>>>;
    /// Stops the sync if it would delete oddly many files, until the user allows it.
    fn check_deletes(&self, count: u32, is_odd: bool) -> Synced<()>;
}

/// A saved version of the notebooks. `time` counts milliseconds.
#[derive(Clone, Debug, PartialEq)]
#[cfg_attr(feature = "phone", derive(uniffi::Record))]
pub struct Version {
    pub id: String,
    pub time: i64,
    pub author: String,
    pub message: String,
}

impl From<git2::Error> for SyncError {
    fn from(e: git2::Error) -> SyncError {
        SyncError::setup(e.message())
    }
}

impl From<std::io::Error> for SyncError {
    fn from(e: std::io::Error) -> SyncError {
        SyncError::setup(e.to_string())
    }
}

fn no_folder() -> SyncError {
    SyncError::setup("ReOrgz can't open your notebooks folder.")
}

/// Files that belong in the notebooks folder.
fn is_shared(name: &str) -> bool {
    !name.split('/').any(|part| part.starts_with('.') || part.starts_with("~syncthing~")) && conflict_of(name).is_none()
}

/// Stops a sync that holds a name which could lead out of the folder. Git's own programs never make one, but the
/// server could.
fn check_name(name: &str) -> Synced<()> {
    let is_bad = |part: &str| matches!(part, "" | "." | "..") || part.eq_ignore_ascii_case(".git");
    if name.split('/').any(is_bad) {
        return Err(SyncError::setup(format!("The repository holds a file with an unsafe name, so ReOrgz stopped the sync. Remove this file there: {name:?}")));
    }
    Ok(())
}

/// Git's own place on this device.
#[cfg_attr(feature = "phone", derive(uniffi::Object))]
pub struct GitCopy {
    place: PathBuf,
    /// Git's own copy of the notebooks folder.
    tree: PathBuf,
    /// For the files that a connection needs.
    home: PathBuf,
}

/// An open repository, with the settings for this sync.
struct Work<'a> {
    repo: Repository,
    tree: &'a Path,
    s: &'a GitSettings,
}

impl GitCopy {
    pub fn new(place: &Path) -> GitCopy {
        static READY: Once = Once::new();
        READY.call_once(|| {
            // Git settings on this device are for the user's own work, not for the app.
            let levels = [ConfigLevel::ProgramData, ConfigLevel::System, ConfigLevel::XDG, ConfigLevel::Global];
            // SAFETY: this runs once, before the library opens its first repository.
            unsafe {
                for level in levels {
                    let _ = git2::opts::set_search_path(level, "");
                }
                // On a phone, the folder can belong to another user than the app.
                let _ = git2::opts::set_verify_owner_validation(false);
            }
        });
        let name = place.file_name().unwrap_or_default().to_string_lossy();
        let beside = |end| place.with_file_name(format!("{name}-{end}"));
        GitCopy { place: place.to_owned(), tree: beside("files"), home: beside("home") }
    }

    fn open<'a>(&'a self, s: &'a GitSettings) -> Synced<Work<'a>> {
        if !self.place.join("HEAD").exists() {
            Repository::init_opts(&self.place, RepositoryInitOptions::new().bare(true).external_template(false))?;
        }
        fs::create_dir_all(&self.tree)?;
        let open = || Repository::open_ext(&self.place, RepositoryOpenFlags::NO_SEARCH | RepositoryOpenFlags::NO_DOTGIT, &[] as &[&Path]);
        let mut config = open()?.config()?.open_level(ConfigLevel::Local)?;
        for (name, value) in [
            ("core.bare", false),
            ("core.filemode", false),
            ("core.symlinks", false),
            ("core.autocrlf", false),
            ("commit.gpgsign", false),
            ("http.followRedirects", false),
        ] {
            config.set_bool(name, value)?;
        }
        config.set_str("core.worktree", &self.tree.to_string_lossy())?;
        config.set_str("remote.origin.url", &s.url)?;
        config.set_str("remote.origin.fetch", "+refs/heads/*:refs/remotes/origin/*")?;
        fs::create_dir_all(self.place.join("info"))?;
        fs::write(self.place.join("info/exclude"), ".stfolder*\n.stversions\n.stignore\n.syncthing.*\n~syncthing~*\n*.sync-conflict-*\n.git\n")?;
        let work = Work { repo: open()?, tree: &self.tree, s };
        work.choose_branch()?;
        // Fill a new copy from the last commit, so that hidden files don't look deleted.
        if fs::read_dir(&self.tree)?.next().is_none()
            && let Some(head) = work.ours()
        {
            work.reset_to(head)?;
        }
        Ok(work)
    }
}

// Android calls these. Each one waits for its answer, so it must not run on the thread of the screens.
#[cfg_attr(feature = "phone", uniffi::export)]
impl GitCopy {
    /// Gets the server's commits.
    pub fn fetch(&self, settings: GitSettings, trust: Arc<dyn Trust>) -> Synced<()> {
        let work = self.open(&settings)?;
        link::with_server(&settings, &trust, &self.home, |callbacks| {
            let mut options = FetchOptions::new();
            options.remote_callbacks(callbacks).prune(FetchPrune::On).follow_redirects(RemoteRedirect::None);
            work.repo.find_remote("origin")?.fetch(&[] as &[&str], Some(&mut options), None)
        })
    }

    /// Saves the folder's changes as a commit, and brings in the server's commits. Nothing else may
    /// change the folder meanwhile. Returns true if there is something to push.
    pub fn join(&self, settings: GitSettings, folder: Arc<dyn SyncFolder>) -> Synced<bool> {
        let work = self.open(&settings)?;
        work.copy_in(&*folder)?;
        work.commit_all()?;
        work.join(&*folder)
    }

    /// Returns false if someone else pushed first.
    pub fn push(&self, settings: GitSettings, trust: Arc<dyn Trust>) -> Synced<bool> {
        let work = self.open(&settings)?;
        let branch = format!("refs/heads/{}", settings.branch);
        let answer = Rc::new(RefCell::new(None));
        let keep = answer.clone();
        let pushed = link::with_server(&settings, &trust, &self.home, |mut callbacks| {
            callbacks.push_update_reference(move |_, refused| {
                *keep.borrow_mut() = refused.map(str::to_owned);
                Ok(())
            });
            let mut remote = work.repo.find_remote("origin")?;
            match remote.push(&[format!("{branch}:{branch}")], Some(PushOptions::new().remote_callbacks(callbacks).follow_redirects(RemoteRedirect::None))) {
                Err(e) if e.code() == git2::ErrorCode::NotFastForward => Ok(false),
                done => done.map(|()| true),
            }
        })?;
        match answer.take() {
            None => Ok(pushed),
            Some(a) if ["fast-forward", "fetch first", "lock", "already exists"].iter().any(|w| a.contains(w)) => Ok(false),
            Some(a) => Err(SyncError::setup(format!("The server refused the push: {a}"))),
        }
    }

    /// The saved versions of a file, newest first.
    pub fn history(&self, settings: GitSettings, name: String, limit: u32) -> Synced<Vec<Version>> {
        let work = self.open(&settings)?;
        let Some(head) = work.ours() else { return Ok(vec![]) };
        let mut walk = work.repo.revwalk()?;
        walk.set_sorting(Sort::TIME | Sort::TOPOLOGICAL)?;
        walk.push(head)?;
        let mut found = vec![];
        for id in walk {
            let commit = work.repo.find_commit(id?)?;
            let here = file_in(&commit, &name);
            let is_new = commit.parents().all(|p| file_in(&p, &name) != here) && (here.is_some() || commit.parent_count() > 0);
            if is_new {
                let author = commit.author().name().unwrap_or_default().to_owned();
                found.push(Version {
                    id: commit.id().to_string(),
                    time: commit.time().seconds() * 1000,
                    author,
                    message: commit.summary().unwrap_or_default().to_owned(),
                });
                if found.len() == limit as usize {
                    break;
                }
            }
        }
        Ok(found)
    }

    /// A file as it was in a version.
    pub fn bytes_at(&self, settings: GitSettings, name: String, version: String) -> Synced<Option<Vec<u8>>> {
        let work = self.open(&settings)?;
        let commit = work.repo.find_commit(Oid::from_str(&version)?)?;
        file_in(&commit, &name).map(|id| work.read(id)).transpose()
    }

    pub fn branches(&self, settings: GitSettings, trust: Arc<dyn Trust>) -> Synced<Vec<String>> {
        let heads = link::with_server(&settings, &trust, &self.home, |callbacks| {
            // A place for the settings. They keep the library from taking the token to another server.
            let place = Repository::init_bare(self.home.join("ask"))?;
            place.config()?.open_level(ConfigLevel::Local)?.set_bool("http.followRedirects", false)?;
            let mut remote = place.remote_anonymous(settings.url.trim())?;
            let open = remote.connect_auth(Direction::Fetch, Some(callbacks), None)?;
            Ok(open.list()?.iter().map(|h| h.name().to_owned()).collect::<Vec<_>>())
        })?;
        Ok(heads.iter().filter_map(|h| h.strip_prefix("refs/heads/")).map(str::to_owned).collect::<BTreeSet<_>>().into_iter().collect())
    }

    /// Starts over with a new address. Notebooks stay as they are.
    pub fn forget(&self) {
        for folder in [&self.place, &self.tree, &self.home] {
            let _ = fs::remove_dir_all(folder);
        }
    }
}

fn file_in(commit: &Commit, name: &str) -> Option<Oid> {
    let found = commit.tree().ok()?.get_path(Path::new(name)).ok()?;
    (found.kind() == Some(ObjectType::Blob)).then(|| found.id())
}

/// Every file below a folder. Names use "/" between folders.
fn files_below(folder: &Path, before: &str) -> std::io::Result<Vec<String>> {
    let mut all = vec![];
    for item in fs::read_dir(folder)? {
        let item = item?;
        let name = format!("{before}{}", item.file_name().to_string_lossy());
        if item.file_type()?.is_dir() {
            all.extend(files_below(&item.path(), &format!("{name}/"))?);
        } else {
            all.push(name);
        }
    }
    Ok(all)
}

impl Work<'_> {
    /// Points to the chosen branch, also before the first commit.
    fn choose_branch(&self) -> Synced<()> {
        let branch = format!("refs/heads/{}", self.s.branch);
        let now = self.repo.find_reference("HEAD").ok().and_then(|h| h.symbolic_target().map(str::to_owned));
        if now.as_ref() == Some(&branch) {
            return Ok(());
        }
        if let Some(ours) = self.ours()
            && self.repo.refname_to_id(&branch).is_err()
        {
            self.repo.reference(&branch, self.theirs().unwrap_or(ours), false, "")?;
        }
        self.repo.reference_symbolic("HEAD", &branch, true, "")?;
        Ok(())
    }

    fn ours(&self) -> Option<Oid> {
        self.repo.refname_to_id("HEAD").ok()
    }

    fn theirs(&self) -> Option<Oid> {
        self.repo.refname_to_id(&format!("refs/remotes/origin/{}", self.s.branch)).ok()
    }

    fn read(&self, id: Oid) -> Synced<Vec<u8>> {
        Ok(self.repo.find_blob(id)?.content().to_vec())
    }

    fn reset_to(&self, id: Oid) -> Synced<()> {
        Ok(self.repo.reset(&self.repo.find_object(id, None)?, ResetType::Hard, Some(CheckoutBuilder::new().force()))?)
    }

    /// Brings changes from the notebooks folder into Git's copy. Hidden files exist only in the copy.
    fn copy_in(&self, folder: &dyn SyncFolder) -> Synced<()> {
        let there: Vec<FolderFile> = folder.list()?.ok_or_else(no_folder)?.into_iter().filter(|f| is_shared(&f.name)).collect();
        let here: Vec<String> = files_below(self.tree, "")?.into_iter().filter(|n| is_shared(n)).collect();
        let names: BTreeSet<&str> = there.iter().map(|f| f.name.as_str()).collect();
        let gone: Vec<&String> = here.iter().filter(|n| !names.contains(n.as_str())).collect();
        folder.check_deletes(gone.len() as u32, gone.len() >= 3 && gone.len() * 2 >= here.len())?;
        for name in gone {
            fs::remove_file(self.tree.join(name))?;
        }
        for file in &there {
            let copy = self.tree.join(&file.name);
            let time = UNIX_EPOCH + Duration::from_millis(file.modified.max(0) as u64);
            let old = fs::metadata(&copy).ok().filter(|m| m.is_file());
            let same_time =
                |m: &fs::Metadata| m.modified().ok().and_then(|t| t.duration_since(UNIX_EPOCH).ok()).is_some_and(|t| t.as_millis() as i64 == file.modified);
            if old.as_ref().is_some_and(|m| same_time(m) && m.len() as i64 == file.length) {
                continue;
            }
            let bytes = folder.read(file.name.clone())?;
            if old.is_none() || fs::read(&copy)? != bytes {
                write_safely(&copy, &bytes)?;
            }
            File::options().append(true).open(&copy)?.set_modified(time)?;
        }
        Ok(())
    }

    /// Takes in new, changed and deleted files.
    fn add_all(&self) -> Synced<Oid> {
        let mut index = self.repo.index()?;
        index.read(false)?;
        index.add_all(["*"], IndexAddOption::DEFAULT, None)?;
        index.update_all(["*"], None)?;
        index.write()?;
        Ok(index.write_tree()?)
    }

    fn commit(&self, tree: Oid, message: &str, other: Option<Oid>) -> Synced<()> {
        let or = |text: &str, usual: &str| if text.trim().is_empty() { usual.to_owned() } else { text.to_owned() };
        let person = Signature::now(&or(&self.s.author_name, "ReOrgz"), &or(&self.s.author_email, "reorgz@localhost"))?;
        let parents = self.ours().into_iter().chain(other).map(|id| self.repo.find_commit(id)).collect::<Result<Vec<_>, _>>()?;
        self.repo.commit(Some("HEAD"), &person, &person, message, &self.repo.find_tree(tree)?, &parents.iter().collect::<Vec<_>>())?;
        Ok(())
    }

    fn commit_all(&self) -> Synced<()> {
        let tree = self.add_all()?;
        let changed: Vec<String> = self.changed(self.ours(), tree)?.into_keys().collect();
        if changed.is_empty() {
            return Ok(());
        }
        let more = if changed.len() > 3 { format!(" and {} more", changed.len() - 3) } else { String::new() };
        self.commit(tree, &format!("Update {}{more}", changed[..changed.len().min(3)].join(", ")), None)
    }

    /// The files that differ between a commit and a tree, with their new content.
    fn changed(&self, from: Option<Oid>, to: Oid) -> Synced<BTreeMap<String, Option<Oid>>> {
        let from = from.map(|id| self.repo.find_commit(id)?.tree()).transpose()?;
        let diff = self.repo.diff_tree_to_tree(from.as_ref(), Some(&self.repo.find_tree(to)?), None)?;
        let name = |d: &git2::DiffDelta| d.new_file().path().or(d.old_file().path()).map(|p| p.to_string_lossy().into_owned());
        // A link to another repository has no content here.
        let files = diff.deltas().filter(|d| d.new_file().mode() != git2::FileMode::Commit && d.old_file().mode() != git2::FileMode::Commit);
        let all: BTreeMap<_, _> = files.filter_map(|d| Some((name(&d)?, (d.status() != Delta::Deleted).then(|| d.new_file().id())))).collect();
        all.keys().try_for_each(|name| check_name(name))?;
        Ok(all)
    }

    fn join(&self, folder: &dyn SyncFolder) -> Synced<bool> {
        let (ours, theirs) = match (self.ours(), self.theirs()) {
            (ours, None) => return Ok(ours.is_some()),
            (None, Some(theirs)) => {
                self.copy_out(folder, None, theirs)?;
                self.reset_to_new(theirs)?;
                return Ok(false);
            }
            (Some(ours), Some(theirs)) => (ours, theirs),
        };
        if ours == theirs {
            return Ok(false);
        }
        if self.repo.graph_descendant_of(ours, theirs)? {
            return Ok(true);
        }
        if self.repo.graph_descendant_of(theirs, ours)? {
            self.copy_out(folder, Some(ours), theirs)?;
            self.reset_to(theirs)?;
            return Ok(false);
        }
        self.merge(folder, self.repo.merge_base(ours, theirs).ok(), ours, theirs)
    }

    /// Takes the server's branch as the first one here.
    fn reset_to_new(&self, theirs: Oid) -> Synced<()> {
        self.repo.reference(&format!("refs/heads/{}", self.s.branch), theirs, true, "")?;
        self.reset_to(theirs)
    }

    /// Saves the server's files in the notebooks folder.
    fn copy_out(&self, folder: &dyn SyncFolder, from: Option<Oid>, to: Oid) -> Synced<()> {
        for (name, id) in self.changed(from, self.repo.find_commit(to)?.tree_id())? {
            if is_shared(&name) {
                folder.put(name, id.map(|id| self.read(id)).transpose()?)?;
            }
        }
        Ok(())
    }

    fn all_files(&self, commit: Option<Oid>) -> Synced<BTreeMap<String, Oid>> {
        let mut all = BTreeMap::new();
        if let Some(id) = commit {
            self.repo.find_commit(id)?.tree()?.walk(TreeWalkMode::PreOrder, |folder, item| {
                if item.kind() == Some(ObjectType::Blob) {
                    all.insert(format!("{folder}{}", String::from_utf8_lossy(item.name_bytes())), item.id());
                }
                TreeWalkResult::Ok
            })?;
        }
        all.keys().try_for_each(|name| check_name(name))?;
        Ok(all)
    }

    fn merge(&self, folder: &dyn SyncFolder, base: Option<Oid>, ours: Oid, theirs: Oid) -> Synced<bool> {
        let (old, mine, new) = (self.all_files(base)?, self.all_files(Some(ours))?, self.all_files(Some(theirs))?);
        let mut writes = vec![];
        let mut is_waiting = false;
        for name in old.keys().chain(mine.keys()).chain(new.keys()).collect::<BTreeSet<_>>() {
            let (o, a, b) = (old.get(name), mine.get(name), new.get(name));
            if a == b || b == o {
                continue;
            }
            match (a, b) {
                _ if a == o => writes.push((name.clone(), b.map(|id| self.read(*id)).transpose()?)),
                // One side deleted a file that the other side changed: keep the changed file.
                (_, None) => {}
                (None, Some(b)) => writes.push((name.clone(), Some(self.read(*b)?))),
                (Some(a), Some(b)) if folder.is_notebook(name.clone()) => {
                    match folder.merge(name.clone(), o.map(|id| self.read(*id)).transpose()?, self.read(*a)?, self.read(*b)?)? {
                        Some(merged) => writes.push((name.clone(), Some(merged))),
                        None => is_waiting = true,
                    }
                }
                // Other files can't merge, so keep both.
                (_, Some(b)) => writes.push((name_from_server(name), Some(self.read(*b)?))),
            }
        }
        if is_waiting {
            return Ok(false);
        }
        for (name, bytes) in writes {
            if is_shared(&name) {
                folder.put(name, bytes)?;
            } else {
                match bytes {
                    Some(bytes) => write_safely(&self.tree.join(name), &bytes)?,
                    None => drop(fs::remove_file(self.tree.join(name))),
                }
            }
        }
        self.copy_in(folder)?;
        self.commit(self.add_all()?, "Merge changes from the server", Some(theirs))?;
        Ok(true)
    }
}

/// "photo.jpg" becomes "photo (from server).jpg".
fn name_from_server(name: &str) -> String {
    match name.rsplit_once('.') {
        Some((start, end)) if !end.contains('/') => format!("{start} (from server).{end}"),
        _ => format!("{name} (from server)"),
    }
}
