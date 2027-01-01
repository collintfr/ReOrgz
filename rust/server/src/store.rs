//! The people that the user knows, in a database next to the chats. It never leaves the server.

use std::path::Path;

use anyhow::{Context, Result};
use orgzly::DateTime;
use parking_lot::Mutex;
use rules::contacts::{Contact, ContactChange, PhoneContact, address_of};
use rusqlite::{Connection, OptionalExtension, Transaction, params};

use crate::mail::Sent;

/// The tables as they are now. A later version adds its own changes after these.
const TABLES: &str = "
CREATE TABLE people (
    id INTEGER PRIMARY KEY,
    name TEXT NOT NULL DEFAULT '',
    phone_name TEXT NOT NULL DEFAULT '',
    note TEXT,
    tells INTEGER NOT NULL DEFAULT 0
);
CREATE TABLE addresses (
    address TEXT PRIMARY KEY,
    person INTEGER NOT NULL REFERENCES people ON DELETE CASCADE,
    on_phone INTEGER NOT NULL DEFAULT 0
) WITHOUT ROWID;
CREATE INDEX addresses_of ON addresses (person);
CREATE TABLE numbers (
    number TEXT NOT NULL,
    person INTEGER NOT NULL REFERENCES people ON DELETE CASCADE,
    PRIMARY KEY (person, number)
) WITHOUT ROWID;
CREATE TABLE sent (
    address TEXT NOT NULL,
    email TEXT NOT NULL,
    at TEXT NOT NULL,
    PRIMARY KEY (address, email)
) WITHOUT ROWID;
CREATE TABLE read_until (account TEXT PRIMARY KEY, at TEXT NOT NULL) WITHOUT ROWID;
CREATE TABLE filed (
    email TEXT PRIMARY KEY,
    address TEXT NOT NULL,
    account TEXT NOT NULL,
    folder TEXT NOT NULL
) WITHOUT ROWID;
CREATE INDEX filed_from ON filed (address, account);
PRAGMA user_version = 1;
";

pub struct Store(Mutex<Connection>);

/// The person with this address. Makes one if nobody has it.
fn person(t: &Transaction, address: &str) -> Result<i64> {
    let known = t.query_row("SELECT person FROM addresses WHERE address = ?", [address], |r| r.get(0)).optional()?;
    if let Some(id) = known {
        return Ok(id);
    }
    t.execute("INSERT INTO people DEFAULT VALUES", [])?;
    let id = t.last_insert_rowid();
    t.execute("INSERT INTO addresses (address, person) VALUES (?, ?)", params![address, id])?;
    Ok(id)
}

/// Makes one person out of two. What the user chose for either one stays.
fn join(t: &Transaction, into: i64, other: i64) -> Result<()> {
    t.execute("UPDATE addresses SET person = ? WHERE person = ?", [into, other])?;
    t.execute("UPDATE OR IGNORE numbers SET person = ? WHERE person = ?", [into, other])?;
    t.execute(
        "UPDATE people SET name = CASE people.name WHEN '' THEN o.name ELSE people.name END, note = coalesce(people.note, o.note), tells = max(people.tells, o.tells)
         FROM (SELECT * FROM people WHERE id = ?2) AS o WHERE people.id = ?1",
        [into, other],
    )?;
    t.execute("DELETE FROM people WHERE id = ?", [other])?;
    Ok(())
}

impl Store {
    pub fn open(file: &Path) -> Result<Store> {
        let db = Connection::open(file).with_context(|| format!("can't open {}", file.display()))?;
        // Only the user of the server may read it, as with the other files.
        std::fs::set_permissions(file, std::os::unix::fs::PermissionsExt::from_mode(0o600))?;
        db.execute_batch("PRAGMA foreign_keys = ON; PRAGMA journal_mode = WAL;")?;
        if db.query_row("PRAGMA user_version", [], |r| r.get::<_, i64>(0))? == 0 {
            db.execute_batch(&format!("BEGIN; {TABLES} COMMIT;"))?;
        }
        Ok(Store(Mutex::new(db)))
    }

    /// Everybody, in no order.
    pub fn all(&self) -> Result<Vec<Contact>> {
        self.contacts("", [])
    }

    pub fn with_address(&self, address: &str) -> Result<Option<Contact>> {
        Ok(self.contacts("WHERE p.id = (SELECT person FROM addresses WHERE address = ?)", [address_of(address)])?.pop())
    }

    pub fn get(&self, id: i64) -> Result<Contact> {
        self.contacts("WHERE p.id = ?", [id])?.pop().context("this contact is gone")
    }

    fn contacts(&self, only: &str, given: impl rusqlite::Params) -> Result<Vec<Contact>> {
        let db = self.0.lock();
        let mut query = db.prepare(&format!(
            "SELECT p.id, CASE p.phone_name WHEN '' THEN p.name ELSE p.phone_name END, p.note, p.tells,
                (SELECT json_group_array(address) FROM addresses WHERE person = p.id),
                (SELECT json_group_array(number) FROM numbers WHERE person = p.id),
                (SELECT count(DISTINCT email) FROM sent JOIN addresses USING (address) WHERE person = p.id),
                (SELECT max(at) FROM sent JOIN addresses USING (address) WHERE person = p.id)
             FROM people p {only}"
        ))?;
        let list = |text: String| serde_json::from_str(&text).unwrap_or_default();
        let found = query.query_map(given, |r| {
            Ok(Contact {
                id: r.get(0)?,
                name: r.get(1)?,
                note: r.get(2)?,
                tells: r.get(3)?,
                addresses: list(r.get(4)?),
                phones: list(r.get(5)?),
                sent: r.get(6)?,
                last: r.get::<_, Option<String>>(7)?.and_then(|t| DateTime::parse(&t)),
            })
        })?;
        Ok(found.collect::<Result<_, _>>()?)
    }

