# Releases

GitHub makes each release. You don't choose a version or build an app by hand.

1. You merge a change into `main`.
2. GitHub runs every check, including the phone test.
3. semantic-release reads the commit messages since the last release and picks the version.
4. It builds the app, signs it, and publishes it with notes on the
   [releases page](https://github.com/collintfr/ReOrgz/releases).
5. Within a day, the app on your phone tells you about it.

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

GitHub needs the key from decision 38. In the folder with `reorgz.jks` and
`keystore.properties`, run:

    base64 < reorgz.jks | tr -d '\n' | gh secret set SIGNING_KEY --repo collintfr/ReOrgz
    gh secret set SIGNING_SETTINGS --repo collintfr/ReOrgz < keystore.properties

GitHub encrypts both and never shows them again. Pull requests from other people can't use
them. Until you add them, the release job stops with a message and publishes nothing.

The release also stops if the app has a different key, because phones would refuse the
update. If you change the key, update it in `scripts/release.mjs` too.
