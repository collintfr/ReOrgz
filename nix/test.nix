# Starts a NixOS machine with the server, a Git repository behind SSH and a made-up model. Then it
# approves a change, and checks that the change reaches the repository.
module:
{ pkgs, ... }:
let
  token = "a-token-that-is-long-enough";
  model = pkgs.writers.writePython3 "model" { } ''
    import http.server
    import json


    ACCOUNTS = [{"id": "a", "identities": [{"email": "me@example.com"}]}]
    # The paths of the Thunderbird bridge.
    MAIL = {
        "/accounts": ACCOUNTS,
        "/accounts/a/folders": [{"id": "a://INBOX", "type": "inbox"}],
        "/messages/search": {"messages": []},
    }


    class Model(http.server.BaseHTTPRequestHandler):
        def do_GET(self):
            assert self.headers["Authorization"] == "Bearer bridge-secret"
            self.send_response(200)
            self.end_headers()
            self.wfile.write(json.dumps(MAIL[self.path]).encode())

        def do_POST(self):
            body = self.rfile.read(int(self.headers["Content-Length"]))
            if self.path in MAIL:
                return self.do_GET()
            said = json.loads(body)["messages"][-1]
            assert self.headers["Authorization"] == "Bearer model-secret"
            text = {"notebook": "home.org", "title": "Buy paint"}
            call = {"name": "create_entry", "arguments": json.dumps(text)}
            calls = {"tool_calls": [{"id": "c1", "function": call}]}
            done = {"content": "Look at the card."}
            reply = done if said["role"] == "tool" else calls
            self.send_response(200)
            self.end_headers()
            answer = {"choices": [{"message": reply}]}
            self.wfile.write(json.dumps(answer).encode())


    http.server.HTTPServer(("127.0.0.1", 8000), Model).serve_forever()
  '';
in
{
  name = "reorgz-server";
  nodes.machine = {
    imports = [ module ];
    environment.systemPackages = [ pkgs.git pkgs.jq ];
    programs.git = { enable = true; config = { init.defaultBranch = "main"; safe.directory = "*"; }; };
    services.openssh.enable = true;
    users.users.git = { isSystemUser = true; group = "git"; home = "/srv/git"; createHome = true; shell = pkgs.bash; };
    users.groups.git = { };
    systemd.services.model = { wantedBy = [ "multi-user.target" ]; serviceConfig.ExecStart = model; };
    services.reorgz = {
      enable = true;
      tokenFile = "/var/secrets/token";
      modelKeyFile = "/var/secrets/model";
      git = { url = "git@localhost:notes.git"; sshKeyFile = "/var/secrets/ssh"; };
      mail.School = { kind = "thunderbird"; address = "me@example.com"; url = "http://127.0.0.1:8000"; passwordFile = "/var/secrets/bridge"; };
      thoughty = { url = "http://127.0.0.1:8000/v1"; model = "test"; contextTokens = 65536; };
    };
    # The test makes the secrets first.
    systemd.services.reorgz.wantedBy = pkgs.lib.mkForce [ ];
  };
  testScript = ''
    import json


    def act(do):
        signed = "curl -sS --fail-with-body -H 'Authorization: Bearer ${token}' -H 'Content-Type: application/json'"
        return json.loads(machine.succeed(f"{signed} -d '{json.dumps(do)}' http://127.0.0.1:8630/v1/act"))


    machine.wait_for_unit("sshd.service")
    machine.wait_for_unit("model.service")
    machine.succeed(
        "install -d -m 700 /var/secrets && printf ${token} > /var/secrets/token && printf model-secret > /var/secrets/model && printf bridge-secret > /var/secrets/bridge",
        "ssh-keygen -q -t ed25519 -N ''' -f /var/secrets/ssh",
        "install -d -m 700 -o git -g git /srv/git/.ssh && install -m 600 -o git -g git /var/secrets/ssh.pub /srv/git/.ssh/authorized_keys",
        "git init -q /tmp/notes && printf '* Home\\n' > /tmp/notes/home.org && cd /tmp/notes && git add . && git -c user.name=a -c user.email=a@b commit -qm a",
        "git clone -q --bare /tmp/notes /srv/git/notes.git && chown -R git:git /srv/git",
        "systemctl start reorgz.service",
    )
    machine.wait_for_open_port(8630)
    machine.fail("curl -sf http://127.0.0.1:8630/v1/state")

    assert "ok       Email, School" in machine.succeed("reorgz check | tee /dev/stderr")
    assert "Token:   ${token}" in machine.succeed("reorgz pair --address http://100.64.0.1:8630")
    machine.fail("su -s /bin/sh git -c 'reorgz pair --address http://100.64.0.1:8630'")

    act({"do": "say", "text": "Buy paint"})
    state = "curl -s -H 'Authorization: Bearer ${token}' http://127.0.0.1:8630/v1/state"
    machine.wait_until_succeeds(f"{state} | jq -e '.chat.phase == \"READY\" and .problem == \"\"'", timeout=60)
    act({"do": "approve", "approve": [{"card": 1}]})
    notes = "git --git-dir /srv/git/notes.git show main:home.org"
    assert machine.succeed(notes) == "* Home\n* Buy paint\n"

    # The service itself reads email too, and not only root.
    act({"do": "checkMail"})
    machine.wait_until_succeeds(f"{state} | jq -e '.mail[0].last != null and .mail[0].problem == \"\"'", timeout=60)

    # The chat is still there after a restart, and nobody else can read it.
    machine.succeed("systemctl restart reorgz.service")
    machine.wait_for_open_port(8630)
    machine.succeed(f"{state} | jq -e '.chat.cards[0].status == \"APPROVED\"'")
    machine.fail("sudo -u git ls /var/lib/reorgz/ 2>/dev/null || su -s /bin/sh git -c 'cat /var/lib/reorgz/chat.json'")
    print(machine.succeed("systemd-analyze security reorgz.service --no-pager | tail -1"))
  '';
}
