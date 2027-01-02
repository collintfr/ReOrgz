# Runs the real Thunderbird with its hidden screen and our add-on, against a real mailbox. It signs in
# as you would, by typing on that screen. Then the server reads an email and saves a draft.
module:
{ pkgs, ... }:
let
  profile = pkgs.writeText "user.js" ''
    user_pref("mail.accountmanager.accounts", "account1");
    user_pref("mail.accountmanager.defaultaccount", "account1");
    user_pref("mail.account.account1.identities", "id1");
    user_pref("mail.account.account1.server", "server1");
    user_pref("mail.identity.id1.fullName", "Me");
    user_pref("mail.identity.id1.useremail", "me@example.com");
    user_pref("mail.identity.id1.valid", true);
    user_pref("mail.identity.id1.draft_folder", "imap://me@localhost/Drafts");
    user_pref("mail.server.server1.hostname", "localhost");
    user_pref("mail.server.server1.port", 143);
    user_pref("mail.server.server1.type", "imap");
    user_pref("mail.server.server1.userName", "me");
    user_pref("mail.server.server1.name", "School");
    user_pref("mail.server.server1.socketType", 0);
    user_pref("mail.server.server1.authMethod", 3);
    user_pref("mail.server.server1.login_at_startup", true);
  '';
  profiles = pkgs.writeText "profiles.ini" ''
    [Profile0]
    Name=p
    IsRelative=1
    Path=p
    Default=1
    [General]
    StartWithLastProfile=1
  '';
  # Like Proton Mail Bridge, this mailbox vouches for itself.
  certificate = pkgs.runCommand "certificate" { nativeBuildInputs = [ pkgs.openssl ]; } ''
    mkdir $out && cd $out
    openssl req -x509 -newkey rsa:2048 -nodes -keyout key.pem -out cert.pem -days 3650 -subj /CN=127.0.0.1 -addext subjectAltName=IP:127.0.0.1
  '';
  dovecot = pkgs.writeText "dovecot.conf" ''
    dovecot_config_version = 2.4.0
    dovecot_storage_version = 2.4.0
    base_dir = /run/dovecot-test
    log_path = /dev/stderr
    protocols = imap
    default_internal_user = nobody
    default_internal_group = nogroup
    default_login_user = nobody
    ssl = yes
    ssl_server_cert_file = ${certificate}/cert.pem
    ssl_server_key_file = ${certificate}/key.pem
    auth_allow_cleartext = yes
    mail_driver = maildir
    mail_path = /srv/mail/box
    first_valid_uid = 1
    first_valid_gid = 1
    passdb static {
      password = secret
    }
    userdb static {
      fields {
        uid = nobody
        gid = nogroup
        home = /srv/mail
      }
    }
    service imap-login {
      chroot =
    }
    service anvil {
      chroot =
    }
    namespace inbox {
      inbox = yes
      separator = /
      mailbox Drafts {
        auto = subscribe
        special_use = \Drafts
      }
      mailbox Trash {
        auto = subscribe
        special_use = \Trash
      }
      mailbox Junk {
        auto = subscribe
        special_use = \Junk
      }
      mailbox Sent {
        auto = subscribe
        special_use = \Sent
      }
    }
  '';
  # A mailbox that wants you to sign in on Microsoft's page, like a school's.
  school = pkgs.writeText "school.py" ''
    import socketserver


    class Mailbox(socketserver.StreamRequestHandler):
        def handle(self):
            self.wfile.write(b"* OK [CAPABILITY IMAP4rev1 AUTH=XOAUTH2 SASL-IR] Hello\r\n")
            for line in self.rfile:
                self.wfile.write(b"* CAPABILITY IMAP4rev1 AUTH=XOAUTH2 SASL-IR\r\n" + line.split()[0] + b" OK Done\r\n")


    socketserver.ThreadingTCPServer(("127.0.0.1", 14300), Mailbox).serve_forever()
  '';
