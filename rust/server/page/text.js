// Shows the questions of Proton Mail Bridge and sends the answers.
const get = (id) => document.getElementById(id);
const address = new URL("socket", location.href);
address.protocol = address.protocol.replace("http", "ws");
const socket = new WebSocket(address);
socket.binaryType = "arraybuffer";

// The program draws its line again for each letter: back to the start, erase, and write.
let done = [];
let line = "";
let at = 0;
const erase = /^\x1b\[([0-9;?]*)([A-Za-z])/;
let rest = "";
let isReady = false;
const decoder = new TextDecoder();

function show(text) {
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

socket.addEventListener("message", (e) => {
  show(decoder.decode(e.data, { stream: true }));
  if (!isReady) {
    // It starts with a large picture, which doesn't fit on a phone.
    if (!line.startsWith(">>>")) return;
    isReady = true;
    done = ["Choose Sign in, and answer the questions. Then choose Finish."];
    get("news").textContent = "";
  }
  get("lines").textContent = [...done.slice(-200), line].join("\n");
  get("lines").scrollTop = get("lines").scrollHeight;
  get("text").type = /password[^:]*:\s*$/i.test(line) ? "password" : "text";
});
socket.addEventListener("close", () => { get("news").textContent = "Proton Mail Bridge has closed. You can go back."; });

const say = (text) => socket.send(`${text}\n`);
get("form").addEventListener("submit", (e) => { e.preventDefault(); say(get("text").value); get("text").value = ""; });
for (const button of document.querySelectorAll("[data-say]")) button.addEventListener("click", () => say(button.dataset.say));
