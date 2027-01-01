// Answers questions from the ReOrgz server. `reply` and `write` save a draft, and `change` marks and moves email.
// It talks only to the program that Thunderbird starts for it, and never to a network. The manifest gives it no
// permission to send or delete email, so Thunderbird refuses both. `change` never moves email to the trash.
"use strict";

const same = (a, b) => a.toLowerCase() === b.toLowerCase();

/** The account with this address, and the identity to write as. */
async function open(address) {
  for (const account of await messenger.accounts.list(false)) {
    const identity = account.identities.find((i) => same(i.email, address));
    if (identity) return { account, identity };
  }
  throw new Error(`Thunderbird has no account with the address ${address}`);
}

/** Every email that fits, over all the pages of the answer. */
async function all(query) {
  let page = await messenger.messages.query(query);
  const found = [...page.messages];
  while (page.id) {
    page = await messenger.messages.continueList(page.id);
    found.push(...page.messages);
  }
  return found;
}

/** One email. Thunderbird's own numbers change when it restarts, so the server never sees them. */
async function get(address, email) {
  const { account, identity } = await open(address);
  const [message] = await all({ accountId: account.id, headerMessageId: email });
  if (!message) throw new Error("Thunderbird can't find this email any more");
  return { message, identity };
}

/** Each folder of an account, with the name that the user sees, such as "Classes/History". */
async function folders(account) {
  const all = await messenger.folders.query({ accountId: account.id, isRoot: false, isVirtual: false });
  const names = new Map();
  const found = [];
  // A folder comes after the one that holds it.
  for (const folder of all.sort((a, b) => a.path.length - b.path.length)) {
    const above = names.get(folder.path.slice(0, folder.path.lastIndexOf("/")));
    const name = above ? `${above}/${folder.name}` : folder.name;
    names.set(folder.path, name);
    found.push({ id: folder.id, name, path: folder.path, uses: folder.specialUse, isGoing: folder.specialUse.some((u) => u === "trash" || u === "junk") });
  }
  return found;
}

/** The folder with this name. Makes it, and the folders that hold it, if they aren't there. */
async function target(account, wanted) {
  // The account has its own folders for these two, whatever it calls them.
  const use = { Trash: "trash", Archive: "archives" }[wanted];
  const own = use && (await folders(account)).find((f) => f.uses.includes(use));
  if (own) return own.id;
  if (use === "trash") throw new Error("this account has no trash");
  let place = account.rootFolder.id;
  let name = "";
  for (const part of wanted.split("/")) {
    name = name ? `${name}/${part}` : part;
    const old = (await folders(account)).find((f) => same(f.name, name));
    if (old?.isGoing) throw new Error("only you can delete email or call it junk");
    place = old ? old.id : (await messenger.folders.create(place, part)).id;
  }
  return place;
}

/** Opens a folder on the screen until these emails show there. Thunderbird learns what is in a folder only then. */
async function refresh(place, emails) {
  const [tab] = await messenger.mailTabs.query({});
  if (!tab) return;
  const last = tab.displayedFolder;
  await messenger.mailTabs.update(tab.id, { displayedFolder: place });
  for (let i = 0; i < 40; i++) {
    const known = new Set((await all({ folderId: place })).map((m) => m.headerMessageId));
    if (emails.every((e) => known.has(e))) break;
    await new Promise((done) => setTimeout(done, 500));
  }
  if (last) await messenger.mailTabs.update(tab.id, { displayedFolder: last.id });
}

/** Saves what a writing window holds as a draft, and closes the window. */
async function save(tab, details) {
  try {
    await messenger.compose.setComposeDetails(tab.id, details);
    await messenger.compose.saveMessage(tab.id, { mode: "draft" });
  } finally {
    await messenger.tabs.remove(tab.id);
  }
  return true;
}

/** How often new email came into an inbox, and who waits for the next one. */
let came = 0;
const waiting = new Set();
messenger.messages.onNewMailReceived.addListener(() => {
  came++;
  for (const tell of waiting) tell();
  waiting.clear();
});

