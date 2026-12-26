//! Passes questions from the server to the add-on in Thunderbird. Thunderbird starts this program itself and
//! talks to it over its input and output. The server reaches it through a socket file, so there is no port.

use std::collections::HashMap;
use std::os::unix::fs::PermissionsExt;
use std::path::{Path, PathBuf};
use std::sync::{Arc, Mutex};

use anyhow::{Context, Result, bail};
use serde_json::{Value, json};
use tokio::io::{AsyncBufReadExt, AsyncRead, AsyncReadExt, AsyncWrite, AsyncWriteExt, BufReader};
use tokio::net::{UnixListener, UnixStream};
use tokio::sync::{mpsc, oneshot};

/// The add-on's id, which Thunderbird gives to this program as its second word.
pub const ADDON: &str = "thoughty@reorgz";
/// Thunderbird takes at most 1 MB at once.
const MOST_ASKED: u64 = 1_000_000;
const MOST_ANSWERED: usize = 64 << 20;

/// The socket file, if the settings don't name one.
pub fn usual_socket() -> PathBuf {
    std::env::var_os("REORGZ_THUNDERBIRD").map_or_else(
        || std::env::var_os("XDG_RUNTIME_DIR").map_or_else(|| "/run/reorgz-bridge".into(), PathBuf::from).join("reorgz-thunderbird"),
        PathBuf::from,
    )
}

/// Asks the add-on one question.
pub async fn ask(socket: &Path, question: &Value) -> Result<Value> {
    let mut stream = UnixStream::connect(socket).await.context("Thunderbird isn't running, or its ReOrgz add-on is off")?;
    stream.write_all(format!("{question}\n").as_bytes()).await?;
    let mut answer = Vec::new();
    stream.read_to_end(&mut answer).await?;
    let mut answer: Value = serde_json::from_slice(&answer).context("Thunderbird closed before it answered")?;
    if let Some(problem) = answer["problem"].as_str() {
        bail!("Thunderbird said: {problem}");
    }
    Ok(answer["answer"].take())
}

/// One message from Thunderbird: its length, and then JSON. Nothing means that Thunderbird has closed.
pub async fn next(from: &mut (impl AsyncRead + Unpin)) -> Result<Option<Value>> {
    let mut size = [0; 4];
    if from.read_exact(&mut size).await.is_err() {
        return Ok(None);
    }
    let size = u32::from_ne_bytes(size) as usize;
    if size > MOST_ANSWERED {
        bail!("Thunderbird's answer is too long");
    }
    let mut text = vec![0; size];
    from.read_exact(&mut text).await?;
    Ok(Some(serde_json::from_slice(&text)?))
}

pub async fn send(to: &mut (impl AsyncWrite + Unpin), message: &Value) -> Result<()> {
    let text = message.to_string();
    to.write_all(&u32::try_from(text.len())?.to_ne_bytes()).await?;
    to.write_all(text.as_bytes()).await?;
    Ok(to.flush().await?)
}

/// Who waits for which answer.
type Waiting = Arc<Mutex<HashMap<u64, oneshot::Sender<Value>>>>;

async fn serve(stream: UnixStream, id: u64, waiting: Waiting, questions: mpsc::Sender<Value>) -> Result<()> {
    let (from, mut to) = stream.into_split();
    let mut line = String::new();
    BufReader::new(from.take(MOST_ASKED)).read_line(&mut line).await?;
    let mut question: Value = serde_json::from_str(&line)?;
    question.as_object_mut().context("a question is an object")?.insert("id".to_owned(), id.into());
    let (sender, answer) = oneshot::channel();
    waiting.lock().unwrap().insert(id, sender);
    questions.send(question).await?;
    Ok(to.write_all(answer.await?.to_string().as_bytes()).await?)
}

/// Runs until Thunderbird closes. It gets the answers from `from`, and sends the questions to `to`.
pub async fn run(socket: &Path, mut from: impl AsyncRead + Unpin + Send + 'static, mut to: impl AsyncWrite + Unpin) -> Result<()> {
    // An earlier run can leave its file. Only the user of Thunderbird can write in this folder.
    if let Err(e) = std::fs::remove_file(socket)
        && e.kind() != std::io::ErrorKind::NotFound
    {
        return Err(e).with_context(|| format!("can't replace {}", socket.display()));
    }
    let listener = UnixListener::bind(socket).with_context(|| format!("can't make {}", socket.display()))?;
    // The folder decides who can get here. On NixOS that is also the server, through its group.
    std::fs::set_permissions(socket, std::fs::Permissions::from_mode(0o660))?;
    let waiting = Waiting::default();
    let (questions, mut asked) = mpsc::channel::<Value>(16);
    let answered = waiting.clone();
    let listen = async move {
        while let Some(answer) = next(&mut from).await? {
            let waits = answer["id"].as_u64().and_then(|id| answered.lock().unwrap().remove(&id));
            if let Some(waits) = waits {
                _ = waits.send(answer);
            }
        }
        anyhow::Ok(())
    };
    let pass = async {
        while let Some(question) = asked.recv().await {
            send(&mut to, &question).await?;
        }
        anyhow::Ok(())
    };
    let accept = async {
        for id in 1.. {
            let (stream, _) = listener.accept().await?;
            let (waiting, questions) = (waiting.clone(), questions.clone());
            tokio::spawn(async move {
                if let Err(e) = serve(stream, id, waiting.clone(), questions).await {
                    eprintln!("a question failed: {e:#}");
                }
                waiting.lock().unwrap().remove(&id);
            });
        }
        anyhow::Ok(())
    };
    // Reading input can't stop halfway, so it runs on its own.
    let listen = tokio::spawn(listen);
    tokio::select! {
        result = listen => result?,
        result = pass => result,
        result = accept => result,
    }
}

/// Tells Thunderbird which program its add-on may start. NixOS does this by itself.
pub fn register(home: &Path, program: &Path) -> Result<PathBuf> {
    let folder = home.join(".mozilla/native-messaging-hosts");
    std::fs::create_dir_all(&folder)?;
    let file = folder.join("reorgz.json");
    let text = json!({ "name": "reorgz", "description": "Connects Thunderbird to Thoughty", "path": program, "type": "stdio", "allowed_extensions": [ADDON] });
    std::fs::write(&file, format!("{text:#}\n"))?;
    Ok(file)
}
