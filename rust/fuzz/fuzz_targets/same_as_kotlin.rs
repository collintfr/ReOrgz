//! Looks for bytes that make the Rust library reach new code, and checks each case against Kotlin.
//! Set KOTLIN_JAR to the file that `compare/build_kotlin.sh` makes.
#![no_main]

use std::cell::RefCell;

use compare::make::Bytes;
use compare::{Kotlin, Outcome, compare};
use libfuzzer_sys::fuzz_target;

thread_local! {
    static KOTLIN: RefCell<Kotlin> = RefCell::new(Kotlin::start(&std::env::var("KOTLIN_JAR").expect("KOTLIN_JAR names the jar")).expect("java must start"));
}

fuzz_target!(|data: &[u8]| {
    let case = Bytes(data).case();
    KOTLIN.with_borrow_mut(|kotlin| {
        if let Outcome::Different(how) = compare(kotlin, &case) {
            panic!("{case:#?}\n{how}");
        }
    });
});
