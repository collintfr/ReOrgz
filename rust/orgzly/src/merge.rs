//! Joins two edited copies of a notebook.

use std::collections::HashMap;
use std::fmt;
use std::sync::Arc;

use crate::actions::LAST_REPEAT;
use crate::diff;
use crate::document::Document;
use crate::entry::{Entry, Heading, Keywords, Plan};
use crate::text::{compare, distinct, is_blank, split_lines, trim, trim_end};
use crate::timestamp::Timestamp;

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
#[cfg_attr(feature = "phone", derive(uniffi::Enum))]
pub enum Keep {
    Mine,
    Theirs,
    Both,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
#[cfg_attr(feature = "phone", derive(uniffi::Enum))]
pub enum Part {
    Heading,
    Dates,
    Properties,
    Text,
    RemovedHere,
    RemovedThere,
    FileStart,
}

/// These names are part of each conflict's id, so they must never change.
impl fmt::Display for Part {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        f.write_str(match self {
            Part::Heading => "HEADING",
            Part::Dates => "DATES",
            Part::Properties => "PROPERTIES",
            Part::Text => "TEXT",
            Part::RemovedHere => "REMOVED_HERE",
            Part::RemovedThere => "REMOVED_THERE",
            Part::FileStart => "FILE_START",
        })
    }
}

/// Two edits of the same text that can't be joined. `id` stays the same when you merge the same
/// three texts again, so a choice can be applied later.
#[derive(Clone, Debug, PartialEq, Eq)]
#[cfg_attr(feature = "phone", derive(uniffi::Record))]
pub struct Conflict {
    pub id: String,
    pub path: Vec<String>,
    pub part: Part,
    pub mine: String,
    pub theirs: String,
}

/// `text` uses "mine" for every conflict that has no choice yet.
#[derive(Clone, Debug, PartialEq, Eq)]
#[cfg_attr(feature = "phone", derive(uniffi::Record))]
pub struct MergeResult {
    pub text: String,
    pub conflicts: Vec<Conflict>,
}

/// Joins two edited copies of a notebook. It matches headings first, then joins each part of an
/// entry on its own. It never drops text silently: if one side removes an entry that the other
/// side edits, it keeps the entry and reports a conflict.
///
/// `base` is the last text that both sides had. Pass `None` if it isn't known.
pub fn merge(base: Option<&str>, mine: &str, theirs: &str, choices: &HashMap<String, Keep>, defaults: &Arc<Keywords>) -> MergeResult {
    let whole = |text: &str| MergeResult { text: text.to_owned(), conflicts: Vec::new() };
    if mine == theirs || base == Some(theirs) {
        return whole(mine);
    }
    if base == Some(mine) {
        return whole(theirs);
    }
    let mut merger = Merger { choices, conflicts: Vec::new(), seen: HashMap::new() };
    let read = |text: &str| Document::parse_with(text, defaults.clone());
    let (o, a, b) = (base.map(read), read(mine), read(theirs));
    let preamble = merger.merge_text(o.as_ref().map(Document::preamble), a.preamble(), b.preamble(), &[], Part::FileStart);
    let entries = merger.merge_nodes(&o.as_ref().map(tree).unwrap_or_default(), &tree(&a), &tree(&b), &[]);
    let mut text = if entries.is_empty() { preamble } else { ended(&preamble) };
    for e in &entries {
        text += e.terminated().raw();
    }
    MergeResult { text, conflicts: merger.conflicts }
}

struct Node {
    entry: Entry,
    children: Vec<Node>,
    key: String,
    raw: String,
    /// The dates, drawer and text, to find a renamed entry.
    content: String,
}

fn tree(doc: &Document) -> Vec<Node> {
    fn build(doc: &Document, range: std::ops::Range<usize>) -> Vec<Node> {
        let mut result = Vec::new();
        let mut i = range.start;
        while i < range.end {
            let sub = doc.subtree(i);
            let entry = doc.entries()[i].clone();
            let children = build(doc, i + 1..sub.end);
            let mut raw = entry.terminated().raw().to_owned();
            raw.extend(children.iter().map(|c| c.raw.as_str()));
            result.push(Node {
                key: entry.property("ID").map_or_else(|| format!("title:{}", entry.title()), |id| format!("id:{id}")),
                content: format!("{}{}{}", entry.planning(), entry.drawer(), entry.text()),
                raw,
                entry,
                children,
            });
            i = sub.end;
        }
        result
    }
    build(doc, 0..doc.entries().len())
}

fn flatten(node: &Node) -> Vec<Entry> {
    std::iter::once(node.entry.clone()).chain(node.children.iter().flat_map(flatten)).collect()
}

