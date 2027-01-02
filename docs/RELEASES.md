# Releases

GitHub makes each release. You don't choose a version or build an app by hand.

1. You merge a change into `main`.
2. GitHub runs the quick checks, including the phone test for models and updates. If the same files already passed on the
   branch, it skips this step.
3. semantic-release reads the commit messages since the last release and picks the version.
4. One job builds the app from the work that the branch already compiled. Another job signs it, and publishes it with notes on the
   [releases page](https://github.com/collintfr/ReOrgz/releases).
5. Within a day, the app on your phone tells you about it.

The desktop app has no download. Nix builds it from `main`, so an update is there as soon as you merge. The release notes
cover both apps.

## How commit messages choose the version

| Message starts with | What it means | Version |
|---|---|---|
| `fix:` or `perf:` | A repair, or the same thing faster | 1.2.3 to 1.2.4 |
| `feat:` | Something new | 1.2.3 to 1.3.0 |
| Any type, with `BREAKING CHANGE:` in the last paragraph | You must do something after the update | 1.2.3 to 2.0.0 |
| `docs:`, `test:`, `ci:`, `build:`, `refactor:` or `chore:` | No change in the app | No release |

The part after the colon goes into the release notes, so write it for the person who uses
the app: `fix: ring alarms after a time zone change`.

A message without one of these words makes no release. If you squash a pull request, its
title becomes the message, so the title must follow the same rule.

The first release is 1.0.0.

## Set up the signing key once

Run this in your copy of the repository:

    nix run .#setup-key

It makes a key, or uses the one already in the folder, and stores it as two encrypted GitHub
secrets. Pull requests from other people can't use them. Until you do this, the release job
stops with a message and publishes nothing.

**Back up `reorgz.jks` and `keystore.properties`.** Git ignores them, and GitHub never shows
them again.

Only the last job gets the key. It runs none of the code that the app is built from.

## Change a library or a tool

Every library has a checksum, and a build stops if one differs. After you change a version in `gradle/libs.versions.toml`, write the
checksums again, and look at what changed:

    nix develop --command env GRADLE_USER_HOME=$(mktemp -d) ./gradlew --write-verification-metadata sha256 --rerun-tasks \
      help assembleDebug assembleDebugAndroidTest assembleRelease :app:lintDebug :desktop:compileTestKotlin

This loads every library again into an empty folder. With the usual folder, Gradle leaves out files that it already has, and GitHub then
refuses them.

- **Gradle:** change `distributionUrl` and `distributionSha256Sum` together. Gradle lists the checksums on
  [its releases page](https://gradle.org/release-checksums/).
- **A GitHub action:** use the full commit in `.github/workflows/check.yml`, with the version after it as a comment.

## Change the key

Each release compares its key with the last release. It stops if they differ, because phones
would refuse the update. To change the key on purpose:

1. Run `nix run .#setup-key -- --replace` in a copy of the repository without the old key.
2. Allow it once: `gh variable set ALLOW_NEW_KEY --body true --repo collintfr/ReOrgz`
3. After the release, remove that: `gh variable delete ALLOW_NEW_KEY --repo collintfr/ReOrgz`
4. Uninstall the app and install the new version. Your notes stay in their folder.
