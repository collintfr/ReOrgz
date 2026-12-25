//! Gives the same cases to the Rust library and to the Kotlin library, and compares the answers.

pub mod answer;
mod chat;
pub mod make;
mod parts;
mod rules;

use std::io::{BufReader, BufWriter, Read, Write};
use std::panic::{AssertUnwindSafe, catch_unwind};
use std::process::{Child, ChildStdin, ChildStdout, Command, Stdio};
use std::sync::LazyLock;

use regex::Regex;

/// The Kotlin library, running in its own process.
pub struct Kotlin {
    child: Child,
    input: BufWriter<ChildStdin>,
    output: BufReader<ChildStdout>,
}

impl Kotlin {
    /// `jars` is a class path, such as "target/kotlin/*". It holds the Kotlin code and `kotlin/Answer.kt`.
    pub fn start(jars: &str) -> std::io::Result<Kotlin> {
        let mut child =
            Command::new("java").args(["-Xss16m", "-XX:+UseSerialGC", "-cp", jars, "AnswerKt"]).stdin(Stdio::piped()).stdout(Stdio::piped()).spawn()?;
        let input = BufWriter::new(child.stdin.take().expect("the input is a pipe"));
        let output = BufReader::new(child.stdout.take().expect("the output is a pipe"));
        Ok(Kotlin { child, input, output })
    }

    fn number(&mut self) -> std::io::Result<usize> {
        let mut bytes = [0; 4];
        self.output.read_exact(&mut bytes)?;
        Ok(u32::from_be_bytes(bytes) as usize)
    }

    pub fn answer(&mut self, case: &[String]) -> std::io::Result<Vec<String>> {
        self.input.write_all(&(case.len() as u32).to_be_bytes())?;
        for part in case {
            self.input.write_all(&(part.len() as u32).to_be_bytes())?;
            self.input.write_all(part.as_bytes())?;
        }
        self.input.flush()?;
        (0..self.number()?)
            .map(|_| {
                let mut line = vec![0; self.number()?];
                self.output.read_exact(&mut line)?;
                Ok(String::from_utf8_lossy(&line).into_owned())
            })
            .collect()
    }
}

impl Drop for Kotlin {
    fn drop(&mut self) {
        let _ = self.child.kill();
        let _ = self.child.wait();
    }
}

/// A year that only Kotlin can reach, or a step that leads there.
static FAR: LazyLock<Regex> =
    LazyLock::new(|| Regex::new(r"[+-](?:[0-9]{6,}-[0-9]{2}-[0-9]{2}|[0-9]{8,}[dw]|[0-9]{7,}m|[0-9]{6,}y)").expect("the pattern is fixed and valid"));

#[derive(Debug, PartialEq, Eq)]
pub enum Outcome {
    Same,
    /// The case goes past the last year: 262,142 in Rust and 999,999,999 in Kotlin, which then
    /// throws an error. Rust keeps the old date instead.
    PastLastYear,
    Different(String),
}

pub fn compare(kotlin: &mut Kotlin, case: &[String]) -> Outcome {
    // Kotlin gives an empty line for a letter that is too new for Java.
    let unknown = |t: Option<&String>| t.is_some_and(String::is_empty);
    let theirs = kotlin.answer(case).expect("the Kotlin process must stay up");
    let mine = catch_unwind(AssertUnwindSafe(|| answer::answer(case))).unwrap_or_else(|_| vec!["Rust panicked".to_owned()]);
    if case[0] != "letters" && unknown(theirs.first()) {
        return Outcome::Same;
    }
    let mut outcome = Outcome::Same;
    for i in 0..mine.len().max(theirs.len()) {
        let (m, t) = (mine.get(i), theirs.get(i));
        if m == t || unknown(t) {
            continue;
        }
        // Everything after a year that Rust can't reach can differ.
        if t.into_iter().chain(case).any(|t| FAR.is_match(t)) && mine[0] != "Rust panicked" {
            return Outcome::PastLastYear;
        }
        let past = |t: &&String| t.starts_with("!DateTimeException") || t.starts_with("!!DateTimeException");
        if let (Some(_), Some(t)) = (m, t.filter(past))
            && mine[0] != "Rust panicked"
        {
            outcome = Outcome::PastLastYear;
            // The rest of a case with two marks depends on this step.
            if t.starts_with("!!") {
                return outcome;
            }
            continue;
        }
        return Outcome::Different(format!("Line {i}\n  Kotlin {t:?}\n  Rust   {m:?}"));
    }
    outcome
}