/// Pairs nodes with the same key, then pairs renamed nodes whose text is the same. The result
/// holds the partner of each node in `from`.
fn pair(from: &[&Node], to: &[&Node]) -> Vec<Option<usize>> {
    let mut result = vec![None; from.len()];
    let mut used = vec![false; to.len()];
    let mut pass = |test: &dyn Fn(&Node, &Node) -> bool| {
        for (n, partner) in from.iter().zip(&mut result) {
            if partner.is_none()
                && let Some(found) = (0..to.len()).find(|&i| !used[i] && test(n, to[i]))
            {
                used[found] = true;
                *partner = Some(found);
            }
        }
    };
    pass(&|n, other| n.raw == other.raw);
    pass(&|n, other| n.key == other.key);
    pass(&|n, other| {
        (!is_blank(&n.content) || !n.children.is_empty())
            && n.content == other.content
            && n.children.iter().map(|c| &c.key).eq(other.children.iter().map(|c| &c.key))
    });
    result
}

/// Turns a list of partners around.
fn reverse(partners: &[Option<usize>], size: usize) -> Vec<Option<usize>> {
    let mut result = vec![None; size];
    for (i, partner) in partners.iter().enumerate() {
        if let Some(p) = partner {
            result[*p] = Some(i);
        }
    }
    result
}

/// Starts from the order in `first`, then places the entries that only the second side has after
/// the entry that came before them. Each item holds a place in the first and in the second list.
fn place(partner: &[Option<usize>], back: &[Option<usize>]) -> Vec<(Option<usize>, Option<usize>)> {
    let mut order: Vec<_> = partner.iter().enumerate().map(|(i, p)| (Some(i), *p)).collect();
    for (i, _) in back.iter().enumerate().filter(|(_, b)| b.is_none()) {
        let at = i.checked_sub(1).and_then(|before| order.iter().position(|o| o.1 == Some(before))).map_or(0, |at| at + 1);
        order.insert(at, (None, Some(i)));
    }
    order
}

/// The joined value, and whether both sides changed it in different ways.
fn pick<T: PartialEq>(base: T, mine: T, theirs: T) -> (T, bool) {
    if mine == theirs || theirs == base {
        (mine, false)
    } else if mine == base {
        (theirs, false)
    } else {
        (mine, true)
    }
}

fn ended(text: &str) -> String {
    let gap = if text.is_empty() || text.ends_with('\n') { "" } else { "\n" };
    format!("{text}{gap}")
}

struct Merger<'a> {
    choices: &'a HashMap<String, Keep>,
    conflicts: Vec<Conflict>,
    seen: HashMap<String, usize>,
}

