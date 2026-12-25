//! Gives the same cases to the Rust library and to the Kotlin library, and compares the answers.

pub mod answer;
pub mod make;
mod rules;

use std::io::{BufReader, BufWriter, Read, Write};
use std::panic::{AssertUnwindSafe, catch_unwind};
use std::process::{Child, ChildStdin, ChildStdout, Command, Stdio};

/// The Kotlin library, running in its own process.
pub struct Kotlin {
    child: Child,
    input: BufWriter<ChildStdin>,
    output: BufReader<ChildStdout>,
}

impl Kotlin {
    /// `jar` holds the Kotlin library and `kotlin/Answer.kt`.
    pub fn start(jar: &str) -> std::io::Result<Kotlin> {
        let mut child =
            Command::new("java").args(["-Xss16m", "-XX:+UseSerialGC", "-cp", jar, "AnswerKt"]).stdin(Stdio::piped()).stdout(Stdio::piped()).spawn()?;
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

#[derive(Debug, PartialEq, Eq)]
pub enum Outcome {
    Same,
    /// Kotlin threw an error for a date past the last year. Rust keeps the old date instead.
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