in
{
  name = "reorgz-mail";
  nodes.machine = {
    imports = [ module ];
    virtualisation = { memorySize = 3072; cores = 2; };
    environment.systemPackages = [ pkgs.xdotool pkgs.socat pkgs.curl pkgs.jq pkgs.websocat ];
    systemd.services.dovecot-test = { wantedBy = [ "multi-user.target" ]; serviceConfig.ExecStart = "${pkgs.dovecot}/bin/dovecot -F -c ${dovecot}"; };
    systemd.services.school-test = { wantedBy = [ "multi-user.target" ]; serviceConfig.ExecStart = "${pkgs.python3}/bin/python3 ${school}"; };
    systemd.tmpfiles.rules = [
      "d /srv/mail 0755 nobody nogroup"
      "d /srv/mail/box 0700 nobody nogroup"
      "d /srv/mail/box/new 0700 nobody nogroup"
      "d /srv/mail/box/cur 0700 nobody nogroup"
      "d /srv/mail/box/tmp 0700 nobody nogroup"
      "d /var/lib/reorgz-mail 0700 reorgz-mail reorgz-mail"
      "d /var/lib/reorgz-mail/.thunderbird 0700 reorgz-mail reorgz-mail"
      "d /var/lib/reorgz-mail/.thunderbird/p 0700 reorgz-mail reorgz-mail"
      "C /var/lib/reorgz-mail/.thunderbird/profiles.ini 0600 reorgz-mail reorgz-mail - ${profiles}"
      "C /var/lib/reorgz-mail/.thunderbird/p/user.js 0600 reorgz-mail reorgz-mail - ${profile}"
    ];
    services.reorgz = {
      enable = true;
      tokenFile = "/etc/reorgz-token";
      git.url = "/srv/notes.git";
      thoughty.model = "none";
      mail.School = { kind = "thunderbird"; address = "me@example.com"; };
      mail.Other = { kind = "imap"; address = "me@example.com"; port = 993; certificateFile = "${certificate}/cert.pem"; passwordFile = "/etc/mail-secret"; };
      mail.Proton = { kind = "proton"; address = "me@proton.example"; };
    };
    environment.etc.mail-secret.text = "secret";
    environment.etc.reorgz-token.text = "a-token-that-is-long-enough";
  };
  testScript = ''
    import json
    import shlex

    machine.wait_for_unit("dovecot-test.service")
    machine.succeed(
        "printf 'From: Kim <kim@example.com>\\r\\nTo: me@example.com\\r\\nSubject: Essay\\r\\nMessage-ID: <essay@example.com>\\r\\nDate: %s\\r\\n\\r\\nIs it done?\\r\\n' \"$(date -R)\" > /srv/mail/box/new/1.a.b && chown nobody:nogroup /srv/mail/box/new/1.a.b",
    )
    def ask(question):
        text = json.dumps({"address": "me@example.com"} | question)
        return json.loads(machine.succeed(f"echo {shlex.quote(text)} | timeout 110 socat -t 110 - UNIX-CONNECT:/run/reorgz-bridge/reorgz-thunderbird"))


    machine.wait_for_file("/run/reorgz-bridge/reorgz-thunderbird", timeout=600)

    # Only the group can open the screen.
    machine.succeed("test \"$(stat -c '%a %U %G' /run/reorgz-mail/screen)\" = '660 reorgz-mail reorgz-mail'")
    machine.fail("su -s /bin/sh nobody -c 'ls /run/reorgz-mail/screen'")
    machine.fail("su -s /bin/sh nobody -c 'ls /run/reorgz-bridge/reorgz-thunderbird'")
    machine.succeed("test \"$(stat -c '%a %U %G' /run/reorgz-bridge/reorgz-thunderbird)\" = '660 reorgz-mail reorgz-bridge'")

    # Sign in on the hidden screen, from inside the service's own folders.
    screen = "nsenter -t $(systemctl show -P MainPID reorgz-thunderbird) -m env DISPLAY=:77 XAUTHORITY=/tmp/xauthority xdotool"
    essay = "grep -q '1.a.b:2,' <(ls /srv/mail/box/cur)"
    machine.wait_until_succeeds(f"{screen} type secret && {screen} key Return && sleep 10 && {essay}", timeout=600)
    # This machine has no notes and no model, so the check as a whole fails.
    for name in ["School", "Other"]:
        machine.wait_until_succeeds(f"(reorgz check || true) | grep 'Email, {name}: can read the inbox. Emails in the first look: 1'", timeout=60)

    # The locked-down service reads both accounts too, and not only root.
    api = "curl -sS -H 'Authorization: Bearer a-token-that-is-long-enough' -H 'Content-Type: application/json' http://127.0.0.1:8630/v1"
    machine.succeed(f"{api}/act -d '{json.dumps({'do': 'checkMail'})}'")
    machine.wait_until_succeeds(f"{api}/state | jq -e '[.mail[] | .last != null and .problem == \"\"] == [true, true]'", timeout=120)

    assert ask({"ask": "find", "words": "essay", "most": 5})["answer"][0]["id"] == "essay@example.com"
    assert not ask({"ask": "find", "words": "essay", "most": 5})["answer"][0]["isRead"]
    assert len(ask({"ask": "find", "words": "essay", "unread": True, "most": 5})["answer"]) == 1
    opened = ask({"ask": "read", "email": "essay@example.com"})["answer"]
    assert "Is it done?" in opened["parts"][0]["text"] and not opened["isRead"]
    assert ask({"ask": "reply", "email": "essay@example.com", "text": "Yes."})["answer"]
    machine.wait_until_succeeds("grep -r 'In-Reply-To: <essay@example.com>' /srv/mail/box/.Drafts", timeout=60)
    assert "problem" in ask({"ask": "delete", "email": "essay@example.com"})

    # Dates find it without any words. Then it moves to a new folder inside another new one, and is read there.
    days = lambda since, until: ask({"ask": "find", "everywhere": True, "words": "", "since": since, "until": until, "most": 5})["answer"]
    assert "essay@example.com" in [m["id"] for m in days("2020-01-01T00:00:00Z", None)]
    assert days("2020-01-01T00:00:00Z", "2021-01-01T00:00:00Z") == []
    assert ask({"ask": "find", "words": "essay", "until": "2021-01-01T00:00:00Z", "everywhere": True, "most": 5})["answer"] == []
    move = {"ask": "change", "emails": ["essay@example.com"], "read": True, "folder": "Classes/Müll & Co"}
    for _ in range(2):
        moved = ask(move)
        assert moved.get("answer") is True, moved
    folders = ask({"ask": "folders"})["answer"]
    assert "Classes/Müll & Co" in folders and "Inbox" in folders, folders
    machine.wait_until_succeeds("grep -rl 'Message-ID: <essay@example.com>' /srv/mail/box/.Classes.*/cur | grep ':2,.*S'", timeout=60)
    machine.fail("grep -rl 'Message-ID: <essay@example.com>' /srv/mail/box/cur /srv/mail/box/new")
    # An approved card can put it in the trash, where it stays. Nothing is ever junk.
    assert "problem" in ask(move | {"folder": "Junk"})
    assert ask(move | {"folder": "Trash"}).get("answer") is True
    machine.wait_until_succeeds("grep -rl 'Message-ID: <essay@example.com>' /srv/mail/box/.Trash/cur", timeout=60)
    assert ask({"ask": "sent", "since": "2020-01-01T00:00:00Z"})["answer"] == []
    # Thunderbird tells the news by itself.
    machine.succeed(
        "sed 's/essay@/news@/' $(grep -rl 'Message-ID: <essay@example.com>' /srv/mail/box/.Trash/cur | head -1) > /srv/mail/box/new/2.a.b && chown nobody:nogroup /srv/mail/box/new/2.a.b",
    )
    assert ask({"ask": "wait", "seen": 0})["answer"] > 0

    # Proton Mail Bridge runs without a desktop, and keeps its key in its own password store.
    machine.wait_until_succeeds("find /var/lib/reorgz-mail/pass -name '*.gpg' | grep .", timeout=120)
    machine.succeed("systemctl is-active reorgz-proton.service")
    # The server gets Bridge's certificate, and never its key.
    machine.succeed("test \"$(stat -c '%a %G' /run/reorgz-bridge/proton-certificate)\" = '640 reorgz-bridge'")
    machine.succeed("grep 'BEGIN CERTIFICATE' /run/reorgz-bridge/proton-certificate && ! grep 'PRIVATE KEY' /run/reorgz-bridge/proton-certificate")
    machine.fail("ls /var/lib/reorgz-mail/certificate/key.pem")
    # The first start turned on encryption from the start, so the next one finds it on.
    machine.succeed("grep 'IMAP setting to \"SSL\"' /run/reorgz-bridge/proton-accounts")
    machine.succeed("systemctl restart reorgz-proton.service")
    machine.succeed("grep 'IMAP setting to \"STARTTLS\"' /run/reorgz-bridge/proton-accounts")

    # The app's page reaches the hidden screen, and Bridge's questions. Bridge starts again afterwards.
    def sign_in(account, typed, wait):
        path = json.loads(machine.succeed(f"{api}/sign-in/{account} -X POST"))["path"]
        return machine.succeed(f"{typed} | timeout {wait} websocat -b --no-close ws://127.0.0.1:8630{path}socket | tr -cd '[:print:]' || true")


    assert "RFB 003" in sign_in("thunderbird", "sleep 5", 8)
    said = sign_in("proton", "(sleep 60; echo login; sleep 10; echo nobody; sleep 10)", 85)
    assert "Username: nobody" in said and "Password:" in said, said[-300:]
    machine.succeed("curl -sf http://127.0.0.1:8630/novnc/core/rfb.js | grep RFB")
    machine.wait_until_succeeds("systemctl is-active reorgz-proton.service", timeout=120)
    # Nobody signed in there, and the server knows. It found the account in Thunderbird by itself.
    machine.wait_until_succeeds("grep 'No active accounts' /run/reorgz-bridge/proton-accounts", timeout=180)
    machine.succeed("test \"$(stat -c '%a %G' /run/reorgz-bridge/proton-accounts)\" = '640 reorgz-bridge'")
    machine.wait_until_succeeds(f"{api}/state | jq -e '(.programs | length) == 2 and all(.programs[]; .is_ready) and ([.mail[].name] | sort) == [\"Other\", \"School\"]'", timeout=120)

    # The server has no web browser, so Thunderbird opens Microsoft's sign-in page in its own window.
    machine.succeed("systemctl stop reorgz-thunderbird")
    machine.succeed(
        "printf 'user_pref(\"%s\", %s);\\n' mail.server.server1.hostname '\"outlook.office365.com\"' network.dns.localDomains '\"outlook.office365.com\"' "
        "mail.server.server1.port 14300 mail.server.server1.authMethod 10 >> /var/lib/reorgz-mail/.thunderbird/p/user.js"
    )
    machine.succeed("systemctl start reorgz-thunderbird")
    machine.wait_until_succeeds(f"{screen} search --onlyvisible --name 'Enter credentials for me on outlook.office365.com'", timeout=300)
  '';
}
