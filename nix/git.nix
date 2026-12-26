# Keeps the notes repository on this machine, so the user needs no other Git server. See docs/SERVER.md.
{ config, lib, pkgs, ... }:
let
  cfg = config.services.reorgz;
  home = "/srv/git";
  repository = "${home}/notes.git";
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
      description = "The public SSH keys that may read and change the notes. The app shows its key in its Git settings.";
    };
  };

  config = lib.mkIf (cfg.enable && cfg.git.host) {
    assertions = [{
      assertion = config.services.openssh.enable;
      message = "services.reorgz.git.host needs SSH. Add: services.openssh.enable = true;";
    }];
    services.reorgz.git.url = lib.mkDefault "ssh://git@localhost:${toString (lib.head (config.services.openssh.ports ++ [ 22 ]))}${repository}";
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
    # The server's own key is made on this machine, so it can't be in the settings. See nix/module.nix.
    services.openssh.authorizedKeysFiles = [ "/run/reorgz-keys/%u" ];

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
    systemd.services.reorgz = { requires = [ "reorgz-git.service" ]; after = [ "reorgz-git.service" "sshd.service" ]; };
  };
}
