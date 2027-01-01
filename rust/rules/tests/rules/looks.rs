use orgzly::{Document, Entry};
use palette::Srgb;
use palette::color_difference::Wcag21RelativeContrast;
use rules::colors::*;
use rules::notebook::{COLOR, ICON};
use rules::thoughty::Action;
use rules::thoughty::prose::{Block, blocks};

use crate::make::each;
use crate::{Notebook, notebook};

#[test]
fn every_color_is_easy_to_read_on_dark_black_and_light_screens() {
    let contrast = |a: i32, b: i32| {
        let [a, b] = [a, b].map(|c| Srgb::from(c as u32).into_format::<f64>());
        a.relative_contrast(b)
    };
    let reads = |s: Shade, backs: &[Shade]| {
        for b in backs {
            assert!(contrast(s.dark, b.dark) >= 4.5, "{:06x} on {:06x}", s.dark, b.dark);
            assert!(contrast(s.light, b.light) >= 4.5, "{:06x} on {:06x}", s.light, b.light);
        }
    };
    let screens = [(0x000000, 0xFFFFFF), (0x0D120E, 0xF8FBF6), (0x212521, 0xEBF1E9), (0x141218, 0xFEF7FF), (0x2B2930, 0xF3EDF7)];
    let screens = screens.map(|(dark, light)| Shade { dark, light });
    let named = [TODO, OTHER_STATE, DONE, THOUGHTY, THOUGHTY_SPARE, FRESH];
    NOTEBOOKS.iter().map(|n| n.1).chain(named).for_each(|s| reads(s, &screens));
    [TODO, OTHER_STATE, FRESH].into_iter().for_each(|s| reads(s, &[LATE_BACK, LATE_ROW]));
    [TODO, OTHER_STATE, DONE, FRESH].into_iter().for_each(|s| reads(s, &[SELECTED]));
    assert!(contrast(DELETE, ON_DELETE) >= 4.5 && contrast(ARCHIVE, ON_ARCHIVE) >= 4.5);
    let signs = Action::signs();
    assert_eq!(signs.iter().map(|s| &s.emoji).collect::<std::collections::HashSet<_>>().len(), signs.len(), "each action has its own sign");
    // A violet phone gets a Thoughty that still stands out.
    assert_eq!([0xD0BCFF, 0x6750A4, 0x4ADE80, 0x808080].map(thoughty_beside), [THOUGHTY_SPARE, THOUGHTY_SPARE, THOUGHTY, THOUGHTY]);
}

#[test]
fn a_notebook_keeps_its_color_and_icon_in_the_file() {
    each(500, |m| {
        let head = m.of(&["", "#+TITLE: Home\n", "Hello\n", "#+TITLE: Home\n\nHello\n"]);
        let doc = Document::parse(&(head.to_owned() + &notebook(m, "a.org").doc.text()));
        let look = Notebook { name: "a.org".to_owned(), doc: doc.with_setting(COLOR, Some("blue")).with_setting(ICON, Some("home")) };
        assert_eq!((look.color().as_deref(), look.icon().as_deref(), look.doc.title()), (Some("blue"), Some("home"), doc.title()));
        assert!(look.doc.entries().iter().map(Entry::raw).eq(doc.entries().iter().map(Entry::raw)));
        let color = |value| Notebook { name: "a.org".to_owned(), doc: look.doc.with_setting(COLOR, Some(value)) }.color();
        assert_eq!((color("red").as_deref(), color("plaid")), (Some("red"), None));
        assert_eq!(look.doc.with_setting(COLOR, None).with_setting(ICON, None).text(), doc.text());
    });
}

#[test]
fn markdown_in_a_reply_becomes_parts_that_the_app_can_show() {
    let reply =
        "## Plan\nCall **Ann** about [the lease](https://a.b/c).\n\n1. First\n  - use `code`\n```\n* not a list\n```\n| a | b |\n| 1 | 2 |\nDone, 2 * 3 * 4.";
    let own = str::to_owned;
    let expected = [
        Block::Heading(own("Plan")),
        Block::Paragraph(own("Call *Ann* about [[https://a.b/c][the lease]].")),
        Block::Item { mark: own("1."), depth: 0, text: own("First") },
        Block::Item { mark: String::new(), depth: 1, text: own("use ~code~") },
        Block::Code(own("* not a list\n| a | b |\n| 1 | 2 |")),
        Block::Paragraph(own("Done, 2 * 3 * 4.")),
    ];
    assert_eq!(blocks(reply), expected);
    // A reply that is still coming in can stop anywhere, and no word gets lost.
    for end in 1..=reply.len() {
        let shown = format!("{:?}", blocks(&reply[..end]));
        let mut words = reply[..end].split(|c: char| !c.is_ascii_alphabetic()).filter(|w| w.len() > 2);
        assert!(words.all(|w| shown.contains(w)), "{}", &reply[..end]);
    }
}
