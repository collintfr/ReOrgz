# ReOrgz

ReOrgz is an org app for Android and Linux. It keeps your notes, tasks and alarms in plain org files
that Emacs and other apps can open. Orgzly Revived is its main inspiration.

## What it does

- **Notes and tasks:** outline, quick notes, search, undo, and an editor for org text with
  suggestions.
- **Dates:** repeats in plain words, a last date for repeats, and a preview of the next dates.
- **Agenda and calendar:** month, week and day. Hold a task and drag it to another day.
- **Calendar links:** add an `.ics` link from Outlook or Google, and its events show up as notes.
- **Alarms in one place:** a list of the alarms in every notebook, with a switch for each.
- **Scheduled tasks:** Thoughty runs a request at the times you choose, such as a plan each morning.
- **Alarms:** add the `:alarm:` tag. Stop an alarm with a button, a QR code or barcode, an
  object, or your own item.
- **Reminders:** five styles, with rules for each tag or notebook.
- **Sync:** Syncthing, WebDAV and Git. ReOrgz merges changes note by note.
- **Widgets:** agenda, calendar and quick note.
- **Email:** your server reads new email from Thunderbird or Proton Mail as it comes in. Each one becomes a card with a folder, a reply and tasks. You approve it first, and only you can send an email.
- **Contacts:** see the people you write to, their recent emails and your note about them.
- **Thoughty:** an agent that runs on [your own server](docs/SERVER.md), with the model you choose.
  It suggests changes, and you approve each one.
- **Voice notes:** speak with your phone's voice typing, and Thoughty suggests notes.

- **Desktop app:** tabs, two pages side by side, and Thoughty next to your notes.

The phone app needs Android 12 or later. The desktop app needs Linux on an ordinary PC (x86-64).

## Get it

Download the latest app from the [releases page](https://github.com/collintfr/ReOrgz/releases).
After that, ReOrgz checks for updates every day and offers to install them.

On Linux, start the desktop app with [Nix](https://nixos.org/download/). See [Desktop app](docs/DESKTOP.md) to keep it in your app menu.

    nix run github:collintfr/ReOrgz#desktop

## Build it

You need [Nix](https://nixos.org/download/). The flake brings everything else.

    nix run .#build      # the app is in app/build/outputs/apk/
    nix run .#test
    nix run .#install    # with your phone connected

To make the key that signs releases, run `nix run .#setup-key`. See
[Releases](docs/RELEASES.md) for how to back it up or change it.

## Learn more

- [How ReOrgz uses org files](docs/ORG_FORMAT.md)
- [Run Thoughty on your server](docs/SERVER.md)
- [Use ReOrgz on your computer](docs/DESKTOP.md)
- [Decisions](docs/DECISIONS.md)
- [Releases](docs/RELEASES.md)
- [Check these on your phone](docs/PHONE_CHECK.md) and [on your computer](docs/DESKTOP_CHECK.md)
- [How we test](docs/TESTING.md)
- [Words we use](docs/WORDING.md)
- [Rules for working on ReOrgz](AGENTS.md)

## License and credits

ReOrgz is free software under the [GPLv3](LICENSE).

- [QRAlarm](https://github.com/sweakpl/qralarm-android) (GPLv3): the code that confirms
  objects, reads labels and checks written reasons, and the alarm sounds.
- [Orgzly Revived](https://github.com/orgzly-revived/orgzly-android-revived) (GPLv3): the
  search language and many ideas.
- EfficientDet-Lite0 from Google (Apache 2.0): the model that recognizes objects.
