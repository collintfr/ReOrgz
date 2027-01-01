use std::fs;
use std::io::{BufRead, BufReader, Read, Write};
use std::net::{TcpListener, TcpStream};
use std::path::{Path, PathBuf};
use std::process::{Command, Stdio};
use std::sync::Arc;
use std::time::UNIX_EPOCH;

use rules::sync::Failure;
use tempfile::TempDir;

use super::{FolderFile, GitCopy, GitSettings, SyncFolder, Trust};
use crate::{SyncError, Synced};

#[derive(Debug)]
struct NoTrust;

impl Trust for NoTrust {
    fn host(&self, _: String, _: String) {}
    fn certificate(&self, _: Vec<Vec<u8>>) -> bool {
        false
    }
}

/// A flat folder, where the phone's own text always wins.
struct Plain(PathBuf);

impl SyncFolder for Plain {
    fn list(&self) -> Synced<Option<Vec<FolderFile>>> {
        let file = |item: fs::DirEntry| {
            let about = item.metadata()?;
            let modified = about.modified()?.duration_since(UNIX_EPOCH).unwrap().as_millis() as i64;
            Ok(FolderFile { name: item.file_name().into_string().unwrap(), modified, length: about.len() as i64 })
        };
        Ok(Some(fs::read_dir(&self.0)?.map(|i| file(i?)).collect::<std::io::Result<_>>()?))
    }
    fn read(&self, name: String) -> Synced<Vec<u8>> {
        Ok(fs::read(self.0.join(name))?)
    }
    fn put(&self, name: String, bytes: Option<Vec<u8>>) -> Synced<()> {
        let file = self.0.join(name);
        Ok(bytes.map_or_else(|| fs::remove_file(&file), |bytes| fs::write(&file, bytes))?)
    }
    fn is_notebook(&self, name: String) -> bool {
        name.ends_with(".org")
    }
    fn merge(&self, _: String, _: Option<Vec<u8>>, ours: Vec<u8>, _: Vec<u8>) -> Synced<Option<Vec<u8>>> {
        Ok(Some(ours))
    }
    fn check_deletes(&self, _: u32, _: bool) -> Synced<()> {
        Ok(())
    }
}

fn run(folder: &Path, command: &[&str]) -> String {
    let done = Command::new(command[0]).args(&command[1..]).current_dir(folder).output().unwrap();
    assert!(done.status.success(), "{command:?}: {}", String::from_utf8_lossy(&done.stderr));
    String::from_utf8(done.stdout).unwrap().trim().to_owned()
}

/// Passes one question to Git's own program for web servers, if it has the right token.
fn answer(mut socket: TcpStream, root: &Path) {
    let mut reader = BufReader::new(socket.try_clone().unwrap());
    let (mut length, mut kind, mut is_me) = (0, String::new(), false);
    let mut first = String::new();
    reader.read_line(&mut first).unwrap();
    loop {
        let mut line = String::new();
        if reader.read_line(&mut line).unwrap() == 0 || line.trim().is_empty() {
            break;
        }
        let (name, value) = line.split_once(':').unwrap();
        match name.to_lowercase().as_str() {
            "content-length" => length = value.trim().parse().unwrap(),
            "content-type" => kind = value.trim().to_owned(),
            // "git:right"
            "authorization" => is_me = value.trim() == "Basic Z2l0OnJpZ2h0",
            _ => {}
        }
    }
    let mut body = vec![0; length];
    reader.read_exact(&mut body).unwrap();
    if !is_me {
        return socket.write_all(b"HTTP/1.1 401 No\r\nContent-Length: 0\r\nConnection: close\r\n\r\n").unwrap();
    }
    let (method, address) = first.split_once(' ').unwrap();
    let (path, query) = address.split(' ').next().unwrap().split_once('?').unwrap_or((address.split(' ').next().unwrap(), ""));
    let mut program = Command::new("git")
        .arg("http-backend")
        .envs([("GIT_PROJECT_ROOT", root.to_str().unwrap()), ("GIT_HTTP_EXPORT_ALL", "1"), ("REMOTE_USER", "me"), ("REQUEST_METHOD", method)])
        .envs([("PATH_INFO", path), ("QUERY_STRING", query), ("CONTENT_TYPE", &kind), ("CONTENT_LENGTH", &length.to_string())])
        .stdin(Stdio::piped())
        .stdout(Stdio::piped())
        .stderr(Stdio::null())
        .spawn()
        .unwrap();
    program.stdin.take().unwrap().write_all(&body).unwrap();
    let out = program.wait_with_output().unwrap().stdout;
    let status = if out.starts_with(b"Status: ") { String::from_utf8_lossy(&out[8..11]).into_owned() } else { "200".into() };
    socket.write_all(format!("HTTP/1.1 {status} X\r\nConnection: close\r\n").as_bytes()).unwrap();
    socket.write_all(&out).unwrap();
}

#[test]
fn two_phones_share_notes_over_http_with_a_token() {
    let temp = TempDir::new().unwrap();
    let root = temp.path().join("server");
    fs::create_dir_all(&root).unwrap();
    run(&root, &["git", "init", "-q", "--bare", "-b", "main", "notes.git"]);
    let listener = TcpListener::bind("127.0.0.1:0").unwrap();
    let port = listener.local_addr().unwrap().port();
    let served = root.clone();
    std::thread::spawn(move || listener.incoming().for_each(|s| answer(s.unwrap(), &served)));

    let settings = GitSettings { url: format!("http://127.0.0.1:{port}/notes.git"), branch: "main".into(), token: "right".into(), ..Default::default() };
    let phone = |name: &str| {
        let notes = temp.path().join(format!("{name}-notes"));
        fs::create_dir(&notes).unwrap();
        (GitCopy::new(&temp.path().join(name)), notes)
    };
    let sync = |(git, notes): &(GitCopy, PathBuf), s: &GitSettings| -> Synced<()> {
        git.fetch(s.clone(), Arc::new(NoTrust))?;
        if git.join(s.clone(), Arc::new(Plain(notes.clone())))? {
            assert!(git.push(s.clone(), Arc::new(NoTrust))?);
        }
        Ok(())
    };
    let (a, b) = (phone("a"), phone("b"));
    // More than one part of an answer.
    let long: String = (0..60_000).map(|n| format!("* Note {n}\n")).collect();
    fs::write(a.1.join("home.org"), &long).unwrap();
    fs::write(b.1.join("work.org"), "* Work\n").unwrap();
    for phone in [&a, &b, &a] {
        sync(phone, &settings).unwrap();
    }
    assert_eq!(fs::read_to_string(b.1.join("home.org")).unwrap(), long);
    assert_eq!(fs::read_to_string(a.1.join("work.org")).unwrap(), "* Work\n");
    assert_eq!(a.0.branches(settings.clone(), Arc::new(NoTrust)).unwrap(), ["main"]);
    run(&root.join("notes.git"), &["git", "fsck", "--strict"]);

    let fails = |change: fn(&mut GitSettings)| {
        let mut s = settings.clone();
        change(&mut s);
        let SyncError::Failed { kind, .. } = sync(&a, &s).unwrap_err();
        kind
    };
    assert_eq!(fails(|s| s.token = "wrong".into()), Failure::SignIn);
    assert_eq!(fails(|s| s.url.push('x')), Failure::Setup);
    assert_eq!(fails(|s| s.url = "http://127.0.0.1:1/x".into()), Failure::Unreachable);
}
