// Answers five questions from the ReOrgz server: accounts, find, read, reply and write. The last two save a draft.
// It talks only to the program that Thunderbird starts for it, and never to a network. The manifest gives it no
// permission to send, move, delete or mark email, so Thunderbird refuses all of that.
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

const answers = {
  /** The address of each email account. Thunderbird also counts its own folders, news and chats as accounts. */
  async accounts() {
    const other = ["none", "local", "nntp", "rss", "im"];
    const all = await messenger.accounts.list(false);
    return all.filter((a) => !other.includes(a.type) && a.identities.length).map((a) => a.identities[0].email);
  },

  /** The newest emails: in the inbox, or with these words in the whole account. */
  async find({ address, since, words, unread, most }) {
    const { account } = await open(address);
    const query = { messagesPerPage: 500, ...(unread && { unread: true }) };
    if (words) {
      Object.assign(query, { accountId: account.id, fullText: words, junk: false });
    } else {
      const [inbox] = await messenger.folders.query({ accountId: account.id, specialUse: ["inbox"] });
      if (!inbox) throw new Error("this account has no inbox in Thunderbird");
      query.folderId = inbox.id;
      if (since) query.fromDate = new Date(since);
    }
    const found = await all(query);
    if (words) {
      // Thunderbird adds new email to its search index only after a while, so look at the latest by hand.
      const known = new Set(found.map((m) => m.id));
      const wanted = words.toLowerCase().split(/\s+/);
      const latest = await all({ accountId: account.id, fromDate: new Date(Date.now() - 3 * 86400000), junk: false, messagesPerPage: 500, ...(unread && { unread: true }) });
      const fits = (m) => wanted.every((w) => `${m.subject} ${m.author}`.toLowerCase().includes(w));
      found.push(...latest.filter((m) => !known.has(m.id) && fits(m)));
    }
    return found.sort((a, b) => b.date - a.date).slice(0, most).map((m) => ({
      id: m.headerMessageId, from: m.author, to: m.recipients.join(", "), subject: m.subject, date: m.date.toISOString(), isRead: m.read,
    }));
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
