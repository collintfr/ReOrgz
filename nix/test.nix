# Starts a NixOS machine with the server, a Git repository behind SSH and a made-up model. Then it
# approves a change, and checks that the change reaches the repository. A second machine keeps the repository itself.
module:
{ pkgs, ... }:
let
  # A key for tests only, which everyone knows.
  phone = import "${pkgs.path}/nixos/tests/ssh-keys.nix" pkgs;
  model = pkgs.writers.writePython3 "model" { } ''
    import http.server
    import json


    class Model(http.server.BaseHTTPRequestHandler):
        def do_POST(self):
            body = self.rfile.read(int(self.headers["Content-Length"]))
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
      modelKeyFile = "/var/secrets/model";
      git.url = "git@localhost:notes.git";
      thoughty = { url = "http://127.0.0.1:8000/v1"; model = "test"; contextTokens = 65536; };
    };
    # The test makes the model's key first. The server makes its own token and Git key.
    systemd.services.reorgz.wantedBy = pkgs.lib.mkForce [ ];
  };
  nodes.home = {
    imports = [ module ];
    environment.systemPackages = [ pkgs.git ];
    services.openssh.enable = true;
    networking.firewall.allowedTCPPorts = [ 8630 ];
    # An address like the ones from Tailscale.
    networking.interfaces.eth1.ipv4.addresses = [ { address = "100.64.0.7"; prefixLength = 10; } ];
    services.reorgz = {
      enable = true;
      listen = "0.0.0.0:8630";
      git = { host = true; phoneKeys = [ phone.snakeOilPublicKey ]; };
      thoughty = { url = "http://127.0.0.1:1/v1"; model = "none"; };
    };
  };
  testScript = ''
    import json


    def act(do):
        signed = f"curl -sS --fail-with-body -H 'Authorization: Bearer {token}' -H 'Content-Type: application/json'"
        return json.loads(machine.succeed(f"{signed} -d '{json.dumps(do)}' http://127.0.0.1:8630/v1/act"))


    machine.wait_for_unit("sshd.service")
    machine.wait_for_unit("model.service")
    machine.succeed(
        "install -d -m 700 /var/secrets && printf model-secret > /var/secrets/model",
        "install -d -m 700 -o git -g git /srv/git/.ssh",
        "git init -q /tmp/notes && printf '* Home\\n' > /tmp/notes/home.org && cd /tmp/notes && git add . && git -c user.name=a -c user.email=a@b commit -qm a",
        "git clone -q --bare /tmp/notes /srv/git/notes.git && chown -R git:git /srv/git",
        "systemctl start reorgz.service",
    )
    machine.wait_for_open_port(8630)
    machine.fail("curl -sf http://127.0.0.1:8630/v1/state")

    # The first check shows the key, and works after the Git server knows it.
    checked = machine.fail("reorgz check")
    key = next(line for line in checked.splitlines() if line.startswith("ssh-ed25519 "))
    assert "problem  Git" in checked, checked
    machine.succeed(f"echo '{key}' | install -m 600 -o git -g git /dev/stdin /srv/git/.ssh/authorized_keys")
    machine.succeed("reorgz check >&2")
    paired = machine.succeed("reorgz pair --address http://100.64.0.1:8630")
    token = paired.split("Token:")[1].split()[0]
    assert len(token) == 64
    machine.fail("su -s /bin/sh git -c 'cat /var/lib/reorgz-secrets/token'")
    machine.fail("su -s /bin/sh git -c 'reorgz pair --address http://100.64.0.1:8630'")

    act({"do": "say", "text": "Buy paint"})
    state = f"curl -s -H 'Authorization: Bearer {token}' http://127.0.0.1:8630/v1/state"
    machine.wait_until_succeeds(f"{state} | jq -e '.chat.phase == \"READY\" and .problem == \"\"'", timeout=60)
    act({"do": "approve", "approve": [{"card": 1}]})
    notes = "git --git-dir /srv/git/notes.git show main:home.org"
    assert machine.succeed(notes) == "* Home\n* Buy paint\n"

    # The chat and the token are still there after a restart, and nobody else can read it.
    machine.succeed("systemctl restart reorgz-secrets.service reorgz.service")
    machine.wait_for_open_port(8630)
    machine.succeed(f"{state} | jq -e '.chat.cards[0].status == \"APPROVED\"'")
    machine.fail("sudo -u git ls /var/lib/reorgz/ 2>/dev/null || su -s /bin/sh git -c 'cat /var/lib/reorgz/chat.json'")

    # The other machine makes the repository, and lets its own server in. It has no model, so the check as a whole fails.
    home.wait_for_unit("reorgz.service")
    home.wait_for_unit("sshd.service")
    checked = home.fail("reorgz check")
    assert "syncs with it by itself" in checked and "ok       Git: can read and write. Notebooks found: 0" in checked, checked

    # It finds the address for the phone by itself.
    assert "Your phone can use http://100.64.0.7:8630." in checked, checked
    assert "Address: http://100.64.0.7:8630" in home.succeed("reorgz pair")

    # A phone brings the notes over the network with its own key, and the server sees them.
    machine.succeed("install -m 600 ${phone.snakeOilPrivateKey} /tmp/phone")
    ssh = "ssh -i /tmp/phone -o IdentitiesOnly=yes -o BatchMode=yes -o StrictHostKeyChecking=accept-new"
    machine.succeed(f"cd /tmp/notes && GIT_SSH_COMMAND='{ssh}' git push -q git@home:notes.git main")
    checked = home.fail("reorgz check")
    # It can be 2 already, with Thoughty's Brain.
    assert "Notebooks found: 1" in checked or "Notebooks found: 2" in checked, checked
    # The key opens nothing but Git, and other keys open nothing.
    machine.fail(f"{ssh} git@home id")
    machine.fail(f"{ssh} git@home")
    machine.fail("ssh -i /var/lib/reorgz-secrets/ssh-key -o IdentitiesOnly=yes -o BatchMode=yes -o StrictHostKeyChecking=accept-new git@home git-upload-pack notes.git")
    # Pairing lets a new phone in without a rebuild, and only for Git.
    machine.succeed("ssh-keygen -q -t ecdsa -N \"\" -f /tmp/paired")
    token = home.succeed("cat /var/lib/reorgz-secrets/token").strip()
    pair = f"jq -n --arg key \"$(cat /tmp/paired.pub)\" '{{key: $key}}' | curl -sf -H 'Authorization: Bearer {token}' -H 'Content-Type: application/json' --data-binary @- http://home:8630/v1/git"
    machine.wait_until_succeeds("curl -s http://home:8630/v1/state", timeout=60)
    place = json.loads(machine.succeed(pair))
    assert place == {"address": "git@home:notes.git", "branch": "main", "ready": True}, place
    paired = ssh.replace("/tmp/phone", "/tmp/paired")
    machine.succeed(f"GIT_SSH_COMMAND='{paired}' git ls-remote {place['address']} | grep main")
    machine.fail(f"{paired} git@home id")
    # Another start keeps the notes.
    home.succeed("systemctl restart reorgz-git.service reorgz-secrets.service reorgz-keys.service reorgz.service")
    machine.succeed(f"GIT_SSH_COMMAND='{paired}' git ls-remote {place['address']} | grep main")
    # The server adds Thoughty's Brain to the notes by itself, soon after it starts.
    home.wait_until_succeeds("git -c safe.directory=* --git-dir /srv/git/notes.git show main:thoughtys-brain.org", timeout=60)
    assert "Notebooks found: 2" in home.fail("reorgz check")
    print(machine.succeed("systemd-analyze security reorgz.service --no-pager | tail -1"))
  '';
}
