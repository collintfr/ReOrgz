# Run Thoughty on your server

The server runs Thoughty next to your model. It keeps its own copy of your notes and syncs it through the
same Git repository as the app. Thoughty suggests changes, and nothing changes until you approve. Then the
server commits and pushes at once.

You need:

- a Git repository for your notes. The NixOS service can keep one on the same machine.
- a model with an OpenAI-compatible address, such as Ollama or llama.cpp
- **Git** turned on in the app, under Sync, with that same repository. If the NixOS service makes it, pairing does this.
- a private network between your devices and the server, such as Tailscale

**Keep the server off the open internet.** It doesn't encrypt its traffic, because your private network does.

## Set it up on NixOS

1. Add this flake and the service to your system:

       # flake.nix
       inputs = {
         reorgz.url = "github:collintfr/ReOrgz";
         # ... your other inputs
       };

       # in the modules of your system. This needs "@ inputs" in the line that starts with "outputs".
       inputs.reorgz.nixosModules.default

       # configuration.nix
       services.reorgz = {
         enable = true;
         listen = "0.0.0.0:8630";   # every network, but step 2 lets in only your private one
         git.url = "git@example.com:me/notes.git";
         thoughty = {
           url = "http://127.0.0.1:11434/v1";
           model = "qwen3:32b";
           contextTokens = 65536;
         };
       };

2. Open the port only for your private network:

       networking.firewall.interfaces.tailscale0.allowedTCPPorts = [ 8630 ];

3. Rebuild your system. Then try the settings:

       sudo reorgz check

   This first shows your server's key. Add the key to your Git server, with write access. Then run the command
   again. It tries the Git repository and the model, and says what to fix.
4. Connect the app. This shows a QR code to scan:

       sudo reorgz pair

   For the [desktop app](DESKTOP.md), paste the line that starts with `reorgz:` instead.
   If your private network isn't Tailscale, add the server's address: `--address http://my-server:8630`.

To see what the server does, run `journalctl -u reorgz`. It never writes your notes or messages there.

### Keep your notes on the same machine

If you have no Git server, let this machine be one. Use this in place of `git.url`:

    services.openssh.enable = true;
    services.reorgz.git.host = true;

The service makes the repository in `/srv/git/notes.git`, and lets the server in by itself. When you scan the code from
`sudo reorgz pair` or paste its line, the app also turns on Git sync: it makes a key, and the server lets that key in. The first sync brings
your notes to the server. If you paired your phone before, press **Set up Git** under **Settings > Thoughty settings**.

- To let in another computer, add its public key to `services.reorgz.git.phoneKeys`.
- To lock out a device, delete its line in `/var/lib/reorgz/phone-keys`. If you lost the device, first make a new token.
- Each device's key opens only Git. It gives no terminal on the machine.
- `services.openssh.enable` opens SSH on every network. If you don't want that, set
  `services.openssh.openFirewall = false` and open port 22 only for your private network, as for port 8630 above.
- If your SSH settings use `AllowUsers`, add `git` to it.
- Your notes are then on your devices and on this machine. Back up `/srv/git` if you want a third copy.

### The server's secrets

The server makes two secrets the first time it starts. It keeps them in `/var/lib/reorgz-secrets`, where only root
can read them:

- **Token:** the app shows it to the server, so nobody else can use Thoughty. The QR code holds it.
- **Git key:** the server uses it to read and change your repository.

If you install the server again without this folder, it makes new ones. Add the new key to your Git server, and scan
the new code. To replace one on purpose, delete its file and run `sudo systemctl restart reorgz-secrets reorgz`.

You can also manage them yourself, for example with sops-nix. Name a file, and the server doesn't make that secret:

    services.reorgz.tokenFile = config.sops.secrets.reorgz-token.path;
    services.reorgz.git.sshKeyFile = config.sops.secrets.reorgz-ssh.path;

If your model's service needs a key, put it in a file and set `modelKeyFile`. For a repository whose address starts with
`https`, set `git.user` and `git.passwordFile`. Keep these files outside the Nix store, which everyone on the machine
can read.

## Set it up on another Linux

Build it with `nix build .#server`, or with `cargo build --release -p server` in `rust`. It needs `git` and
OpenSSH. Then run these as the user that will run the server:

    reorgz-server setup   # asks for each setting, tries it and saves it
    reorgz-server check   # tries the settings again, and says what to fix
    reorgz-server pair    # shows a QR code for the phone app, and a line to paste in the desktop app

`setup` makes the token and the SSH key for you. It can also make a systemd service. It writes this file, which
you can edit later, to `~/.config/reorgz/settings.toml`:

    listen = "100.64.0.1:8630"
    data = "/var/lib/reorgz"
    tokenFile = "/etc/reorgz/token"
    # modelKeyFile = "/etc/reorgz/model-key"

    [git]
    url = "git@example.com:me/notes.git"
    branch = "main"
    sshKeyFile = "/etc/reorgz/ssh-key"
    # For an address that starts with https:
    # user = "me"
    # passwordFile = "/etc/reorgz/git-password"

    [thoughty]
    url = "http://127.0.0.1:11434/v1"
    model = "qwen3:32b"

