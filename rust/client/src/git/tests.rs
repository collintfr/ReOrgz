use std::fs;
use std::io::{BufRead, BufReader, Read, Write};
use std::net::TcpListener;
use std::path::{Path, PathBuf};
use std::process::{Command, Stdio};
use std::sync::Arc;
use std::sync::mpsc::{Receiver, channel};
use std::time::UNIX_EPOCH;

use rules::sync::Failure;
use rustls::pki_types::PrivateKeyDer;
use rustls::{ServerConfig, ServerConnection, StreamOwned};
use tempfile::TempDir;

use super::{FolderFile, GitCopy, GitSettings, SyncFolder};
use crate::calendars::calendar_text;
use crate::syncthing::{SyncthingAccess, syncthing_state};
use crate::trust::Trust;
use crate::{SyncError, Synced};

/// Trusts only these certificates.
#[derive(Debug, Default)]
struct Only(Vec<Vec<u8>>);

impl Trust for Only {
    fn host(&self, _: String, _: String) {}
    fn certificates(&self) -> Vec<Vec<u8>> {
        self.0.clone()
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
fn answer(socket: impl Read + Write, root: &Path) {
    let mut reader = BufReader::new(socket);
    let (mut length, mut kind, mut is_me, mut in_parts) = (0, String::new(), false, false);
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
            "transfer-encoding" => in_parts = value.trim() == "chunked",
            // "git:right"
            "authorization" => is_me = value.trim() == "Basic Z2l0OnJpZ2h0",
            _ => {}
        }
    }
    let mut body = vec![0; length];
    reader.read_exact(&mut body).unwrap();
    while in_parts {
        // Each part starts with a line that holds its size. The last one is empty.
        let mut line = String::new();
        reader.read_line(&mut line).unwrap();
        let mut part = vec![0; usize::from_str_radix(line.trim(), 16).unwrap() + 2];
        reader.read_exact(&mut part).unwrap();
        in_parts = part.len() > 2;
        body.extend_from_slice(&part[..part.len() - 2]);
    }
    let socket = reader.get_mut();
    if !is_me {
        return socket.write_all(b"HTTP/1.1 401 No\r\nWWW-Authenticate: Basic realm=\"notes\"\r\nContent-Length: 0\r\nConnection: close\r\n\r\n").unwrap();
    }
    let (method, address) = first.split_once(' ').unwrap();
    let (path, query) = address.split(' ').next().unwrap().split_once('?').unwrap_or((address.split(' ').next().unwrap(), ""));
    let mut program = Command::new("git")
        .arg("http-backend")
        .envs([("GIT_PROJECT_ROOT", root.to_str().unwrap()), ("GIT_HTTP_EXPORT_ALL", "1"), ("REMOTE_USER", "me"), ("REQUEST_METHOD", method)])
        .envs([("PATH_INFO", path), ("QUERY_STRING", query), ("CONTENT_TYPE", &kind), ("CONTENT_LENGTH", &body.len().to_string())])
        .stdin(Stdio::piped())
        .stdout(Stdio::piped())
        .stderr(Stdio::null())
        .spawn()
        .unwrap();
    program.stdin.take().unwrap().write_all(&body).unwrap();
    let out = program.wait_with_output().unwrap().stdout;
    let status = if out.starts_with(b"Status: ") { String::from_utf8_lossy(&out[8..11]).into_owned() } else { "200".into() };
    let size = out.len() - out.windows(4).position(|w| w == b"\r\n\r\n").unwrap() - 4;
    socket.write_all(format!("HTTP/1.1 {status} X\r\nConnection: close\r\nContent-Length: {size}\r\n").as_bytes()).unwrap();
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
        git.fetch(s.clone(), Arc::new(Only::default()))?;
        if git.join(s.clone(), Arc::new(Plain(notes.clone())))? {
            assert!(git.push(s.clone(), Arc::new(Only::default()))?);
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
    assert_eq!(a.0.branches(settings.clone(), Arc::new(Only::default())).unwrap(), ["main"]);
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

#[test]
fn https_needs_a_certificate_that_the_device_trusts() {
    let temp = TempDir::new().unwrap();
    let root = temp.path().to_owned();
    run(&root, &["git", "init", "-q", "--bare", "-b", "main", "notes.git"]);
    let made = rcgen::generate_simple_self_signed(["127.0.0.1".to_owned(), "home.example".to_owned()]).unwrap();
    let certificate = made.cert.der().clone();
    let key = PrivateKeyDer::Pkcs8(made.signing_key.serialize_der().into());
    let crypto = Arc::new(rustls::crypto::aws_lc_rs::default_provider());
    let config = ServerConfig::builder_with_provider(crypto).with_safe_default_protocol_versions().unwrap();
    let config = Arc::new(config.with_no_client_auth().with_single_cert(vec![certificate.clone()], key).unwrap());
    let listener = TcpListener::bind("0.0.0.0:0").unwrap();
    let port = listener.local_addr().unwrap().port();
    std::thread::spawn(move || {
        for socket in listener.incoming() {
            let mut socket = StreamOwned::new(ServerConnection::new(config.clone()).unwrap(), socket.unwrap());
            // The app hangs up here if it doesn't trust the certificate.
            if socket.conn.complete_io(&mut socket.sock).is_ok() {
                answer(socket, &root);
            }
        }
    });

    let git = GitCopy::new(&temp.path().join("phone"));
    let branches = |host: &str, trusted: Vec<Vec<u8>>| {
        let settings = GitSettings { url: format!("https://{host}:{port}/notes.git"), token: "right".into(), ..Default::default() };
        git.branches(settings, Arc::new(Only(trusted))).map_err(|SyncError::Failed { kind, .. }| kind)
    };
    let known = vec![certificate.to_vec()];
    assert_eq!(branches("127.0.0.1", vec![]), Err(Failure::Setup));
    assert_eq!(branches("127.0.0.1", known.clone()), Ok(vec![]));
    // The certificate belongs to another name.
    assert_eq!(branches("localhost", known), Err(Failure::Setup));
}

/// A made-up web server. It gives one answer to every question, and passes on each question.
fn stub(reply: impl Fn(&str) -> String + Send + 'static) -> (u16, Receiver<String>) {
    let listener = TcpListener::bind("127.0.0.1:0").unwrap();
    let port = listener.local_addr().unwrap().port();
    let (send, asked) = channel();
    std::thread::spawn(move || {
        for socket in listener.incoming() {
            let mut reader = BufReader::new(socket.unwrap());
            let mut question = String::new();
            while !question.ends_with("\r\n\r\n") && reader.read_line(&mut question).unwrap_or(0) > 0 {}
            let answer = reply(&question);
            let _ = send.send(question);
            let _ = reader.get_mut().write_all(answer.as_bytes());
        }
    });
    (port, asked)
}

#[test]
fn a_harmful_server_gets_no_file_out_of_the_folder_and_no_key() {
    let temp = TempDir::new().unwrap();
    let t = temp.path();
    run(t, &["git", "init", "-q", "--bare", "-b", "main", "notes.git"]);
    let repo = t.join("notes.git");
    fs::create_dir(t.join("phone")).unwrap();
    fs::write(t.join("phone/a.org"), "* A\n").unwrap();
    fs::write(t.join(".victim"), "mine").unwrap();
    let s = GitSettings { url: repo.to_string_lossy().into(), branch: "main".into(), ..Default::default() };
    let trust: Arc<dyn Trust> = Arc::new(Only::default());
    let folder: Arc<dyn SyncFolder> = Arc::new(Plain(t.join("phone")));
    let copy = GitCopy::new(&t.join("git"));
    copy.join(s.clone(), folder.clone()).unwrap();
    assert!(copy.push(s.clone(), trust.clone()).unwrap());
    let head = run(&repo, &["git", "rev-parse", "main"]);
    let good = run(&repo, &["git", "rev-parse", "main:a.org"]);
    fs::write(t.join("phone/b.org"), "* B\n").unwrap();
    // Git's own programs refuse such names, so write the folder by hand.
    for bad in [t.join(".victim").to_string_lossy().into_owned(), format!("{}/./x", t.display()), "../.victim".into(), ".GIT/config".into()] {
        let mut tree = vec![];
        for name in [bad.as_str(), "a.org"] {
            tree.extend_from_slice(format!("100644 {name}\0").as_bytes());
            tree.extend((0..20).map(|i| u8::from_str_radix(&good[i * 2..i * 2 + 2], 16).unwrap()));
        }
        fs::write(t.join("tree"), tree).unwrap();
        let tree = run(&repo, &["git", "hash-object", "-t", "tree", "-w", "--literally", "../tree"]);
        let commit = run(&repo, &["git", "-c", "user.name=x", "-c", "user.email=x", "commit-tree", &tree, "-p", &head, "-m", "x"]);
        run(&repo, &["git", "update-ref", "refs/heads/main", &commit]);
        copy.fetch(s.clone(), trust.clone()).unwrap();
        let why = copy.join(s.clone(), folder.clone()).unwrap_err().to_string();
        assert!(why.contains("unsafe name"), "{bad}: {why}");
        assert_eq!("mine", fs::read_to_string(t.join(".victim")).unwrap());
        assert!(!t.join("x").exists());
    }

    // A server that sends you on to another one doesn't get your token or key there.
    let none = || "HTTP/1.1 401 No\r\nWWW-Authenticate: Basic realm=\"x\"\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".to_owned();
    let (other, asked) = stub(move |_| none());
    let (first, _asked) = stub(move |q| {
        let path = q.split(' ').nth(1).unwrap_or_default();
        format!("HTTP/1.1 302 Moved\r\nLocation: http://localhost:{other}{path}\r\nContent-Length: 0\r\nConnection: close\r\n\r\n")
    });
    let s = GitSettings { url: format!("http://127.0.0.1:{first}/notes.git"), token: "secret".into(), ..s };
    assert!(copy.fetch(s.clone(), trust.clone()).is_err());
    assert!(copy.push(s.clone(), trust.clone()).is_err());
    assert!(copy.branches(s, trust.clone()).is_err());
    let access = SyncthingAccess { url: format!("http://127.0.0.1:{first}"), key: "secret".into(), certificate: String::new() };
    let _ = syncthing_state(access, "/tmp", false, trust.clone());
    assert_eq!(Vec::<String>::new(), asked.try_iter().collect::<Vec<_>>());
    assert!(calendar_text("file:///etc/hostname", trust).unwrap_err().to_string().contains("isn't valid"));
}
