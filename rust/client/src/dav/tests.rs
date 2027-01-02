use std::io::{BufRead, BufReader, Read, Write};
use std::net::TcpListener;
use std::sync::mpsc::{Receiver, channel};

use super::*;

#[derive(Debug)]
struct Nobody;

impl Trust for Nobody {
    fn host(&self, _: String, _: String) {}
    fn certificates(&self) -> Vec<Vec<u8>> {
        Vec::new()
    }
}

/// A server that gives these answers, one for each question. The receiver gets what it was asked.
fn server(answers: Vec<String>) -> (DavFolder, Receiver<String>) {
    let listener = TcpListener::bind("127.0.0.1:0").unwrap();
    let url = format!("http://{}/my notes", listener.local_addr().unwrap());
    let (send, asked) = channel();
    std::thread::spawn(move || {
        for answer in answers {
            let mut reader = BufReader::new(listener.accept().unwrap().0);
            let (mut question, mut length) = (String::new(), 0);
            loop {
                let mut line = String::new();
                reader.read_line(&mut line).unwrap();
                if let Some(n) = line.to_lowercase().strip_prefix("content-length:") {
                    length = n.trim().parse().unwrap();
                }
                question += &line;
                if line.trim().is_empty() {
                    break;
                }
            }
            let mut body = vec![0; length];
            reader.read_exact(&mut body).unwrap();
            question += &String::from_utf8(body).unwrap();
            send.send(question).unwrap();
            reader.get_mut().write_all(answer.as_bytes()).unwrap();
        }
    });
    let settings = DavSettings { url, user: "me".into(), password: "secret".into(), certificate: String::new() };
    (DavFolder::open(settings, Arc::new(Nobody)).unwrap(), asked)
}

fn answer(status: &str, headers: &str, body: &str) -> String {
    format!("HTTP/1.1 {status}\r\nConnection: close\r\nContent-Length: {}\r\n{headers}\r\n{body}", body.len())
}

#[test]
fn it_signs_in_with_digest_and_reads_every_kind_of_list() {
    let file = |path: &str, more: &str| format!("<D:response><D:href>{path}</D:href><D:propstat><D:prop>{more}</D:prop></D:propstat></D:response>");
    let folder = "<D:resourcetype><D:collection/></D:resourcetype>";
    let list =
        |all: &[String]| answer("207 Multi-Status", "", &format!("<?xml version=\"1.0\"?><D:multistatus xmlns:D=\"DAV:\">{}</D:multistatus>", all.concat()));
    let (dav, asked) = server(vec![
        answer("401 No", "WWW-Authenticate: Digest realm=\"notes\", qop=\"auth\", nonce=\"abc\", algorithm=MD5\r\n", ""),
        list(&[
            file("/my%20notes/", folder),
            file("/my%20notes/sub%20f/", folder),
            file("/my%20notes/.git/", folder),
            file("http://elsewhere.example/other/a.org", ""),
            file("/my%20notes/%C3%BCn&amp;i%23.org", "<D:getetag>\"one\"</D:getetag>"),
            file("/my%20notes/photo.jpg", ""),
        ]),
        list(&[
            file("/my%20notes/sub%20f", folder),
            file("/my%20notes/sub%20f/b.org", "<D:getetag>W/\"x\"</D:getetag><D:getcontentlength>5</D:getcontentlength>"),
        ]),
        answer("401 No", "WWW-Authenticate: Basic realm=\"notes\"\r\n", ""),
    ]);
    // One sign-in lasts for the whole list, or the last question gets another answer.
    let found = dav.list().unwrap();
    let named = |name: &str, revision: &str, etag: Option<&str>| DavFile { name: name.into(), revision: revision.into(), etag: etag.map(str::to_owned) };
    // Older versions saved the same words for a file without a reliable mark.
    assert_eq!(found, [named("ün&i#.org", "\"one\"", Some("\"one\"")), named("sub f/b.org", "W/\"x\" null 5", None)]);
    let all: Vec<String> = asked.try_iter().collect();
    assert!(!all[0].contains("Authorization"));
    assert!(all[1].contains("Authorization: Digest username=\"me\"") && !all.concat().contains("secret"));
    assert!(all[2].starts_with("PROPFIND /my%20notes/sub%20f/ HTTP/1.1"), "{}", all[2]);
}

#[test]
fn saving_never_follows_the_server_to_another_address() {
    let moved = answer("301 Moved", "Location: /elsewhere\r\n", "");
    let (dav, asked) = server(vec![moved, answer("503 Busy", "Retry-After: 120\r\n", ""), answer("412 Changed", "", "")]);
    let SyncError::Failed { kind, detail, .. } = dav.put("a.org", b"* One".to_vec(), None).unwrap_err();
    assert!(kind == Failure::Setup && detail.contains("another address"), "{detail}");
    assert!(matches!(dav.put("a.org", b"* One".to_vec(), None), Err(SyncError::Failed { kind: Failure::Server, wait: Some(120), .. })));
    assert_eq!(dav.put("a.org", b"* One".to_vec(), None), Ok(None));
    let all: Vec<String> = asked.try_iter().collect();
    assert_eq!(all.len(), 3);
    assert!(all.iter().all(|q| q.starts_with("PUT /my%20notes/a.org") && q.contains("If-None-Match: *") && q.ends_with("* One")), "{all:?}");
}
