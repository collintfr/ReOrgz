# How we test

Tests exist to find real problems. If a test never catches anything, delete it.

| Module | Kind of test | Limit |
|---|---|---|
| `:liborgzly` | Property tests, and a comparison with Emacs | 45 tests, 30 seconds |
| `rust` | Property tests, and a comparison with `:liborgzly` and `:core` | 15 tests, 5 seconds, and 300,000 compared cases |
| `:core` | Property tests, and examples for alarms and sync | 70 tests, 30 seconds |
| `:app` outer layer | Unit tests with real WebDAV, Git and Syncthing servers | 20 tests, 30 seconds |
| `:app` scenarios | One real task from start to end | 21 tests, 90 seconds |
| Emulator, every push | The folder picker, a model at home, the keyboard, and an update | 3 tests, 2 minutes |
| Emulator, once a week | An alarm, a restart, and another alarm | 2 tests, 8 minutes |

Every push skips Android's code check (lint) and the slow alarm tests. Run them before you change how
alarms work. To start both, open **Actions > Check** on GitHub and press **Run workflow**. To start
only the alarm tests, push a commit with `[slow tests]` in its message.

Going over a limit isn't allowed without a reason in `docs/DECISIONS.md`. First look for a
test to remove or join with another.

## Before you add a test

1. Can a wrong change make it fail? If not, don't write it.
2. Does another test already fail for the same reason? If so, extend that one.
3. Is it about a decision? Move the decision into `:core` and write a property.
4. Is it about what a person does? Write a scenario, and name it after what they do.

Don't test getters, layouts, or that a library works.

## Write text patterns that Android accepts

Android reads a `Regex` by stricter rules than the Java that runs most tests. Write `\}`, not
a bare `}`. A pattern that Android refuses stops all the code in the same object.

## Find tests that catch nothing

    nix run .#mutate
    nix develop --command ./gradlew :core:mutationTest -Pmutate=Alarms

This plants small bugs in the code and runs the tests. Look at
`build/reports/mutation/index.html` in each module. Two lists matter:

- **Bugs that survive** show code that no test checks.
- **Tests that catch no bug** are the ones to delete.

## Compare the Rust and Kotlin code

    nix run .#compare                # 100,000 random cases
    nix run .#compare -- 1000000 7   # a million cases, from seed 7
    nix run .#fuzz                   # runs until you stop it

Both give the same files, edits, merges, searches, settings, alarms and chats to the two copies, and
compare every result. The first also checks every Unicode letter. It prints the smallest case that differs. The
same seed gives the same cases.

The second is a fuzzer. It changes cases that reach new code, so it finds rarer problems. Run it for
some minutes after you change how either copy reads or writes text.

A case that differs goes into `rust/fuzz/artifacts` as `crash-…`. One that takes over 20 seconds goes
there as `timeout-…`, and often means that the code never ends. To see what is in it, run this in `rust`:

    cargo run --release -p compare --example show -- <file>

To add a new kind of case, change `make.rs` in `rust/compare` and one of these pairs. Then plant a bug in the
Rust code, and check that the comparison finds it.

| Rust | Kotlin | What it covers |
|---|---|---|
| `answer.rs` | `Answer.kt` | Org text |
| `rules.rs` | `Rules.kt` | The agenda, alarm times and links |
| `parts.rs` | `Parts.kt` | Ringing, sync, updates, colors and the camera's results |
| `chat.rs` | `Chat.kt` | Thoughty |

Two differences are on purpose, so the comparison leaves them out: JSON that breaks the rules, and dates past
the year 262,142. Decision 99 lists the rest.

## Pictures of every screen

    nix develop --command ./gradlew :app:testDebugUnitTest -Dscreenshots=$PWD/build/screens

## Try Thoughty with a real model

This sends made-up notes, never yours. Set the key in your network proxy or in the test.

    nix develop --command ./gradlew :app:testDebugUnitTest --tests '*LiveThoughty*' \
        -Dlive.agent=nvidia/nemotron-3.5-lightning:free

To count how many everyday jobs a model finishes, add the number of rounds. Each round has 13 jobs,
such as "Wake me at 7 on weekdays". Run it before and after you change Thoughty's instructions.

    nix develop --command ./gradlew :app:testDebugUnitTest --tests '*LiveThoughty*jobs*' \
        -Dlive.agent=nvidia/nemotron-3-nano-omni-30b-a3b-reasoning:free -Dlive.jobs=3

To run one job, add a word from its name, such as `-Dlive.only=nag`.
