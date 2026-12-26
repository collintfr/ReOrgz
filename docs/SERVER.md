# Run Thoughty on your server

The server runs Thoughty next to your model. It keeps its own copy of your notes and syncs it through the
same Git repository as the app. Thoughty suggests changes, and nothing changes until you approve. Then the
server commits and pushes at once.

You need:

- a Git repository with your notes, which the app already syncs with
- a model with an OpenAI-compatible address, such as Ollama or llama.cpp
- **Git** turned on in the app, under Sync, with that same repository
- a private network between your phone and the server, such as Tailscale

**Keep the server off the open internet.** It doesn't encrypt its traffic, because your private network does.

## Set it up on NixOS

1. Make the secrets on the server. Keep them outside your NixOS settings:

       sudo install -d -m 700 /var/secrets
       openssl rand -hex 32 | sudo tee /var/secrets/reorgz-token > /dev/null
       sudo ssh-keygen -t ed25519 -N "" -f /var/secrets/reorgz-ssh

2. Add `/var/secrets/reorgz-ssh.pub` to your Git server as a key that can write.
3. Add this flake and the service to your system:

       # flake.nix
       inputs.reorgz.url = "github:collintfr/ReOrgz";

       # in the modules of your system
       reorgz.nixosModules.default

       # configuration.nix
       services.reorgz = {
         enable = true;
         listen = "100.64.0.1:8630";   # the server's address in your private network
         tokenFile = "/var/secrets/reorgz-token";
         git = {
           url = "git@example.com:me/notes.git";
           sshKeyFile = "/var/secrets/reorgz-ssh";
         };
         thoughty = {
           url = "http://127.0.0.1:11434/v1";
           model = "qwen3:32b";
           contextTokens = 65536;
         };
       };

4. Open the port only for your private network:

       networking.firewall.interfaces.tailscale0.allowedTCPPorts = [ 8630 ];

5. Rebuild your system. Then try the settings, and connect the app:

       sudo reorgz check
       sudo reorgz pair

   `check` tries the Git repository and the model, and says what to fix. `pair` shows a QR code for the app.

To see what the server does, run `journalctl -u reorgz`. It never writes your notes or messages there.

## Set it up on another Linux

Build it with `nix build .#server`, or with `cargo build --release -p server` in `rust`. It needs `git` and
OpenSSH. Then run these as the user that will run the server:

    reorgz-server setup   # asks for each setting, tries it and saves it
    reorgz-server check   # tries the settings again, and says what to fix
    reorgz-server pair    # shows a QR code that connects the app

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

This is optional. The server looks for new email every hour. Thoughty sorts it into tasks, follow-ups and
drafts, and says why. You get one notification and check the results in one chat. Your notes don't change
until you approve it. A draft goes straight to the drafts folder of the account that got the email. Check it there, and
send it yourself. If the server can't save a draft, it shows you a card to try again.

Thoughty gets the text of an email without any tools, so an email can't make it do something. The server has no
code that sends, moves or deletes email. In a chat, you can also ask Thoughty to find or read an email.

Update the app and the server together before you add an account.

### An account in Thunderbird

Use this for an account that only Thunderbird can open, such as a school account.

