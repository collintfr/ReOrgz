# ReOrgz on your computer

The desktop app shows the same notes, agenda and chats as your phone. It runs on Linux on an ordinary PC (x86-64).
You need [Nix](https://nixos.org/download/).

## Try it

    nix run github:collintfr/ReOrgz#desktop

## Install it on NixOS

If your system already has the `reorgz` input from [the server's setup](SERVER.md), use that one.

    # flake.nix
    inputs.reorgz.url = "github:collintfr/ReOrgz";

    # in the modules of your system. This needs "@ inputs" in the line that starts with "outputs".
    { environment.systemPackages = [ inputs.reorgz.packages.x86_64-linux.desktop ]; }

Rebuild your system. ReOrgz is then in your app menu.

To update it, run `nix flake update reorgz` in the folder with your `flake.nix`, and rebuild. The app has no update button.

On another Linux, install it with `nix profile add github:collintfr/ReOrgz#desktop`. If its window stays empty or is slow
there, start it through [nixGL](https://github.com/nix-community/nixGL), which finds your graphics driver.

## Set it up

1. Choose the folder for your notes. It can be new, or one that you already use, such as your Emacs folder.
2. On your server, run `sudo reorgz pair`. Paste the line that starts with `reorgz:` into the app. Treat this line like a
   password.

This connects Thoughty. If your server keeps your notes, it also turns on Git sync. If another Git server keeps
them, the app shows you the key to add there.

**If Syncthing already syncs this folder, leave Git off in the desktop app.** Otherwise two programs sync the same files.

## Use it

| You want to | Do this |
|---|---|
| Open something in a new tab | `Ctrl`+click, or click with the middle button |
| See two pages side by side | Drag a tab to the right half of the window, or right-click it |
| Find a note, page or chat | `Ctrl+K` |
| Write a new note, and save it | `Ctrl+N`, `Ctrl+Enter` |
| Close a tab, or go to the next one | `Ctrl+W`, `Ctrl+Tab` |
| Hide the left bar or Thoughty | `Ctrl+B`, `Ctrl+J` |
| Approve or reject a card | `A` or `R`, while you aren't typing |
| Move a note | Drag it onto a notebook or heading in the left bar |
| Change its date | Drag it onto a day in the calendar |
| Ask about a note | Drag it onto Thoughty |
| See everything you can do with a note | Right-click it |
| Stop a drag | `Esc` |

## Good to know

- **Alarms ring only on your phone.** You can see and change them here. A change reaches your phone when both have synced,
  so use the phone for an alarm that rings soon.
- **The app works while its window is open.** When you close it, it saves everything and syncs for up to ten seconds.
  What hasn't synced by then goes out the next time.
- **Notifications** come while the window is open and you look at something else. You can turn them off in the settings.
- **Your keys** are in `~/.local/share/reorgz/secrets.json`. Only your user account can read this file.
- The camera, voice typing, widgets and your phone's contacts are only on the phone.
