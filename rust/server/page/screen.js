// Shows the hidden screen of the server through noVNC. It passes on taps and what the user types.
import RFB from "/novnc/core/rfb.js";
import keysyms from "/novnc/core/input/keysymdef.js";

const get = (id) => document.getElementById(id);
const address = new URL("socket", location.href);
address.protocol = address.protocol.replace("http", "ws");
const screen = new RFB(get("view"), address.href);
screen.scaleViewport = true;

screen.addEventListener("connect", () => { get("news").textContent = ""; });
screen.addEventListener("disconnect", () => { get("news").textContent = "The window has closed. Go back, and choose Sign in again."; });

const press = (key) => screen.sendKey(key);
get("form").addEventListener("submit", (e) => {
  e.preventDefault();
  for (const letter of get("text").value) press(keysyms.lookup(letter.codePointAt(0)));
  get("text").value = "";
});
for (const button of document.querySelectorAll("[data-key]")) button.addEventListener("click", () => press(Number(button.dataset.key)));

/** Lets a button switch something on and off. */
function toggle(id, change) {
  get(id).addEventListener("click", () => {
    const on = get(id).ariaPressed !== "true";
    get(id).ariaPressed = String(on);
    change(on);
  });
}
toggle("hide", (on) => { get("text").type = on ? "password" : "text"; });
toggle("move", (on) => { screen.dragViewport = on; });
toggle("near", (on) => {
  screen.scaleViewport = !on;
  screen.clipViewport = on;
  screen.dragViewport = on;
  get("move").hidden = !on;
  get("move").ariaPressed = String(on);
});
