// Signs in to Proton Mail Bridge. The program asks one question at a time, and always the same ones,
// so this shows a form and gives each answer when its question comes.
const get = (id) => document.getElementById(id);
const address = new URL("socket", location.href);
address.protocol = address.protocol.replace("http", "ws");
const socket = new WebSocket(address);
socket.binaryType = "arraybuffer";
// The program shows a question just before it starts to listen.
const say = (text) => setTimeout(() => socket.send(`${text}\n`), 200);

// The program draws its line again for each letter: back to the start, erase, and write. It adds a space after
// a question, and its own log can come right behind. So look at the line after each letter.
let done = [];
let line = "";
let at = 0;
let rest = "";
const erase = /^\x1b\[([0-9;?]*)([A-Za-z])/;
const decoder = new TextDecoder();

function read(text) {
  rest += text;
  while (rest) {
    const letter = rest[0];
    if (letter === "\x1b") {
      const code = erase.exec(rest);
      if (!code && rest.length < 16) return;
      if (code && (code[2] === "J" || code[2] === "K")) line = line.slice(0, at);
      rest = rest.slice(code ? code[0].length : 1);
      continue;
    }
    rest = rest.slice(1);
    if (letter === "\n") { done.push(line.trimEnd()); line = ""; at = 0; }
    else if (letter === "\r") at = 0;
    else if (letter === "\b") at = Math.max(0, at - 1);
    else if (letter >= " ") { line = line.slice(0, at) + letter + line.slice(at + 1); at += 1; notice(line.trimEnd()); }
  }
}

let isReady = false;
/** What the user typed, until the program asks for it. */
let given = null;
/** The questions of this try. The program can draw a question again, but wants only one answer. */
let asked = new Set();
let isDone = false;

function show(part, news = "") {
  for (const id of ["account", "more", "check"]) get(id).hidden = id !== part;
  get("news").textContent = news;
  get(part)?.querySelector("input:placeholder-shown, input")?.focus();
}

function start() {
  if (!given || !isReady) return;
  done = [];
  asked = new Set();
  say("login");
  show("", "Signing in. This can take a minute.");
}

/** Asks the user something that only they know. */
function ask(question, kind) {
  get("question").textContent = question;
  get("answer").type = kind;
  get("answer").inputMode = kind === "text" ? "numeric" : "";
  get("answer").value = "";
  show("more");
}

const QUESTIONS = [
  ["username", /^(Username|Please fill username):$/, () => say(given.address)],
  ["password", /^(Password|Please fill password):$/, () => { say(given.password); given.password = ""; }],
  ["code", /^(Two factor code|Please fill two factor code):$/, () => ask("Code from your authenticator app", "text")],
  ["mailbox", /^(Mailbox password|Please fill mailbox password):$/, () => ask("Mailbox password. This is the second password of your Proton account.", "password")],
  // The key would have to be in the server, so use a code.
  ["key", /security key.*\? yes\/no:$/, () => say("no")],
];

function finish() {
  const isLog = /^(TRAC|DEBU|INFO|WARN|ERRO|FATA|PANI)\[/;
  const said = done.map((l) => l.trim()).filter((l) => l && !isLog.test(l));
  given = null;
  if (said.some((l) => /was added successfully|already logged in/i.test(l))) {
    isDone = true;
    say("exit");
    return show("", "You're signed in. Go back to see how your server gets your email.");
  }
  const why = said.findLast((l) => !/^(Username|Password|Two factor code|Mailbox password|Authenticating|>>>)/.test(l));
  show("account", `Proton didn't sign you in. ${why ?? "Check your address and password."}`);
}

/** Looks at the line that the program writes now, and does what it asks for. */
function notice(now) {
  if (now === ">>>" && !isReady) { isReady = true; start(); }
  else if (now === ">>>" && given && asked.size) finish();
  if (!given) return;
  for (const [name, words, answer] of QUESTIONS) {
    if (words.test(now) && !asked.has(name)) { asked.add(name); answer(); }
  }
}

socket.addEventListener("message", (e) => {
  read(decoder.decode(e.data, { stream: true }));
  const link = given && done.map((l) => /https:\/\/verify\.proton\.me\/\S+/.exec(l)?.[0]).find(Boolean);
  if (link && !asked.has(link)) { asked.add(link); get("link").href = link; show("check"); }
  if (isReady) get("lines").textContent = [...done.slice(-200), line].join("\n");
});
// The app goes back when it sees this address.
socket.addEventListener("close", () => { if (isDone) location.href = "reorgz:done"; else show("", "Proton Mail Bridge has closed. Go back, and choose Sign in again."); });

get("account").addEventListener("submit", (e) => {
  e.preventDefault();
  given = { address: get("address").value.trim(), password: get("password").value };
  get("password").value = "";
  if (isReady) start(); else show("", "Starting Proton Mail Bridge. This can take a minute.");
});
get("more").addEventListener("submit", (e) => { e.preventDefault(); say(get("answer").value); get("answer").value = ""; show("", "Signing in. This can take a minute."); });
get("check").addEventListener("submit", (e) => { e.preventDefault(); say(""); show("", "Signing in. This can take a minute."); });
fetch("account").then((r) => r.json()).then((a) => { if (!get("address").value) get("address").value = a.address; });
