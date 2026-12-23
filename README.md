# ReOrgz

ReOrgz is an org app for Android. It keeps your notes, tasks and alarms in plain org files
that Emacs and other apps can open. Orgzly Revived is its main inspiration.

## What it does

- **Notes and tasks:** outline, quick notes, search, undo, and an editor for org text with
  suggestions.
- **Dates:** repeats in plain words, a last date for repeats, and a preview of the next dates.
- **Agenda and calendar:** month, week and day. Hold a task and drag it to another day.
- **Alarms:** add the `:alarm:` tag. Stop an alarm with a button, a QR code or barcode, an
  object, or your own item.
- **Reminders:** five styles, with rules for each tag or notebook.
- **Sync:** Syncthing, WebDAV and Git. ReOrgz merges changes note by note.
- **Widgets:** agenda, calendar and quick note.
- **Thoughty:** an agent that uses the model you choose, online or at home. It suggests
  changes, and you approve each one.
- **Voice notes:** speak, and Thoughty suggests notes.

ReOrgz needs Android 12 or later.

## Get it

Download the latest app from the [releases page](https://github.com/collintfr/ReOrgz/releases).
After that, ReOrgz checks for updates every day and offers to install them.

## Build it

You need [Nix](https://nixos.org/download/). The flake brings everything else.

    nix run .#build      # the app is in app/build/outputs/apk/
    nix run .#test
    nix run .#install    # with your phone connected

To sign the app with your own key, put `reorgz.jks` and `keystore.properties` in this folder.
Git ignores both. Back them up. Without the key, you can't update the app on your phone.

To change the key later, choose one way:

- **Start again:** uninstall the app, then install one with the new key. Your notes stay in
  their folder, but you set up the app again.
- **Keep your settings:** run `apksigner rotate` with both keys. Then sign each new version
  with the new key and `--lineage`. Android 13 and later accept this. Test it on a spare
  phone first.

## Learn more

- [How ReOrgz uses org files](docs/ORG_FORMAT.md)
- [Decisions](docs/DECISIONS.md)
- [Releases](docs/RELEASES.md)
- [Check these on your phone](docs/PHONE_CHECK.md)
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
