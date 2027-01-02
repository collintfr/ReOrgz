# Runs Thoughty as a service on NixOS. See docs/SERVER.md.
packages: tools:
{ config, lib, pkgs, ... }:
let
  cfg = config.services.reorgz;
  toml = pkgs.formats.toml { };
  # The server makes these two secrets itself, unless the settings name a file. Only root can read them.
  own = "/var/lib/reorgz-secrets";
  makesToken = cfg.tokenFile == null;
  makesKey = cfg.git.sshKeyFile == null && cfg.git.passwordFile == null && builtins.match "(https?://|file://|/).*" cfg.git.url == null;
  # systemd copies each secret to this folder, which only the service can read.
  secrets = lib.filterAttrs (_: file: file != null) {
    token = if makesToken then "${own}/token" else cfg.tokenFile;
    model-key = cfg.modelKeyFile;
    ssh-key = if makesKey then "${own}/ssh-key" else cfg.git.sshKeyFile;
    git-password = cfg.git.passwordFile;
  } // lib.mapAttrs' (name: account: lib.nameValuePair "mail-${name}" account.passwordFile)
    (lib.filterAttrs (_: account: account.passwordFile != null) cfg.mail);
  mail = lib.mapAttrs (name: account:
    lib.filterAttrs (_: value: value != null) (removeAttrs account [ "passwordFile" ])
      // secret "mail-${name}" { passwordFile = at "mail-${name}"; }) cfg.mail;
  secret = name: lib.optionalAttrs (secrets ? ${name});
  at = name: "/run/credentials/reorgz.service/${name}";
  settings = toml.generate "reorgz.toml" ({
    inherit (cfg) listen thoughty;
    inherit mail;
    # The user signs in to these from the app, and the server reads every account that they have.
    programs = lib.optionalAttrs cfg.protonBridge.enable {
      proton = {
        questions = "/run/reorgz-bridge/proton";
        accounts = "/run/reorgz-bridge/proton-accounts";
        progress = "/run/reorgz-bridge/proton-progress";
        certificate = "/run/reorgz-bridge/proton-certificate";
      };
    } // lib.optionalAttrs cfg.thunderbird.enable {
      thunderbird = { screen = "/run/reorgz-mail/screen"; socket = "/run/reorgz-bridge/reorgz-thunderbird"; };
    };
    novnc = "${pkgs.novnc}/share/webapps/novnc";
    data = "/var/lib/reorgz";
    tokenFile = at "token";
    git = { inherit (cfg.git) url branch; }
      // lib.optionalAttrs (cfg.git.user != null) { inherit (cfg.git) user; }
      // secret "ssh-key" { sshKeyFile = at "ssh-key"; }
      // secret "git-password" { passwordFile = at "git-password"; };
  } // lib.optionalAttrs cfg.git.host {
    phoneGit = {
      address = let port = lib.head (config.services.openssh.ports ++ [ 22 ]); in
        if port == 22 then "git@HOST:notes.git" else "ssh://git@HOST:${toString port}/srv/git/notes.git";
      keys = "/var/lib/reorgz/phone-keys";
      accepted = "/run/reorgz-keys/git";
    };
  } // secret "model-key" { modelKeyFile = at "model-key"; });
  secretFile = lib.types.pathWith { inStore = false; absolute = true; };
  outside = "Keep this file outside the Nix store, which everyone on the machine can read.";
  file = about: lib.mkOption {
    type = lib.types.nullOr secretFile;
    default = null;
    description = "${about} ${outside}";
  };
  maybe = type: description: lib.mkOption { type = lib.types.nullOr type; default = null; inherit description; };