1. Install Thunderbird on the server's machine and sign in to the account there. It must keep running.
2. Install [thunderbird-cli](https://github.com/vitalio-sh/thunderbird-cli): its add-on in Thunderbird, and its
   bridge with `npm install -g thunderbird-cli-bridge`. Its
   [setup guide](https://github.com/vitalio-sh/thunderbird-cli/blob/main/docs/SETUP.md) has the details.
3. Start the bridge with a token. Without one, any program on that machine can use your mailbox, and the bridge
   itself can send email:

       TB_AUTH_TOKEN="$(sudo cat /var/secrets/thunderbird)" tb-bridge

Thunderbird needs a screen. On a machine without one, a virtual screen such as Xvfb may work. We haven't tried it.

### Proton Mail

Use this with a paid Proton plan, which includes Proton Mail Bridge.

1. Install Proton Mail Bridge on the server's machine. On NixOS, set `services.protonmail-bridge.enable = true`.
2. Run `protonmail-bridge --cli`. Type `login` to sign in, and then `info` to see the password that the bridge made.
3. Use that password below, not the one of your Proton account.

Any other IMAP server works too. Set its `host` and `port`. Port 993 starts with encryption, and every other port
must offer it with STARTTLS. The server accepts a certificate that nobody vouches for only on the same machine.

### Add the accounts

On NixOS, choose a name for each account:

    services.reorgz.mail = {
      School = {
        kind = "thunderbird";
        address = "me@school.example";
        passwordFile = "/var/secrets/thunderbird";   # the token of the bridge
      };
      Proton = {
        kind = "imap";
        address = "me@proton.example";
        passwordFile = "/var/secrets/proton";
      };
    };

On another Linux, `reorgz-server setup` asks for them. You can also add them to the settings file:

    [mail.School]
    kind = "thunderbird"
    address = "me@school.example"
    # url = "http://127.0.0.1:7700"
    passwordFile = "/etc/reorgz/thunderbird"

    [mail.Proton]
    kind = "imap"
    address = "me@proton.example"
    # host = "127.0.0.1"
    # port = 1143
    # user = "me@proton.example"
    passwordFile = "/etc/reorgz/proton"

Then run `check` again. It tries each account. In the app, **Settings > Thoughty settings** shows when the server
last read each one, and **Check email now** looks at once. The first look covers only the last day.

## Thoughty's settings

| Setting | What it does | If you leave it out |
|---|---|---|
| `url` | The address of the model's service | OpenRouter, or Ollama on NixOS |
| `model` | The name of the model. It must be able to use tools. | You must set this |
| `instructions` | What you want from Thoughty | The text from the app |
| `hiddenNotebooks` | Notebooks that Thoughty never reads | None |
| `contextTokens` | How much the model can hold | 32,768 |
| `turnTokens` | The most for one message and its answer | 16,384 |
| `maxSteps` | How often it may look things up for one message | 16 |
| `reviewEveryDays`, `reviewHour`, `reviewPrompt` | A regular look over your notes. 0 days turns it off. | Off |
| `mailEveryMinutes` | How often the server looks for new email. 0 turns it off. | 60 |
| `quietFromHour`, `quietToHour` | When Thoughty sends no reminders | 22 to 8 |
| `remindersPerDay` | The most reminders in one day | 5 |

If you used Thoughty in the app before, open **Settings > Thoughty settings** there. It shows the settings that
you had changed, ready to copy. Copy your hidden notebooks before you connect.

The server uses its own time zone for "now". Set it to the one where you live.

## What it does with your notes

- It gets the latest notes before each message and before each change.
- If you changed a note after Thoughty suggested a change to it, the suggestion expires.
- If the server can't push, it takes its commit back and keeps the card open. So its copy never differs from
  your repository, and there is nothing to merge.
- When you ask for the latest events, it gets your calendar links and commits the new events without asking you.
  They hold only what the calendar says. It never changes a calendar.
- It reads and writes only org files and their archives. It ignores hidden files and links.
- It trusts your Git server's SSH key the first time, and refuses to connect if that key changes later. If you
  expected the change, delete `known_hosts` in the data folder.

## What the app does

- It sends your own edits to the Git repository before each message, so Thoughty sees them.
- After you approve a change, it gets the change through Git. **Undo** takes it back, like any other edit.
- It looks at the server a minute after a scheduled task or a review starts, and at each regular sync. Then it
  tells you what is new. It knows reminders in advance, so they come on time without a network.
- Without a network, you can still read the open chat.

## What the app can ask

Every request needs the header `Authorization: Bearer <token>`.

| Request | What it does |
|---|---|
| `GET /v1/state` | Gives the open chat, the list of chats, the scheduled tasks and the latest commit |
| `GET /v1/live` | Gives the same, and then each change as it happens |
| `POST /v1/act` | Does one thing, such as `{"do": "say", "text": "What is late?"}`. `Act` in `rust/rules/src/link.rs` lists them all. |
| `PUT /v1/phone` | Gives the names of your saved codes and items, and your reminder settings |