    pub fn change(&self, id: i64, change: &ContactChange) -> Result<Contact> {
        {
            let db = self.0.lock();
            if let Some(tells) = change.tells {
                db.execute("UPDATE people SET tells = ? WHERE id = ?", params![tells, id])?;
            }
            if let Some(note) = &change.note {
                db.execute("UPDATE people SET note = nullif(?, '') WHERE id = ?", params![note, id])?;
            }
        }
        self.get(id)
    }

    /// Until when the server has read the sent email of an account.
    pub fn read_until(&self, account: &str) -> Result<Option<DateTime>> {
        let at: Option<String> = self.0.lock().query_row("SELECT at FROM read_until WHERE account = ?", [account], |r| r.get(0)).optional()?;
        Ok(at.and_then(|t| DateTime::parse(&t)))
    }

    /// Adds the people that the user wrote to. An email that comes again counts once. `own` holds the user's own addresses.
    pub fn add_sent(&self, account: &str, emails: &[Sent], own: &[String], until: DateTime) -> Result<()> {
        let mut db = self.0.lock();
        let t = db.transaction()?;
        for email in emails {
            for (name, address) in &email.to {
                let address = address_of(address);
                if !address.contains('@') || own.iter().any(|o| o.eq_ignore_ascii_case(&address)) {
                    continue;
                }
                let id = person(&t, &address)?;
                if !name.trim().is_empty() && address_of(name) != address {
                    t.execute("UPDATE people SET name = ? WHERE id = ?", params![name.trim(), id])?;
                }
                t.execute("INSERT OR IGNORE INTO sent (address, email, at) VALUES (?, ?, ?)", params![address, email.id, email.at.to_string()])?;
            }
        }
        t.execute("INSERT OR REPLACE INTO read_until (account, at) VALUES (?, ?)", params![account, until.to_string()])?;
        Ok(t.commit()?)
    }

    /// Takes the phone's whole list. Whoever isn't in it any more goes, unless the server knows them from email too.
    pub fn set_phone(&self, contacts: &[PhoneContact]) -> Result<()> {
        let mut db = self.0.lock();
        let t = db.transaction()?;
        t.execute_batch("DELETE FROM numbers; UPDATE people SET phone_name = ''; UPDATE addresses SET on_phone = 0;")?;
        for contact in contacts {
            let mut all: Vec<i64> = Vec::new();
            for address in contact.addresses.iter().map(|a| address_of(a)).filter(|a| a.contains('@')) {
                all.push(person(&t, &address)?);
                t.execute("UPDATE addresses SET on_phone = 1 WHERE address = ?", [&address])?;
            }
            all.sort_unstable();
            all.dedup();
            let id = match all.split_first() {
                Some((first, others)) => {
                    for other in others {
                        join(&t, *first, *other)?;
                    }
                    *first
                }
                None if contact.phones.is_empty() => continue,
                // Someone with only a number has nothing else to know them by, so look for the name they had before.
                None => {
                    let same = "SELECT id FROM people p WHERE name = ? AND NOT EXISTS (SELECT 1 FROM addresses WHERE person = p.id)";
                    match t.query_row(same, [&contact.name], |r| r.get(0)).optional()? {
                        Some(id) => id,
                        None => {
                            t.execute("INSERT INTO people (name) VALUES (?)", [&contact.name])?;
                            t.last_insert_rowid()
                        }
                    }
                }
            };
            t.execute("UPDATE people SET phone_name = ? WHERE id = ?", params![contact.name.trim(), id])?;
            for number in &contact.phones {
                t.execute("INSERT OR IGNORE INTO numbers (number, person) VALUES (?, ?)", params![number.trim(), id])?;
            }
        }
        t.execute_batch(
            "DELETE FROM addresses WHERE on_phone = 0 AND address NOT IN (SELECT address FROM sent)
                AND person NOT IN (SELECT id FROM people WHERE tells OR note IS NOT NULL);
             DELETE FROM people WHERE NOT tells AND note IS NULL
                AND id NOT IN (SELECT person FROM addresses) AND id NOT IN (SELECT person FROM numbers);",
        )?;
        Ok(t.commit()?)
    }

    /// Makes a contact for an address, so that the user can choose "Always tell me" for a new sender.
    pub fn add(&self, name: &str, address: &str) -> Result<Contact> {
        let address = address_of(address);
        {
            let mut db = self.0.lock();
            let t = db.transaction()?;
            let id = person(&t, &address)?;
            t.execute("UPDATE people SET name = ? WHERE id = ? AND name = ''", params![name.trim(), id])?;
            t.commit()?;
        }
        self.with_address(&address)?.context("this contact is gone")
    }

    /// Remembers where the user puts email from a sender.
    pub fn file(&self, email: &str, from: &str, account: &str, folder: &str) -> Result<()> {
        let values = params![email, address_of(from), account, folder];
        self.0.lock().execute("INSERT OR REPLACE INTO filed (email, address, account, folder) VALUES (?, ?, ?, ?)", values)?;
        Ok(())
    }

    /// The folders that the user chose for this sender, the most common one first.
    pub fn folders(&self, from: &str, account: &str) -> Result<Vec<(String, u32)>> {
        let db = self.0.lock();
        let mut query = db.prepare("SELECT folder, count(*) FROM filed WHERE address = ? AND account = ? GROUP BY folder ORDER BY 2 DESC, 1 LIMIT 3")?;
        let found = query.query_map([&address_of(from), account], |r| Ok((r.get(0)?, r.get(1)?)))?;
        Ok(found.collect::<Result<_, _>>()?)
    }
}
