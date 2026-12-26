// Signs in to Proton Mail Bridge. The program asks one question at a time, and always the same ones,
// so this shows a form and gives each answer when its question comes.
const get = (id) => document.getElementById(id);
const address = new URL("socket", location.href);
address.protocol = address.protocol.replace("http", "ws");
const socket = new WebSocket(address);
socket.binaryType = "arraybuffer";
const say = (text) => socket.send(`${text}\n`);

// The program draws its line again for each letter: back to the start, erase, and write.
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
    else if (letter >= " ") { line = line.slice(0, at) + letter + line.slice(at + 1); at += 1; }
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
  ["username", /^(Username|Please fill username): $/, () => say(given.address)],
  ["password", /^(Password|Please fill password): $/, () => { say(given.password); given.password = ""; }],
  ["code", /^(Two factor code|Please fill two factor code): $/, () => ask("Code from your authenticator app", "text")],
  ["mailbox", /^(Mailbox password|Please fill mailbox password): $/, () => ask("Mailbox password. This is the second password of your Proton account.", "password")],
  // The key would have to be in the server, so use a code.
  ["key", /security key.*\? yes\/.*no.*: $/, () => say("no")],
];

function finish() {
  const said = done.map((l) => l.trim()).filter((l) => l && !/^(Username|Password|Two factor code|Mailbox password|Authenticating|>>>)/.test(l));
  given = null;
  if (said.some((l) => /was added successfully|already logged in/i.test(l))) {
    isDone = true;
    say("exit");
    return show("", "You're signed in. You can go back. Your server looks for email in about a minute.");
  }
  show("account", `Proton didn't sign you in. ${said.at(-1) ?? "Check your address and password."}`);
}

socket.addEventListener("message", (e) => {
  read(decoder.decode(e.data, { stream: true }));
  const isWaiting = line.startsWith(">>>");
  if (!isReady && isWaiting) { isReady = true; start(); }
  else if (given && asked.size && isWaiting) finish();
  else if (given) {
    const link = done.map((l) => /https:\/\/\S+/.exec(l)?.[0]).find(Boolean);
    if (link && !asked.has(link)) { asked.add(link); get("link").href = link; show("check"); }
    for (const [name, words, answer] of QUESTIONS) {
      if (words.test(line) && !asked.has(name)) { asked.add(name); answer(); }
    }
  }
  if (isReady) get("lines").textContent = [...done.slice(-200), line].join("\n");
});
socket.addEventListener("close", () => { if (!isDone) show("", "Proton Mail Bridge has closed. Go back, and choose Sign in again."); });

get("account").addEventListener("submit", (e) => {
  e.preventDefault();
  given = { address: get("address").value.trim(), password: get("password").value };
  get("password").value = "";
  if (isReady) start(); else show("", "Starting Proton Mail Bridge. This can take a minute.");
});
get("more").addEventListener("submit", (e) => { e.preventDefault(); say(get("answer").value); get("answer").value = ""; show("", "Signing in. This can take a minute."); });
get("check").addEventListener("submit", (e) => { e.preventDefault(); say(""); show("", "Signing in. This can take a minute."); });
fetch("account").then((r) => r.json()).then((a) => { if (!get("address").value) get("address").value = a.address; });
