//! Shows the case inside a file that the fuzzer saved: `cargo run --release -p compare --example show -- <file>`.

fn main() {
    let bytes = std::fs::read(std::env::args().nth(1).unwrap()).unwrap();
    let case = compare::make::Bytes(&bytes).case();
    println!("{case:#?}");
    let start = std::time::Instant::now();
    let lines = compare::answer::answer(&case);
    println!("Rust: {} lines, {} letters, {:?}", lines.len(), lines.iter().map(String::len).sum::<usize>(), start.elapsed());
}