in
{
  imports = [ (import ./mail.nix tools) ./git.nix ];

  options.services.reorgz = {
    enable = lib.mkEnableOption "Thoughty, the agent of ReOrgz";
    package = lib.mkOption {
      type = lib.types.package;
      default = packages.${pkgs.stdenv.hostPlatform.system}.server;
      defaultText = lib.literalMD "the server from this flake";
      description = "The server to run.";
    };
    listen = lib.mkOption {
      type = lib.types.str;
      default = "127.0.0.1:8630";
      example = "100.64.0.1:8630";
      description = "The address and port where the app connects. Use the machine's address in your private network, or 0.0.0.0 with a firewall that opens the port only there. Traffic isn't encrypted, so never let the open internet reach it.";
    };
    tokenFile = file "A file with the token that the app uses to sign in, at least 24 characters long. Without one, the server makes its own token.";
    modelKeyFile = file "A file with the key for the model's service, if it needs one.";
    git = {
      url = lib.mkOption {
        type = lib.types.str;
        example = "git@example.com:me/notes.git";
        description = "The repository that holds your notes. The app syncs with the same one.";
      };
      branch = lib.mkOption {
        type = lib.types.str;
        default = "main";
        description = "The branch that holds your notes.";
      };
      sshKeyFile = file "A file with the private SSH key for the repository. Without one, the server makes its own key, and `sudo reorgz check` shows the public part.";
      user = lib.mkOption {
        type = lib.types.nullOr lib.types.str;
        default = null;
        description = "The user name for a repository whose address starts with https.";
      };
      passwordFile = file "A file with the password or token for a repository whose address starts with https.";
    };
    mail = lib.mkOption {
      type = lib.types.attrsOf (lib.types.submodule {
        options = {
          kind = lib.mkOption {
            type = lib.types.enum [ "thunderbird" "proton" "imap" ];
            description = "Where the server reads this account: in Thunderbird, in Proton Mail Bridge, or from another IMAP server. This module runs the first two.";
          };
          address = lib.mkOption {
            type = lib.types.str;
            example = "me@example.com";
            description = "Your own email address.";
          };
          passwordFile = file "A file with the IMAP password. Only an IMAP account needs one.";
          socket = maybe lib.types.str "The socket file of a Thunderbird that you run yourself. Without one, this module runs Thunderbird.";
          host = maybe lib.types.str "The IMAP server. Without one, it is this machine.";
          port = maybe lib.types.port "The port of the IMAP server. Without one, it is 1143.";
          certificateFile = maybe lib.types.path "The certificate of an IMAP server that made its own. Every other certificate must be valid.";
          user = maybe lib.types.str "The name to sign in with, if it isn't the address.";
        };
      });
      default = { };
      example = { Proton = { kind = "proton"; address = "me@example.com"; }; };
      description = "Your email accounts, each with a name. Thoughty can save drafts there, and marks or moves email only when you approve it. It can't send or delete email. It also reads each account that you sign in to from the app.";
    };
    thoughty = lib.mkOption {
      type = lib.types.submodule {
        freeformType = toml.type;
        options = {
          url = lib.mkOption {
            type = lib.types.str;
            default = "http://127.0.0.1:11434/v1";
            description = "The address of the model's service.";
          };
          model = lib.mkOption {
            type = lib.types.str;
            description = "The name of the model. Choose one that can use tools.";
          };
        };
      };
      default = { };
      example = { model = "qwen3:32b"; contextTokens = 65536; };
      description = "What sets up the model. You change how Thoughty works in the app. docs/SERVER.md lists all settings.";
    };
  };

  config = lib.mkIf cfg.enable {
    assertions = lib.concatLists (lib.mapAttrsToList (name: account: [
      {
        assertion = builtins.match "[A-Za-z0-9_-]+" name != null;
        message = "services.reorgz.mail: the name \"${name}\" can hold only letters, digits, - and _.";
      }
      {
        assertion = (account.kind == "imap") == (account.passwordFile != null);
        message = "services.reorgz.mail.${name}: an IMAP account needs a passwordFile, and no other kind has one.";
      }
    ]) cfg.mail);
    # `sudo reorgz check` tries the settings, and `sudo reorgz pair` connects the app.
    environment.systemPackages = [
      (pkgs.writeShellScriptBin "reorgz" ''
        case "''${1-}" in
          check | pair) ;;
          *) echo "Use: sudo reorgz check, or: sudo reorgz pair" >&2; exit 2 ;;
        esac
        ${lib.optionalString cfg.git.host ''
          if [ "$1" = check ]; then
            echo "This machine keeps your notes. A phone that you pair syncs with it by itself."
            echo
          fi
        ''}
        ${lib.optionalString (makesKey && !cfg.git.host) ''
          if [ "$1" = check ] && [ -r ${own}/ssh-key.pub ]; then
            echo "Your server's key. Add it to your Git server, with write access:"
            echo
            cat ${own}/ssh-key.pub
            echo
          fi
        ''}
        exec ${lib.getExe cfg.package} "$1" ${settings} "''${@:2}"
      '')
    ];
    systemd.services.reorgz-secrets = lib.mkIf (makesToken || makesKey) {
      description = "Make the secrets of ReOrgz once";
      path = [ pkgs.openssl pkgs.openssh ];
      # A new name first, so that a sudden stop can't leave half a secret.
      script = ''
        cd ${own}
      '' + lib.optionalString makesToken ''
        if [ ! -s token ]; then
          openssl rand -hex 32 > token.new
          mv token.new token
        fi
      '' + lib.optionalString makesKey ''
        if [ ! -s ssh-key ]; then
          rm -f new new.pub
          ssh-keygen -q -t ed25519 -N "" -C reorgz-server -f new
          mv new.pub ssh-key.pub
          mv new ssh-key
        fi
      '';
      serviceConfig = {
        Type = "oneshot";
        RemainAfterExit = true;
        StateDirectory = "reorgz-secrets";
        StateDirectoryMode = "0700";
        UMask = "0077";
        PrivateNetwork = true;
        PrivateTmp = true;
        ProtectHome = true;
        ProtectSystem = "strict";
        NoNewPrivileges = true;
      };
    };
    systemd.services.reorgz = {
      description = "Thoughty, the agent of ReOrgz";
      requires = lib.optional (makesToken || makesKey) "reorgz-secrets.service";
      wantedBy = [ "multi-user.target" ];
      wants = [ "network-online.target" ];
      after = [ "network-online.target" ] ++ lib.optional (makesToken || makesKey) "reorgz-secrets.service";
      serviceConfig = {
        ExecStart = "${lib.getExe cfg.package} run ${settings}";
        LoadCredential = lib.mapAttrsToList (name: file: "${name}:${file}") secrets;
        Restart = "on-failure";
        RestartSec = 10;
        DynamicUser = true;
        StateDirectory = "reorgz";
        StateDirectoryMode = "0700";
        UMask = "0077";
        CapabilityBoundingSet = "";
        LockPersonality = true;
        MemoryDenyWriteExecute = true;
        NoNewPrivileges = true;
        PrivateDevices = true;
        ProtectClock = true;
        ProtectControlGroups = true;
        ProtectHome = true;
        ProtectHostname = true;
        ProtectKernelLogs = true;
        ProtectKernelModules = true;
        ProtectKernelTunables = true;
        ProtectProc = "invisible";
        ProtectSystem = "strict";
        RestrictAddressFamilies = [ "AF_INET" "AF_INET6" "AF_UNIX" ];
        RestrictNamespaces = true;
        RestrictRealtime = true;
        RestrictSUIDSGID = true;
        SystemCallArchitectures = "native";
        SystemCallFilter = [ "@system-service" "~@privileged" ];
      };
      # The address of a private network can appear late, so keep trying.
      startLimitIntervalSec = 0;
    };
  };
}
