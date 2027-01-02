# Keeps the notes repository on this machine, so the user needs no other Git server. See docs/SERVER.md.
{ config, lib, pkgs, ... }:
let
  cfg = config.services.reorgz;
  home = "/srv/git";
  repository = "${home}/notes.git";
  port = lib.head (config.services.openssh.ports ++ [ 22 ]);
  # The server writes the phones' keys here. systemd keeps the folder of a DynamicUser under "private".
  phones = "/var/lib/private/reorgz/phone-keys";
  accepted = "/run/reorgz-keys/git";
in
{
  options.services.reorgz.git = {
    host = lib.mkOption {
      type = lib.types.bool;
      default = false;
      description = "Whether to keep the notes repository on this machine. The app reaches it over SSH, at `git@this-machine:notes.git`.";
    };
    phoneKeys = lib.mkOption {
      type = lib.types.listOf lib.types.singleLineStr;
      default = [ ];
      example = [ "ssh-ed25519 AAAA... phone" ];
      description = "More public SSH keys that may read and change the notes. A phone that you pair needs none here.";
    };
  };

  config = lib.mkIf (cfg.enable && cfg.git.host) {
    assertions = [{
      assertion = config.services.openssh.enable;
      message = "services.reorgz.git.host needs SSH. Add: services.openssh.enable = true;";
    }];
    services.reorgz.git.url = lib.mkDefault "ssh://git@localhost:${toString port}${repository}";
    users.groups.git = { };
    users.users.git = {
      isSystemUser = true;
      group = "git";
      inherit home;
      createHome = true;
      # These keys open only Git: no terminal and no way to other machines.
      shell = "${pkgs.git}/bin/git-shell";
      openssh.authorizedKeys.keys = map (key: "restrict ${key}") cfg.git.phoneKeys;
    };
    # The server's own key and the keys of paired phones are made later, so they can't be in the settings.
    services.openssh.authorizedKeysFiles = [ "/run/reorgz-keys/%u" ];

    # Only root may write what SSH trusts. This copies one plain key per line and nothing else, and those keys open only Git.
    systemd.services.reorgz-keys = {
      description = "Let the server and the paired phones reach the notes";
      wantedBy = [ "multi-user.target" ];
      after = [ "reorgz-secrets.service" ];
      wants = [ "reorgz-secrets.service" ];
      path = [ pkgs.gnugrep pkgs.gnused ];
      script = ''
        new=${accepted}.new
        : > "$new"
        for file in /var/lib/reorgz-secrets/ssh-key.pub ${phones}; do
          if [ -f "$file" ]; then
            sed -E 's/^([^ ]+ [^ ]+) .*$/\1/' "$file" | grep -E '^(ssh-ed25519|ecdsa-sha2-nistp256) [A-Za-z0-9+/]+=*$' | sed 's/^/restrict /' >> "$new" || true
          fi
        done
        chmod 644 "$new"
        mv "$new" ${accepted}
      '';
      startLimitIntervalSec = 0;
      serviceConfig = {
        Type = "oneshot";
        TimeoutStartSec = 20;
        RuntimeDirectory = "reorgz-keys";
        RuntimeDirectoryPreserve = true;
        NoNewPrivileges = true;
        PrivateNetwork = true;
        PrivateTmp = true;
        ProtectHome = true;
        ProtectSystem = "strict";
      };
    };
    systemd.paths.reorgz-keys = { wantedBy = [ "multi-user.target" ]; pathConfig.PathChanged = phones; };

    systemd.services.reorgz-git = {
      description = "Make the notes repository once";
      wantedBy = [ "multi-user.target" ];
      path = [ pkgs.git ];
      # A new name first, so that a sudden stop can't leave half a repository.
      script = ''
        if [ ! -e ${repository} ]; then
          rm -rf ${repository}.new
          git init --quiet --bare --initial-branch=${lib.escapeShellArg cfg.git.branch} ${repository}.new
          mv ${repository}.new ${repository}
        fi
        # Refuse broken or harmful files from a device.
        git -C ${repository} config receive.fsckObjects true
      '';
      serviceConfig = {
        Type = "oneshot";
        RemainAfterExit = true;
        User = "git";
        UMask = "0077";
        NoNewPrivileges = true;
        PrivateNetwork = true;
        PrivateTmp = true;
        ProtectHome = true;
        ProtectSystem = "strict";
        ReadWritePaths = [ home ];
      };
    };
    systemd.services.reorgz = { requires = [ "reorgz-git.service" ]; wants = [ "reorgz-keys.service" ]; after = [ "reorgz-git.service" "reorgz-keys.service" "sshd.service" ]; };
  };
}
