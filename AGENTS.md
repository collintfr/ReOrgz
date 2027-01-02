# Rules for working on ReOrgz

ReOrgz is an org app for Android and Linux. These rules apply to people and to AI agents.
The agent inside the app is called **Thoughty**. Use that name in all text and docs.
This file is the only place for agent rules. Don't add a `CLAUDE.md`.

## 1. Use plain language

Follow the plainlanguage.gov guidelines, which now live at
[digital.gov](https://digital.gov/guides/plain-language). The rule covers all app text,
plans, docs and pull requests.

- Speak to the user as "you". Use the active voice and the present tense.
- Use short, common words and short sentences.
- Name buttons after what they do: "Save note", not "OK".
- In each error, say what happened and what to do next.
- Explain an org term where it first appears.
- Use one word for one thing. `docs/WORDING.md` lists the words we use.
- Put all app text in `strings.xml`. `./gradlew checkWording` checks this.

## 2. Use the Nix flake for tools

The flake pins the JDK, the Android SDK, Emacs and the servers that tests use.
Run every command through it:

    nix develop --command ./gradlew check
    nix run .#build      # build the app
    nix run .#test       # run all tests and checks
    nix run .#rust       # check only the Rust code
    nix run .#fuzz       # try the Rust code on many new random cases
    nix build .#server   # build the server
    nix build .#checks.x86_64-linux.server  # test the server on a NixOS machine
    nix build .#checks.x86_64-linux.mail    # test Thunderbird and Proton Mail Bridge there
    nix run .#install    # install the app on a connected phone
    nix run .#desktop    # start the desktop app
    nix build .#checks.x86_64-linux.desktop  # test the desktop app on a virtual screen
    nix run .#desktop-libraries  # list the desktop app's libraries again, after you change one
    nix run .#setup-key  # make the signing key and give it to GitHub

Add tools to `flake.nix`, not to your machine. Add Kotlin and Android libraries to
`gradle/libs.versions.toml`, and Rust libraries to the `Cargo.toml` that needs them.
Use a well-kept library before you write your own code.
Each Kotlin library has a checksum. After you change one, write them again, as `docs/RELEASES.md` shows.

Never write connection or crypto code for the apps or the server. That covers TLS, SSH, HTTP protocols, checks of
certificates and keys, signatures and encryption. Let a well-kept library do all of it, and only give it settings.
Code in tests may do this.

## 3. Keep logic pure

- `rust/orgzly` parses and edits org text. `rust/rules` makes decisions. Both are pure Rust, and the
  app and the server share them.
- `rust/client` holds everything behind the screens: files and sync. It reads files and uses the network, and asks `rust/rules` for each decision.
  The Kotlin code for this moves here, one part at a time.
- `rust/phone` builds them into one library for Android and for the desktop. UniFFI writes the Kotlin code that calls it.
- `rust/server` runs Thoughty on the user's own server. It is a thin outer layer too. See `docs/SERVER.md`.
- `:app` is a thin outer layer in Kotlin. It reads files, calls the network and talks to Android.
- `:desktop` is the same for Linux. `shared` holds the screens and the sync code of both apps. Put code there if both need it.
- Each call from Kotlin into Rust copies its data. In a list, ask once for all rows, not once for each.
- Pure code takes the time and random values as inputs. `./gradlew checkPurity` checks this.
- A decision that needs a test belongs in `rust/rules` or `rust/orgzly`, not in `:app`, `:desktop` or `shared`.

## 4. Choose the right test

- Use property tests for pure code.
- Use unit tests for the outer layer.
- Use scenario tests to follow a real task from start to end.
- Remove a test if it adds no confidence. `docs/TESTING.md` sets a limit for each module.

## 5. Keep to standard org

Add features through tags and properties, not new syntax. Saving an unchanged file must
give the same bytes. An edit must change only the entry you edit.
See `docs/ORG_FORMAT.md`.

## 6. Write commit messages for releases

semantic-release makes a release from the messages on `main`. Start each message with
`feat:`, `fix:`, `docs:`, `test:`, `ci:`, `build:`, `refactor:` or `chore:`. Use the same form
for pull request titles. The text after `feat:` and `fix:` becomes the release notes, so
write it for the user. See `docs/RELEASES.md`.

## 7. Record decisions

Write each open choice in `docs/DECISIONS.md`: what you chose, why, what else you
considered, and how hard it is to change. Show the user every decision and get their
approval before you open a pull request into `main`.