impl Merger<'_> {
    fn conflict(&mut self, path: &[String], part: Part, mine: &str, theirs: &str) -> Keep {
        self.decide(path, part, mine, theirs).unwrap_or(Keep::Mine)
    }

    /// Returns the user's choice, or records the conflict and returns `None`.
    fn decide(&mut self, path: &[String], part: Part, mine: &str, theirs: &str) -> Option<Keep> {
        let name = format!("{part}:{}", path.join("/"));
        let count = self.seen.entry(name.clone()).or_default();
        *count += 1;
        let id = format!("{name}#{count}");
        let choice = self.choices.get(&id).copied();
        if choice.is_none() {
            self.conflicts.push(Conflict { id, path: path.to_vec(), part, mine: mine.to_owned(), theirs: theirs.to_owned() });
        }
        choice
    }

    fn merge_nodes(&mut self, base: &[Node], mine: &[Node], theirs: &[Node], path: &[String]) -> Vec<Entry> {
        let (b_refs, m_refs, t_refs): (Vec<&Node>, Vec<&Node>, Vec<&Node>) = (base.iter().collect(), mine.iter().collect(), theirs.iter().collect());
        let base_mine = pair(&b_refs, &m_refs);
        let base_theirs = pair(&b_refs, &t_refs);
        let mine_base = reverse(&base_mine, mine.len());
        let theirs_base = reverse(&base_theirs, theirs.len());
        let shared: Vec<(usize, usize)> = base_mine.iter().zip(&base_theirs).filter_map(|(m, t)| Some(((*m)?, (*t)?))).collect();
        let mut mine_theirs = vec![None; mine.len()];
        for &(m, t) in &shared {
            mine_theirs[m] = Some(t);
        }
        // Entries that both sides added with the same title.
        let new = |partners: &[Option<usize>]| -> Vec<usize> { (0..partners.len()).filter(|&i| partners[i].is_none()).collect() };
        let (new_mine, new_theirs) = (new(&mine_base), new(&theirs_base));
        let added = pair(&new_mine.iter().map(|&i| &mine[i]).collect::<Vec<_>>(), &new_theirs.iter().map(|&i| &theirs[i]).collect::<Vec<_>>());
        for (&m, partner) in new_mine.iter().zip(added) {
            if let Some(p) = partner {
                mine_theirs[m] = Some(new_theirs[p]);
            }
        }
        let theirs_mine = reverse(&mine_theirs, theirs.len());

        // Start from the side that changed the order.
        let mine_moved = !shared.is_sorted_by_key(|s| s.0);
        let theirs_moved = !shared.is_sorted_by_key(|s| s.1);
        let order = if theirs_moved && !mine_moved {
            place(&theirs_mine, &mine_theirs).into_iter().map(|(t, m)| (m, t)).collect()
        } else {
            place(&mine_theirs, &theirs_mine)
        };

        let mut result = Vec::new();
        for (m, t) in order {
            let b = m.and_then(|m| mine_base[m]).or_else(|| t.and_then(|t| theirs_base[t])).map(|b| &base[b]);
            match (m.map(|m| &mine[m]), t.map(|t| &theirs[t])) {
                (Some(m), Some(t)) => {
                    let here = [path, &[m.entry.title().to_owned()]].concat();
                    result.push(self.merge_entry(b.map(|b| &b.entry), &m.entry, &t.entry, &here));
                    result.extend(self.merge_nodes(b.map_or(&[], |b| &b.children), &m.children, &t.children, &here));
                }
                (Some(m), None) => result.extend(self.keep_or_remove(b, m, path, Part::RemovedThere)),
                (None, Some(t)) => result.extend(self.keep_or_remove(b, t, path, Part::RemovedHere)),
                (None, None) => {}
            }
        }
        result
    }

    /// Handles an entry that only one side still has.
    fn keep_or_remove(&mut self, base: Option<&Node>, left: &Node, path: &[String], part: Part) -> Vec<Entry> {
        let Some(base) = base else { return flatten(left) };
        if base.raw == left.raw {
            return Vec::new();
        }
        let here = [path, &[left.entry.title().to_owned()]].concat();
        let removed_here = part == Part::RemovedHere;
        let (mine, theirs) = if removed_here { ("", left.raw.as_str()) } else { (left.raw.as_str(), "") };
        let kept = match self.decide(&here, part, mine, theirs) {
            // With no choice yet, keep the edited entry so that nothing is lost.
            None | Some(Keep::Both) => true,
            Some(keep) => (keep == Keep::Theirs) == removed_here,
        };
        if kept { flatten(left) } else { Vec::new() }
    }

    fn merge_entry(&mut self, base: Option<&Entry>, mine: &Entry, theirs: &Entry, path: &[String]) -> Entry {
        let (a, b, o) = (mine.terminated(), theirs.terminated(), base.map(Entry::terminated));
        let o = o.as_ref();
        if a.raw() == b.raw() || o.is_some_and(|o| o.raw() == b.raw()) {
            return a;
        }
        if o.is_some_and(|o| o.raw() == a.raw()) {
            return b;
        }
        let mut result = a.clone();
        if a.headline() != b.headline() && o.is_none_or(|o| o.headline() != b.headline()) {
            result = if o.is_some_and(|o| o.headline() == a.headline()) {
                result.with_heading(Heading { level: result.level(), ..b.heading().clone() })
            } else {
                self.merge_headline(o, &a, &b, path)
            };
        }
        result = self.merge_dates(o, result, &a, &b, path);
        result = self.merge_properties(o, result, &a, &b, path);
        result.with_body(&self.merge_text(o.map(Entry::body), a.body(), b.body(), path, Part::Text))
    }

    fn merge_headline(&mut self, o: Option<&Entry>, a: &Entry, b: &Entry, path: &[String]) -> Entry {
        let (state, state_clash) = pick(o.and_then(Entry::state), a.state(), b.state());
        let (priority, priority_clash) = pick(o.and_then(Entry::priority), a.priority(), b.priority());
        let (title, title_clash) = pick(o.map(Entry::title), Some(a.title()), Some(b.title()));
        let mut tags = distinct(a.tags().iter().chain(b.tags()).cloned());
        let kept = |t: &String| a.tags().contains(t) && b.tags().contains(t);
        tags.retain(|t| kept(t) || !o.is_some_and(|o| o.tags().contains(t)));
        let picked = title.unwrap_or_default().to_owned();
        let joined = a.with_heading(Heading { level: a.level(), state: state.map(str::to_owned), priority, title: picked.clone(), tags });
        if !state_clash && !priority_clash && !title_clash {
            return joined;
        }
        // The new line can read in another way, because each side can have its own task words.
        let mut chosen = joined.heading().clone();
        match self.conflict(path, Part::Heading, trim(a.headline()), trim(b.headline())) {
            Keep::Mine => {}
            Keep::Theirs => {
                chosen.state = if state_clash { b.state() } else { state }.map(str::to_owned);
                chosen.priority = if priority_clash { b.priority() } else { priority };
                chosen.title = if title_clash { b.title().to_owned() } else { picked };
            }
            Keep::Both if title_clash => chosen.title = format!("{} / {}", a.title(), b.title()),
            Keep::Both => {}
        }
        joined.with_heading(chosen)
    }

    fn merge_dates(&mut self, o: Option<&Entry>, target: Entry, a: &Entry, b: &Entry, path: &[String]) -> Entry {
        if a.planning() == b.planning() || b.planning() == o.map_or("", Entry::planning) {
            return target;
        }
        let mut result = target;
        let mut clashes: Vec<(Plan, Option<Timestamp>)> = Vec::new();
        for plan in [Plan::Scheduled, Plan::Deadline] {
            let (value, clash) = pick(o.and_then(|o| o.plan(plan)), a.plan(plan), b.plan(plan));
            if clash {
                clashes.push((plan, b.plan(plan)));
            } else if value != a.plan(plan) {
                result = result.with_plan(plan, value.as_ref());
            }
        }
        // Two finish times differ by moments and need no decision. Keep the later one.
        let (mut closed, both) = pick(o.and_then(Entry::closed), a.closed(), b.closed());
        if both && b.closed().is_some_and(|b| closed.as_ref().is_none_or(|a| b.start() > a.start())) {
            closed = b.closed();
        }
        if closed != a.closed() {
            result = result.with_plan(Plan::Closed, closed.as_ref());
        }
        if !clashes.is_empty() && self.conflict(path, Part::Dates, trim(a.planning()), trim(b.planning())) == Keep::Theirs {
            result = clashes.iter().fold(result, |e, (plan, value)| e.with_plan(*plan, value.as_ref()));
        }
        result
    }

    fn merge_properties(&mut self, o: Option<&Entry>, target: Entry, a: &Entry, b: &Entry, path: &[String]) -> Entry {
        if a.drawer() == b.drawer() || b.drawer() == o.map_or("", Entry::drawer) {
            return target;
        }
        let mut result = target;
        let mut clashes: Vec<(String, &str)> = Vec::new();
        let names = [Some(a), Some(b), o].into_iter().flatten().flat_map(Entry::properties).map(|p| p.name.to_uppercase());
        for name in distinct(names) {
            let (mine, theirs) = (a.property(&name), b.property(&name));
            let (value, clash) = pick(o.and_then(|o| o.property(&name)), mine, theirs);
            if !clash {
                if value != mine {
                    result = result.with_property(&name, value);
                }
            } else if name == LAST_REPEAT {
                // A machine writes this one, so take the later value.
                let (mine, theirs) = (mine.unwrap_or_default(), theirs.unwrap_or_default());
                result = result.with_property(&name, Some(if compare(theirs, mine).is_gt() { theirs } else { mine }));
            } else {
                clashes.push((name, theirs.unwrap_or_default()));
            }
        }
        if !clashes.is_empty() && self.conflict(path, Part::Properties, trim(a.drawer()), trim(b.drawer())) == Keep::Theirs {
            result = clashes.iter().fold(result, |e, (name, value)| e.with_property(name, Some(*value).filter(|v| !v.is_empty())));
        }
        result
    }

    fn merge_text(&mut self, o: Option<&str>, a: &str, b: &str, path: &[String], part: Part) -> String {
        if a == b || o == Some(b) {
            return a.to_owned();
        }
        if o == Some(a) || (o.is_none() && is_blank(a)) {
            return b.to_owned();
        }
        if o.is_none() && is_blank(b) {
            return a.to_owned();
        }
        let (base, mine, theirs) = (ended(o.unwrap_or_default()), ended(a), ended(b));
        if let Some(joined) = diff::merge(&split_lines(&base), &split_lines(&mine), &split_lines(&theirs)) {
            return joined.concat();
        }
        match self.conflict(path, part, trim_end(a), trim_end(b)) {
            Keep::Mine => mine,
            Keep::Theirs => theirs,
            Keep::Both => mine + &theirs,
        }
    }
}