To start it without systemd, run `reorgz-server run`. Each command also takes the path of another settings file.

## Let Thoughty read your email

This is optional. The server reads new email as it comes in, and waits for two quiet minutes. Then Thoughty picks a
folder for each email, and suggests what to do with it. You get one card for each email, in one chat for all accounts.
Each card can hold a folder, **Mark as read**, a reply, a task and a follow-up. You can change each part or leave it out.

Nothing in your mailbox or your notes changes until you approve the card. A reply goes to the drafts folder of the
account that got the email, and you send it yourself. Thoughty can suggest to move an email to the trash. ReOrgz never
empties the trash, and has no code that sends email.

While Thoughty sorts email, it can look things up in your notes, your agenda and your other email. It sends each email
to your model at least twice. In a chat, you can also ask Thoughty to find, read or move email, or to write a draft.

The server also reads who you wrote to in the last year, and keeps these people as your contacts. They are in
`contacts.db` in the data folder, with the contacts from your phone if you turn that on. This file isn't in Git, so
include the data folder in your backups.

Update the app and the server together. On another Linux, also install the new add-on for Thunderbird.

### An account in Thunderbird

Use this for an account that only Thunderbird can open, such as a school account.

Thoughty reads it through a small add-on that is part of this project. The add-on can also mark and move email, which
happens only when you approve it. Thunderbird itself stops the add-on from sending email or deleting it for good. Nothing opens a
network port.

On NixOS, the module installs Thunderbird and the add-on, and runs them on a hidden screen. Turn it on as shown in
"Add the accounts" below, and rebuild. Then sign in once from the app, as shown in "Sign in from the app".

On another Linux, use your own Thunderbird. It needs a screen and must keep running, as the same user as the server:

1. Make the add-on with `nix build .#thunderbird-addon -o reorgz.xpi`, or zip the two files in
   `rust/server/addon` into `reorgz.xpi`.
2. In Thunderbird, open **Add-ons and Themes**. Choose **Install Add-on From File** from its menu, and pick the file.
3. Run `reorgz-server setup` and choose Thunderbird. It tells Thunderbird which program the add-on may start.
4. In **Settings**, open the **Config Editor** and set `mail.server.default.check_all_folders_for_new` to `true`. Then
   Thoughty also finds email in your other folders.
5. Restart Thunderbird.

This doesn't work with Thunderbird from Flatpak or Snap, which can't start other programs.

### Proton Mail

Use this with a paid Proton plan, which includes Proton Mail Bridge.

On NixOS, the module runs Bridge without a screen. Turn it on as shown in "Add the accounts" below, and rebuild.
Then sign in once from the app. Bridge makes its own password for the server, and the server picks it up by itself.

On another Linux, install Proton Mail Bridge and run `protonmail-bridge --cli`. Type `login` to sign in. Type `info`
to see the password that Bridge made, and put that password in a file. It isn't the password of your Proton account.
Bridge also made its own certificate. Type `cert export` and a folder, and set `certificateFile` to the file `cert.pem`
there. Delete the file `key.pem`, because the server doesn't need it. Type `change imap-security`, and answer `yes` if
Bridge offers "SSL". Type `exit`. Then keep Bridge running with `protonmail-bridge --noninteractive`.

Any other IMAP server works too. Set its `host` and `port`. The port must use encryption from the
start (SSL/TLS), which is usually port 993. STARTTLS doesn't work. If the server made its own certificate, set
`certificateFile`. Every other certificate must be valid.

### Add the accounts

On NixOS, turn on the programs that you need. Then add accounts in the app:

    services.reorgz.thunderbird.enable = true;
    services.reorgz.protonBridge.enable = true;

Thoughty reads every account that you sign in to there. To give an account a short name, add it to the settings too.
This also turns on its program, and the app fills in the address when you sign in:

    services.reorgz.mail = {
      School = {
        kind = "thunderbird";
        address = "me@school.example";
      };
      Proton = {
        kind = "proton";
        address = "me@proton.example";
      };
    };

On another Linux, `reorgz-server setup` asks for them. You can also add them to the settings file:

    [mail.School]
    kind = "thunderbird"
    address = "me@school.example"

    [mail.Proton]
    kind = "imap"
    address = "me@proton.example"
    # host = "127.0.0.1"
    # port = 1143
    # user = "me@proton.example"
    passwordFile = "/etc/reorgz/proton"
    certificateFile = "/etc/reorgz/bridge/cert.pem"

Then run `check` again. It tries each account. In the app, **Settings > Services** shows when the server
last read each one, and **Check email now** looks at once. The first look covers only the last day.

### Sign in from the app

This works for the programs that the NixOS module runs. In the app, open **Settings > Services**. It lists each
program with your accounts there.

