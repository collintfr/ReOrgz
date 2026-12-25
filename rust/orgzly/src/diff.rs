//! Compares and joins lists of lines.

use crate::text::{is_line_break, split_lines};

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
#[cfg_attr(feature = "phone", derive(uniffi::Enum))]
pub enum Side {
    Same,
    Removed,
    Added,
}

#[derive(Clone, Debug, PartialEq, Eq)]
#[cfg_attr(feature = "phone", derive(uniffi::Record))]
pub struct DiffLine {
    pub side: Side,
    pub text: String,
}

/// Pairs of matching positions in `a` and `b`, in order.
pub fn matches<T: PartialEq>(a: &[T], b: &[T]) -> Vec<(usize, usize)> {
    let head = a.iter().zip(b).take_while(|(x, y)| x == y).count();
    let tail = a[head..].iter().rev().zip(b[head..].iter().rev()).take_while(|(x, y)| x == y).count();
    let (x, y) = (&a[head..a.len() - tail], &b[head..b.len() - tail]);
    let (n, m) = (x.len(), y.len());
    let mut result: Vec<(usize, usize)> = (0..head).map(|i| (i, i)).collect();
    // Very large rewrites count as one change, so this never needs too much memory.
    if n > 0 && m > 0 && n.saturating_mul(m) <= 4_000_000 {
        let width = m + 1;
        let mut best = vec![0u32; (n + 1) * width];
        for i in (0..n).rev() {
            for j in (0..m).rev() {
                best[i * width + j] = if x[i] == y[j] { best[(i + 1) * width + j + 1] + 1 } else { best[(i + 1) * width + j].max(best[i * width + j + 1]) };
            }
        }
        let (mut i, mut j) = (0, 0);
        while i < n && j < m {
            if x[i] == y[j] {
                result.push((head + i, head + j));
                i += 1;
                j += 1;
            } else if best[(i + 1) * width + j] >= best[i * width + j + 1] {
                i += 1;
            } else {
                j += 1;
            }
        }
    }
    result.extend((0..tail).map(|i| (a.len() - tail + i, b.len() - tail + i)));
    result
}

pub fn lines(before: &str, after: &str) -> Vec<DiffLine> {
    let (a, b) = (split_lines(before), split_lines(after));
    let mut result = Vec::new();
    let mut add = |side: Side, lines: &[&str]| {
        result.extend(lines.iter().map(|l| DiffLine { side, text: l.trim_end_matches(is_line_break).to_owned() }));
    };
    let (mut i, mut j) = (0, 0);
    for (x, y) in matches(&a, &b) {
        add(Side::Removed, &a[i..x]);
        add(Side::Added, &b[j..y]);
        add(Side::Same, &a[x..=x]);
        (i, j) = (x + 1, y + 1);
    }
    add(Side::Removed, &a[i..]);
    add(Side::Added, &b[j..]);
    result
}

/// Merges two edits of the same lines. Returns `None` if the edits overlap.
pub fn merge<'a>(base: &[&'a str], ours: &[&'a str], theirs: &[&'a str]) -> Option<Vec<&'a str>> {
    if ours == base || ours == theirs {
        return Some(theirs.to_vec());
    }
    if theirs == base {
        return Some(ours.to_vec());
    }
    let places = |side: &[&str]| {
        let mut found = vec![None; base.len()];
        for (at, there) in matches(base, side) {
            found[at] = Some(there);
        }
        found
    };
    let (o, t) = (places(ours), places(theirs));
    let mut result = Vec::new();
    let (mut b, mut i, mut j) = (0, 0, 0);
    loop {
        // Find the next base line that both sides kept.
        let anchor = (b..base.len()).find_map(|at| Some((at, o[at]?, t[at]?)));
        let (end, o_end, t_end) = anchor.unwrap_or((base.len(), ours.len(), theirs.len()));
        let (was, mine, other) = (&base[b..end], &ours[i..o_end], &theirs[j..t_end]);
        result.extend_from_slice(if mine == was || mine == other {
            other
        } else if other == was {
            mine
        } else {
            return None;
        });
        if anchor.is_none() {
            return Some(result);
        }
        result.push(base[end]);
        (b, i, j) = (end + 1, o_end + 1, t_end + 1);
    }
}
