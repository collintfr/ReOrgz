# Runs Thoughty as a service on NixOS. See docs/SERVER.md.
packages:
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
  };
  secret = name: lib.optionalAttrs (secrets ? ${name});
  at = name: "/run/credentials/reorgz.service/${name}";
  settings = toml.generate "reorgz.toml" ({
    inherit (cfg) listen thoughty;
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
in
{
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
