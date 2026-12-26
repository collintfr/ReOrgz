# Runs Thoughty as a service on NixOS. See docs/SERVER.md.
packages: tools:
{ config, lib, pkgs, ... }:
let
  cfg = config.services.reorgz;
  toml = pkgs.formats.toml { };
  # systemd copies each secret to this folder, which only the service can read.
  secrets = lib.filterAttrs (_: file: file != null) {
    token = cfg.tokenFile;
    model-key = cfg.modelKeyFile;
    ssh-key = cfg.git.sshKeyFile;
    git-password = cfg.git.passwordFile;
  } // lib.mapAttrs' (name: account: lib.nameValuePair "mail-${name}" account.passwordFile)
    (lib.filterAttrs (_: account: account.passwordFile != null) cfg.mail);
  mail = lib.mapAttrs (name: account:
    lib.filterAttrs (_: value: value != null) (removeAttrs account [ "passwordFile" ])
      // lib.optionalAttrs (account.kind == "proton") { kind = "imap"; passwordFile = "/run/reorgz-bridge/proton-password"; }
      // secret "mail-${name}" { passwordFile = at "mail-${name}"; }) cfg.mail;
  secret = name: lib.optionalAttrs (secrets ? ${name});
  at = name: "/run/credentials/reorgz.service/${name}";
  settings = toml.generate "reorgz.toml" ({
    inherit (cfg) listen thoughty;
    inherit mail;
    # The app shows these to sign in.
    signIn = lib.concatMapAttrs (name: account: {
      proton = { ${name}.text = "/run/reorgz-bridge/proton"; };
      thunderbird = lib.optionalAttrs (account.socket == null) { ${name}.screen = "/run/reorgz-mail/screen"; };
    }.${account.kind} or { }) cfg.mail;
    novnc = "${pkgs.novnc}/share/webapps/novnc";
    data = "/var/lib/reorgz";
    tokenFile = at "token";
    git = { inherit (cfg.git) url branch; }
      // lib.optionalAttrs (cfg.git.user != null) { inherit (cfg.git) user; }
      // secret "ssh-key" { sshKeyFile = at "ssh-key"; }
      // secret "git-password" { passwordFile = at "git-password"; };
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
  imports = [ (import ./mail.nix tools) ];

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
      description = "The address and port where the app connects. Use the machine's address in your private network. Traffic isn't encrypted, so never use an address on the open internet.";
    };
    tokenFile = lib.mkOption {
      type = secretFile;
      description = "A file with the token that the app uses to sign in, at least 24 characters long. ${outside}";
    };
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
      sshKeyFile = file "A file with the private SSH key for the repository.";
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
          user = maybe lib.types.str "The name to sign in with, if it isn't the address.";
        };
      });
      default = { };
      example = { Proton = { kind = "proton"; address = "me@example.com"; }; };
      description = "The email accounts that Thoughty may read, each with a name. It can save drafts there, but it can't send, move or delete email.";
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
      example = { model = "qwen3:32b"; contextTokens = 65536; hiddenNotebooks = [ "diary.org" ]; };
      description = "Thoughty's settings. docs/SERVER.md lists them all.";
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
        exec ${lib.getExe cfg.package} "$1" ${settings} "''${@:2}"
      '')
    ];
    systemd.services.reorgz = {
      description = "Thoughty, the agent of ReOrgz";
      wantedBy = [ "multi-user.target" ];
      wants = [ "network-online.target" ];
      after = [ "network-online.target" ];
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
