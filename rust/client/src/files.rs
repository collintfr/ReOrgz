//! Files that the app keeps.

use std::fs::{self, File};
use std::io::{self, Write};
use std::path::Path;

/// Writes a file in one step, so a crash never leaves half a file. Syncthing ignores names that
/// start with ".syncthing.".
pub fn write_safely(path: &Path, bytes: &[u8]) -> io::Result<()> {
    // A link stays a link: its own file changes.
    let path = if path.is_symlink() { &path.canonicalize()? } else { path };
    let (Some(folder), Some(name)) = (path.parent(), path.file_name()) else { return Err(io::ErrorKind::InvalidFilename.into()) };
    fs::create_dir_all(folder)?;
    let temp = folder.join(format!(".syncthing.{}.tmp", name.to_string_lossy()));
    let written = (|| {
        let mut file = File::create(&temp)?;
        file.write_all(bytes)?;
        file.sync_all()?;
        // The same people can read the file as before. Some disks have no such rights.
        if let Ok(old) = fs::metadata(path) {
            let _ = fs::set_permissions(&temp, old.permissions());
        }
        fs::rename(&temp, path)
    })();
    if written.is_err() {
        let _ = fs::remove_file(&temp);
    }
    written
}