- **Thunderbird:** Choose **Add account**, or **Open Thunderbird** if you have one. You see its window on your server.
  Tap a box in the window. Then type below it, and choose **Type it**. **Zoom in** makes the window larger. Leave
  Thunderbird open when you go back. To sign out, remove the account in the same window.
- **Proton:** Choose **Add account** and type your password. If your account needs a code from an authenticator app, the
  page asks for it. The server gives your answers to Proton Mail Bridge. Then the app shows how much of your email the
  server has. The newest comes first, and Thoughty can read it already. Email that you receive during the download
  comes after it. **Sign out** takes the account off your server.

The page closes after 10 minutes, or when you open another one. Soon after you leave it, the server looks for email.
If a school asks you to sign in again later, open Thunderbird again.

What you type goes from the app to your server, and from there to the email program. The app and the server don't keep
it. Your network must keep it private on the way, so use Tailscale or another private network. While the page is open,
anyone who has its secret address can use the window.

To use a large screen instead, add yourself to the group `reorgz-mail` and rebuild. Then run
`ssh -N -L 5977:/run/reorgz-mail/screen me@my-server` on your computer, and open `localhost:5977` in a screen
viewer (VNC).

## Thoughty's settings

What sets up the model belongs in the server's settings:

| Setting | What it does | If you leave it out |
|---|---|---|
| `url` | The address of the model's service | OpenRouter, or Ollama on NixOS |
| `model` | The name of the model. It must be able to use tools. | You must set this |
| `contextTokens` | How much the model can hold | 32,768 |
| `turnTokens` | The most for one message and its answer | 16,384 |

You change the rest in the app, under **Settings > Thoughty settings > Change how Thoughty works**. The server keeps it.
You can also set starting values here. A value that you change in the app wins over the one here:

| Setting | What it does | If you leave it out |
|---|---|---|
| `instructions` | What you want from Thoughty | The text from the app |
| `hiddenNotebooks` | Notebooks that Thoughty never reads | None |
| `maxSteps` | How often it may look things up for one message | 16 |
| `reviewEveryDays`, `reviewHour`, `reviewPrompt` | A regular look over your notes. 0 days turns it off. | Off |
| `mailEveryMinutes` | How often the server also looks for email that it missed. 0 stops reading email by itself. | 60 |
| `quietFromHour`, `quietToHour` | When Thoughty sends no reminders | 22 to 8 |
| `remindersPerDay` | The most reminders in one day | 5 |

If you used Thoughty in the app before, open **Settings > Thoughty settings** there. It shows the settings that
you had changed, ready to copy. Copy your hidden notebooks before you connect.

The app tells the server your time zone, and tells it again when you travel. Until then, the server uses its own.

Thoughty names each new chat with one short request to the model. To turn this off, write `nameChats = false`
at the top of the file, next to `data`.

## What it does with your notes

- It gets the latest notes before each message and before each change.
- If you changed a note after Thoughty suggested a change to it, the suggestion expires.
- If the server can't push, it takes its commit back and keeps the card open. So its copy never differs from
  your repository, and there is nothing to merge.
- When you ask for the latest events, it gets your calendar links and commits the new events without asking you.
  They hold only what the calendar says. It never changes a calendar.
- It makes a notebook for Thoughty, `thoughtys-brain.org`, with two empty headings, without asking you. What goes into it waits for
  your approval.
- It reads and writes only org files and their archives. It ignores hidden files and links.
- It trusts your Git server's SSH key the first time, and refuses to connect if that key changes later. If you
  expected the change, delete `known_hosts` in the data folder.

## What the app does

- It sends your own edits to the Git repository before each message, so Thoughty sees them.
- After you approve a change, it gets the change through Git. **Undo** takes it back, like any other edit.
- It looks at the server a minute after a scheduled task or a review starts, and at each regular sync. Then it
  tells you what is new. It knows reminders in advance, so they come on time without a network.
- If you turn on **Stay connected**, it keeps a connection open instead, and hears about news right away.
- Without a network, you can still read the open chat.

## What the app can ask

Every request needs the header `Authorization: Bearer <token>`.

| Request | What it does |
|---|---|
| `GET /v1/state` | Gives the open chat, the list of chats, the scheduled tasks and the latest commit |
| `GET /v1/live` | Gives the same, and then each change as it happens |
| `POST /v1/act` | Does one thing, such as `{"do": "say", "text": "What is late?"}`. `Act` in `rust/rules/src/link.rs` lists them all. |
| `GET /v1/contacts?query=ana` | Finds contacts by name, address or number |
| `POST /v1/contacts` | Finds the contact for a name and an address, or makes one |
| `PUT /v1/contacts` | Takes the contacts from your phone |
| `GET /v1/contacts/{id}` | Gives the newest email with this person |
| `POST /v1/contacts/{id}` | Changes **Always tell me** or the note about this person |
| `GET /v1/phone` | Shows what your phone told the server about itself. The desktop app uses it for the **Alarms** page |
| `PUT /v1/phone` | Gives the names of your saved codes and items, and your reminder settings |
