//! The server's own files: the open chat, the past chats and the plans.

use std::collections::HashMap;
use std::io::{ErrorKind, Write};
use std::path::{Path, PathBuf};

use anyhow::{Context, Result};
use rules::link::PastChat;
use rules::thoughty::Chat;
use serde::Serialize;
use serde::de::DeserializeOwned;

/// Returns `None` if there is no file yet. A file that can't be read stops the server, so it never writes over it.
pub fn read<T: DeserializeOwned>(file: &Path) -> Result<Option<T>> {
    match std::fs::read(file) {
        Ok(bytes) => serde_json::from_slice(&bytes).with_context(|| format!("{} isn't valid", file.display())).map(Some),
        Err(e) if e.kind() == ErrorKind::NotFound => Ok(None),
        Err(e) => Err(e).with_context(|| format!("can't read {}", file.display())),
    }
}

/// Writes the whole file or nothing, also if the machine loses power. Only this user can read it.
pub fn write(file: &Path, value: &impl Serialize) -> Result<()> {
    write_bytes(file, &serde_json::to_vec(value)?)
}

pub fn write_bytes(file: &Path, bytes: &[u8]) -> Result<()> {
    let folder = file.parent().context("a file needs a folder")?;
    let mut new = tempfile::NamedTempFile::new_in(folder)?;
    new.write_all(bytes)?;
    new.as_file().sync_all()?;
    new.persist(file).with_context(|| format!("can't save {}", file.display()))?;
    Ok(())
}

/// The chats that aren't open now, each in its own file.
pub struct Chats {
    folder: PathBuf,
    known: HashMap<String, PastChat>,
}

impl Chats {
    pub fn open(folder: PathBuf) -> Result<Chats> {
        std::fs::create_dir_all(&folder)?;
        let mut known = HashMap::new();
        for file in std::fs::read_dir(&folder)? {
            let path = file?.path();
            if path.extension().is_none_or(|e| e != "json") {
                continue;
            }
            match read::<Chat>(&path) {
                Ok(Some(chat)) => _ = known.insert(chat.id.clone(), PastChat::new(&chat)),
                Ok(None) => {}
                Err(e) => tracing::warn!("skipping a chat: {e:#}"),
            }
        }
        Ok(Chats { folder, known })
    }

    /// The app sends the id, so it must never leave the folder.
    fn file(&self, id: &str) -> PathBuf {
        let name: String = id.chars().filter(|c| c.is_ascii_alphanumeric() || *c == '-').collect();
        self.folder.join(name + ".json")
    }

    pub fn get(&self, id: &str) -> Result<Option<Chat>> {
        if self.known.contains_key(id) { read(&self.file(id)) } else { Ok(None) }
    }

    pub fn save(&mut self, chat: &Chat) -> Result<()> {
        write(&self.file(&chat.id), chat)?;
        self.known.insert(chat.id.clone(), PastChat::new(chat));
        Ok(())
    }

    pub fn delete(&mut self, id: &str) -> Result<()> {
        if self.known.remove(id).is_some() {
            std::fs::remove_file(self.file(id))?;
        }
        Ok(())
    }

    /// Every chat with a message, newest first, with the open one among them.
    pub fn list(&self, open: &Chat) -> Vec<PastChat> {
        let mut all: Vec<PastChat> = self.known.values().filter(|p| p.id != open.id).cloned().collect();
        if !open.title().is_empty() {
            all.push(PastChat::new(open));
        }
        all.sort_by(|a, b| b.last.cmp(&a.last).then_with(|| a.id.cmp(&b.id)));
        all
    }
}
