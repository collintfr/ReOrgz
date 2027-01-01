use rules::desktop::*;

use crate::make::each;
use crate::own;

#[test]
fn tabs_open_split_move_and_close_without_losing_one() {
    each(500, |m| {
        let mut t = Tabs::default();
        for _ in 0..m.below(20) {
            let tab = t.all[m.below(t.all.len())];
            let act = match m.below(7) {
                0 | 1 => TabAct::Open,
                2 => TabAct::Show { tab },
                3 => TabAct::Close { tab },
                4 => TabAct::Split { tab },
                5 => TabAct::Move { tab, to: m.below(8) as u32 },
                _ => TabAct::Next { back: m.chance(50) },
            };
            let old = std::mem::take(&mut t);
            t = old.after(act);
            assert!(
                t.all.contains(&t.left) && t.right.is_none_or(|r| r != t.left && t.all.contains(&r)) && (t.right.is_some() || !t.is_right),
                "{old:?} {act:?} {t:?}"
            );
            let kept = |gone| old.all.iter().all(|x| gone == Some(*x) || t.all.contains(x));
            match act {
                TabAct::Open => assert!(!old.all.contains(&t.current()) && kept(None)),
                TabAct::Show { tab } | TabAct::Split { tab } => assert!(t.current() == tab && kept(None)),
                TabAct::Close { tab } => assert!(!t.all.contains(&tab) && kept(Some(tab))),
                TabAct::Move { tab, to } => assert_eq!(t.all.iter().position(|x| *x == tab), Some((to as usize).min(t.all.len() - 1))),
                // The other way takes you back.
                TabAct::Next { back } => assert_eq!(t.after(TabAct::Next { back: !back }).current(), old.current()),
                TabAct::Join => {}
            }
            assert_eq!(t.after(TabAct::Join), Tabs { all: t.all.clone(), left: t.current(), right: None, is_right: false });
        }
    });
    // Another program changed the file.
    assert_eq!(
        Tabs { all: vec![3, 3], left: 9, right: Some(3), is_right: true }.after(TabAct::Join),
        Tabs { all: vec![3], left: 3, right: None, is_right: false }
    );
    let names = own(&["Repay Sam", "Car payment", "Pay rent", "Pay", "Plan"]);
    assert_eq!(find_names(" pay", &names), [3, 2, 1, 0], "the closest name comes first");
    assert_eq!(find_names("rent PAY", &names), [2]);
}