const answers = {
  /** Answers once the count differs from the one that the server knows, or after ten minutes. */
  async wait({ seen }) {
    if (came === seen) {
      await new Promise((done) => {
        waiting.add(done);
        setTimeout(() => { waiting.delete(done); done(); }, 600000);
      });
    }
    return came;
  },

  /** The address of each email account. Thunderbird also counts its own folders, news and chats as accounts. */
  async accounts() {
    const other = ["none", "local", "nntp", "rss", "im"];
    const all = await messenger.accounts.list(false);
    return all.filter((a) => !other.includes(a.type) && a.identities.length).map((a) => a.identities[0].email);
  },

  /** The newest emails that fit: in the inbox, or in the whole account. */
  async find({ address, since, until, words, people, unread, everywhere, most }) {
    const { account } = await open(address);
    const query = { messagesPerPage: 500, ...(unread && { unread: true }) };
    if (since) query.fromDate = new Date(since);
    if (until) query.toDate = new Date(new Date(until) - 1);
    if (words || everywhere) {
      Object.assign(query, { accountId: account.id, junk: false, ...(words && { fullText: words }) });
    } else {
      const [inbox] = await messenger.folders.query({ accountId: account.id, specialUse: ["inbox"] });
      if (!inbox) throw new Error("this account has no inbox in Thunderbird");
      query.folderId = inbox.id;
    }
    const found = [];
    if (people?.length) {
      const known = new Set();
      for (const person of people) {
        for (const side of ["author", "recipients"]) {
          const fits = (await all({ ...query, [side]: person })).filter((m) => !known.has(m.id));
          for (const m of fits) known.add(m.id);
          found.push(...fits);
        }
      }
    } else {
      found.push(...await all(query));
    }
    if (words && !people?.length) {
      // Thunderbird adds new email to its search index only after a while, so look at the latest by hand.
      const known = new Set(found.map((m) => m.id));
      const wanted = words.toLowerCase().split(/\s+/);
      const { fullText, ...rest } = query;
      const latest = await all({ ...rest, fromDate: new Date(Math.max(Date.now() - 3 * 86400000, query.fromDate ?? 0)) });
      const fits = (m) => wanted.every((w) => `${m.subject} ${m.author}`.toLowerCase().includes(w));
      found.push(...latest.filter((m) => !known.has(m.id) && fits(m)));
    }
    return found.sort((a, b) => b.date - a.date).slice(0, most).map((m) => ({
      id: m.headerMessageId, from: m.author, to: m.recipients.join(", "), subject: m.subject, date: m.date.toISOString(), isRead: m.read,
    }));
  },

  /** Who the user wrote to since a day. */
  async sent({ address, since }) {
    const { account } = await open(address);
    const folders = await messenger.folders.query({ accountId: account.id, specialUse: ["sent"] });
    const found = [];
    for (const folder of folders) found.push(...await all({ messagesPerPage: 500, folderId: folder.id, fromDate: new Date(since) }));
    return found.map((m) => ({ id: m.headerMessageId, date: m.date.toISOString(), to: [...m.recipients, ...m.ccList] }));
  },

  /** Whether the user has read an email, and the parts that hold its text. The server turns them into plain text. */
  async read({ address, email }) {
    const { message } = await get(address, email);
    const parts = await messenger.messages.listInlineTextParts(message.id);
    return { isRead: message.read, parts: parts.map(({ contentType, content }) => ({ kind: contentType, text: content })) };
  },

  async reply({ address, email, text }) {
    const { message, identity } = await get(address, email);
    const tab = await messenger.compose.beginReply(message.id, "replyToSender", { identityId: identity.id, isPlainText: true });
    const { plainTextBody } = await messenger.compose.getComposeDetails(tab.id);
    return save(tab, { plainTextBody: `${text}\n\n${plainTextBody.trimStart()}` });
  },

  /** The names of the folders that email can go to. */
  async folders({ address }) {
    const { account } = await open(address);
    return (await folders(account)).filter((f) => !f.isGoing).map((f) => f.name);
  },

  /** Marks emails as read or unread, moves them to a folder, or both. */
  async change({ address, emails, read, folder }) {
    const { account } = await open(address);
    const going = new Set((await folders(account)).filter((f) => f.isGoing).map((f) => f.id));
    const place = folder ? await target(account, folder) : null;
    // An email that is in the trash already needs no move.
    going.delete(place);
    const move = [];
    let missing = 0;
    for (const email of emails) {
      const found = (await all({ accountId: account.id, headerMessageId: email })).filter((m) => !going.has(m.folder.id));
      if (!found.length) missing++;
      if (typeof read === "boolean") for (const m of found) await messenger.messages.update(m.id, { read });
      // An email to yourself is in two folders. The one in the inbox moves.
      if (place && found.length && !found.some((m) => m.folder.id === place)) {
        move.push(found.find((m) => m.folder.specialUse.includes("inbox")) ?? found[0]);
      }
    }
    if (move.length) {
      await messenger.messages.move(move.map((m) => m.id), place);
      await refresh(place, move.map((m) => m.headerMessageId));
    }
    if (missing) throw new Error(`Thunderbird can't find ${missing} of these emails any more. The others are done`);
    return true;
  },

  async write({ address, to, subject, text }) {
    const { identity } = await open(address);
    const tab = await messenger.compose.beginNew({ identityId: identity.id, isPlainText: true });
    return save(tab, { to: [to], subject, plainTextBody: text });
  },
};

function connect() {
  const port = messenger.runtime.connectNative("reorgz");
  port.onMessage.addListener(async ({ id, ask, ...rest }) => {
    try {
      if (!Object.hasOwn(answers, ask)) throw new Error("this add-on doesn't know the question. Update it");
      port.postMessage({ id, answer: await answers[ask](rest) });
    } catch (e) {
      port.postMessage({ id, problem: String(e?.message ?? e) });
    }
  });
  port.onDisconnect.addListener(() => {
    console.error("The ReOrgz program stopped.", port.error);
    setTimeout(connect, 10000);
  });
}

connect();
