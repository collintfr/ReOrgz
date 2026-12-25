//! Splits a reply into parts. Models write Markdown, and the app shows each part in its own way.

use std::sync::LazyLock;

use fancy_regex::Regex as Fancy;
use orgzly::text::{compile, is_blank, lines, trim, trim_start};
use regex::{Captures, Regex};

#[derive(Clone, Debug, PartialEq, Eq)]
#[cfg_attr(feature = "phone", derive(uniffi::Enum))]
pub enum Block {
    Heading(String),
    Paragraph(String),
    /// `mark` is a number such as "2." or empty for a bullet.
    Item {
        mark: String,
        depth: usize,
        text: String,
    },
    Code(String),
}

pub fn blocks(text: &str) -> Vec<Block> {
    static ITEM: LazyLock<Regex> = LazyLock::new(|| compile(r"\A({S}*)(?:[-*+•]|([0-9]+[.)])){S}+({DOT}*){END}"));
    static HEADING: LazyLock<Regex> = LazyLock::new(|| compile(r"\A#{1,6}{S}+({DOT}*){END}"));
    let mut result: Vec<Block> = Vec::new();
    let mut plain: Vec<String> = Vec::new();
    let mut code: Option<Vec<&str>> = None;
    let flush = |result: &mut Vec<Block>, plain: &mut Vec<String>| {
        if !plain.is_empty() {
            result.push(Block::Paragraph(plain.join("\n")));
            plain.clear();
        }
    };
    for line in lines(trim(text)) {
        if trim_start(line).starts_with("```") {
            match code.take() {
                Some(open) => result.push(Block::Code(open.join("\n"))),
                None => {
                    flush(&mut result, &mut plain);
                    code = Some(Vec::new());
                }
            }
        } else if let Some(open) = &mut code {
            open.push(line);
        } else if is_blank(line) {
            flush(&mut result, &mut plain);
        } else if let Some(heading) = HEADING.captures(line) {
            flush(&mut result, &mut plain);
            result.push(Block::Heading(inline(&heading[1])));
        } else if let Some(item) = ITEM.captures(line) {
            flush(&mut result, &mut plain);
            let mark = item.get(2).map_or("", |m| m.as_str()).to_owned();
            result.push(Block::Item { mark, depth: item[1].len() / 2, text: inline(&item[3]) });
        } else if trim_start(line).starts_with('|') {
            // A table needs letters of one width to line up.
            flush(&mut result, &mut plain);
            match result.last_mut() {
                Some(Block::Code(table)) => *table += &format!("\n{line}"),
                _ => result.push(Block::Code(line.to_owned())),
            }
        } else {
            plain.push(inline(line));
        }
    }
    flush(&mut result, &mut plain);
    result.extend(code.map(|open| Block::Code(open.join("\n"))));
    result
}

/// Changes Markdown's marks to org's, because the app already shows those.
fn inline(text: &str) -> String {
    static BOLD: LazyLock<Regex> = LazyLock::new(|| compile(r"\*\*({DOT}+?)\*\*|__({DOT}+?)__"));
    static CODE: LazyLock<Regex> = LazyLock::new(|| compile(r"`([^`\n]+)`"));
    static LINK: LazyLock<Fancy> = LazyLock::new(|| Fancy::new(r"(?<!\[)\[([^\]\[\n]+)\]\(([^) \t\n\x0B\f\r]+)\)").expect("the pattern is fixed and valid"));
    let bold = BOLD.replace_all(text, |c: &Captures| format!("*{}*", c.get(1).or(c.get(2)).map_or("", |m| m.as_str())));
    let code = CODE.replace_all(&bold, "~$1~");
    LINK.replace_all(&code, "[[$2][$1]]").into_owned()
}
