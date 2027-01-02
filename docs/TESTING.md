# How we test

Tests exist to find real problems. If a test never catches anything, delete it.

| Module | Kind of test | Limit |
|---|---|---|
| `rust/orgzly` | Property tests, and a comparison with Emacs | 40 tests, 10 seconds |
| `rust/rules` | Property tests, and examples for alarms, sync, calendars, time zones, email and tabs | 76 tests, 20 seconds |
| `rust/client` | Real tasks with a real Git server, a stand-in for a WebDAV server, and examples for addresses. `:app` has more of these tests. | 10 tests, 10 seconds |
| `rust/server` | Real tasks with real Git repositories, a real IMAP server, a stand-in for the Thunderbird add-on and a made-up model | 16 tests, 10 seconds |
| NixOS machine | The service, its secrets, and Git over SSH. Also the real Thunderbird and Proton Mail Bridge without a screen, and the way to their sign-in. | 2 tests, 5 minutes each |
| `:app` outer layer | Unit tests with real WebDAV, Git and Syncthing servers, and pictures from a camera | 24 tests, 40 seconds |
| `:app` scenarios | One real task from start to end. Thoughty runs on the real server with a made-up model. | 22 tests, 95 seconds |
| Desktop package | The installed app on a virtual screen, with a real mouse and keyboard | 1 test, 1 minute |
| `:desktop` | The whole window with the real server, a made-up model, and another device that changes the same note | 3 tests, 60 seconds |
| Emulator, every push | The folder picker, a stand-in for your server, Git over SSH, the keyboard, and an update | 3 tests, 2 minutes |
| Emulator, once a week | An alarm, a restart, and another alarm | 2 tests, 8 minutes |

Every push skips Android's code check (lint) and the slow alarm tests. Run them before you change how
alarms work. To start both, open **Actions > Check** on GitHub and press **Run workflow**. To start
only the alarm tests, push a commit with `[slow tests]` in its message.

Going over a limit isn't allowed without a reason in `docs/DECISIONS.md`. First look for a
test to remove or join with another.

## Before you add a test

1. Can a wrong change make it fail? If not, don't write it.
2. Does another test already fail for the same reason? If so, extend that one.
3. Is it about a decision? Move the decision into `rust/rules` and write a property.
4. Is it about what a person does? Write a scenario, and name it after what they do.

Don't test getters, layouts, or that a library works.

## Write text patterns that Android accepts

This is about Kotlin code. Android reads a `Regex` by stricter rules than the Java that runs most tests. Write `\}`, not
a bare `}`. A pattern that Android refuses stops all the code in the same object.

## Try new random cases

    nix run .#fuzz            # 1,000 cases for each property, about 3 minutes
    nix run .#fuzz -- 10000   # more cases

The normal tests use the same random cases each time, so a push never fails by chance. This command uses new
ones each time. GitHub runs it once a week. Run it after you change how the code reads or writes text.

If it finds a fault, it prints the smallest case that shows it. Add that case to the test as an example.

## Data from older versions

`app/src/test/resources/saved` holds files that version 1.5.0 wrote, before the app used Rust. A test checks
that an update keeps every value in them. Don't change these files. If you change what the app saves, add a
new file.

## Pictures of every screen

    nix develop --command ./gradlew :app:testDebugUnitTest :desktop:test -Dscreenshots=$PWD/build/screens

## Try Thoughty with a real model

This counts how many everyday jobs a model finishes, such as "Wake me at 7 on weekdays". It runs the real
server, and sends made-up notes, never yours. Your network proxy must add the key. Run it before and after
you change Thoughty's instructions. Each round has 13 jobs.

    nix develop --command ./gradlew :app:testDebugUnitTest --tests '*LiveThoughty*' \
        -Dlive.agent=nvidia/nemotron-3.5-lightning:free -Dlive.jobs=3

To run one job, add a word from its name, such as `-Dlive.only=nag`.
