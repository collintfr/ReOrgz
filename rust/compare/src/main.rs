//! Compares many random cases: `compare <jar> [cases] [seed]`. The same seed gives the same cases.

use std::collections::BTreeMap;
use std::process::ExitCode;

use compare::answer::letters_case;
use compare::make::Bytes;
use compare::{Kotlin, Outcome, compare};

/// SplitMix64, a small random generator.
fn random(state: &mut u64) -> u64 {
    *state = state.wrapping_add(0x9e37_79b9_7f4a_7c15);
    let mut z = *state;
    z = (z ^ (z >> 30)).wrapping_mul(0xbf58_476d_1ce4_e5b9);
    z = (z ^ (z >> 27)).wrapping_mul(0x94d0_49bb_1331_11eb);
    z ^ (z >> 31)
}

fn differs(kotlin: &mut Kotlin, bytes: &[u8]) -> Option<String> {
    match compare(kotlin, &Bytes(bytes).case()) {
        Outcome::Different(how) => Some(how),
        _ => None,
    }
}

/// Finds fewer bytes that still give different answers.
fn shrink(kotlin: &mut Kotlin, mut bytes: Vec<u8>) -> Vec<u8> {
    let mut size = bytes.len() / 2;
    while size > 0 {
        let mut at = 0;
        while at < bytes.len() {
            let end = (at + size).min(bytes.len());
            let shorter = [&bytes[..at], &bytes[end..]].concat();
            if differs(kotlin, &shorter).is_some() { bytes = shorter } else { at += size }
        }
        size /= 2;
    }
    bytes
}

fn main() -> ExitCode {
    let args: Vec<String> = std::env::args().collect();
    let number = |i: usize, default: u64| args.get(i).map_or(default, |a| a.parse().expect("cases and seed are numbers"));
    let (cases, seed) = (number(2, 100_000), number(3, 1));
    let threads = std::thread::available_parallelism().map_or(1, |n| n.get()) as u64;
    std::panic::set_hook(Box::new(|_| {}));
    let mut letters = 0;
    let mut kotlin = Kotlin::start(&args[1]).expect("java must start");
    for from in (0..=0x10_ffff).step_by(64) {
        if let Outcome::Different(how) = compare(&mut kotlin, &letters_case(from)) {
            letters += 1;
            println!("DIFFERENT letters\n{how}\n");
        }
    }
    drop(kotlin);
    let results: Vec<_> = std::thread::scope(|scope| {
        let work: Vec<_> = (0..threads)
            .map(|thread| {
                let args = &args;
                scope.spawn(move || {
                    let mut kotlin = Kotlin::start(&args[1]).expect("java must start");
                    let mut kinds: BTreeMap<String, (u64, u64)> = BTreeMap::new();
                    let mut found = Vec::new();
                    for i in (thread..cases).step_by(threads as usize) {
                        let mut state = seed.wrapping_mul(0x0100_0000_01b3).wrapping_add(i);
                        let bytes: Vec<u8> = (0..150).flat_map(|_| random(&mut state).to_le_bytes()).collect();
                        let case = Bytes(&bytes).case();
                        let count = kinds.entry(case[0].clone()).or_default();
                        count.0 += 1;
                        match compare(&mut kotlin, &case) {
                            Outcome::Same => {}
                            Outcome::PastLastYear => count.1 += 1,
                            Outcome::Different(_) if found.len() >= 3 => break,
                            Outcome::Different(_) => {
                                let small = shrink(&mut kotlin, bytes);
                                found.push(format!("{:#?}\n{}", Bytes(&small).case(), differs(&mut kotlin, &small).unwrap_or_default()));
                            }
                        }
                    }
                    (kinds, found)
                })
            })
            .collect();
        work.into_iter().map(|w| w.join().expect("a comparison thread must not stop")).collect()
    });
    let mut total: BTreeMap<String, (u64, u64)> = BTreeMap::new();
    let mut different = letters;
    for (kinds, found) in results {
        for (kind, (all, past)) in kinds {
            let t = total.entry(kind).or_default();
            *t = (t.0 + all, t.1 + past);
        }
        for text in found {
            different += 1;
            println!("DIFFERENT\n{text}\n");
        }
    }
    for (kind, (all, past)) in &total {
        println!("{kind:>10}: {all} cases, {past} past the last year");
    }
    println!("{different} differences. Seed {seed}.");
    if different == 0 { ExitCode::SUCCESS } else { ExitCode::FAILURE }
}
