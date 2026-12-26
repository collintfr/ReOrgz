# Runs Thunderbird and Proton Mail Bridge on a server without a screen. See docs/SERVER.md.
tools:
{ config, lib, pkgs, ... }:
let
  cfg = config.services.reorgz;
  mail = tools.${pkgs.stdenv.hostPlatform.system}.mail;
  user = "reorgz-mail";
  home = "/var/lib/${user}";
  # A server has no fonts of its own.
  fonts = pkgs.makeFontsConf { fontDirectories = [ pkgs.dejavu_fonts pkgs.noto-fonts-cjk-sans pkgs.noto-fonts-color-emoji ]; };
  safe = {
    User = user;
    Group = user;
    UMask = "0077";
    Restart = "always";
    RestartSec = 10;
    NoNewPrivileges = true;
    PrivateDevices = true;
    PrivateTmp = true;
    ProtectControlGroups = true;
    ProtectHome = true;
    ProtectKernelModules = true;
    ProtectKernelTunables = true;
    ProtectSystem = "strict";
    StateDirectory = user;
    StateDirectoryMode = "0700";
  };
  # Proton Mail Bridge keeps its own keys in this password store. Nobody can type a password when the
  # server starts, so the store has none. Only this user and root can read it.
  protonStore = ''
    export HOME=${home} GNUPGHOME=${home}/gnupg PASSWORD_STORE_DIR=${home}/pass
    export PATH=${lib.makeBinPath [ pkgs.pass pkgs.gnupg pkgs.coreutils ]}
    if [ ! -e "$PASSWORD_STORE_DIR/.gpg-id" ]; then
      install -d -m 700 "$GNUPGHOME"
      gpg --batch --quiet --passphrase "" --quick-generate-key ${user} default default never
      pass init ${user}
    fi
  '';
  proton = lib.getExe pkgs.protonmail-bridge;
in
{
  options.services.reorgz = {
    thunderbird.enable = lib.mkOption {
      type = lib.types.bool;
      default = lib.any (account: account.kind == "thunderbird" && account.socket == null) (lib.attrValues cfg.mail);
      defaultText = lib.literalMD "true if an account in `services.reorgz.mail` uses Thunderbird";
      description = "Whether to run Thunderbird on a hidden screen. You sign in to your accounts there once.";
    };
    protonBridge.enable = lib.mkEnableOption "Proton Mail Bridge without a screen. Sign in once with `sudo reorgz proton`";
  };

  config = lib.mkMerge [
    (lib.mkIf (cfg.enable && (cfg.thunderbird.enable || cfg.protonBridge.enable)) {
      users.users.${user} = { isSystemUser = true; group = user; inherit home; };
      users.groups.${user} = { };
    })

    (lib.mkIf (cfg.enable && cfg.thunderbird.enable) {
      # The server reaches Thunderbird through a socket in this folder. It can't open the screen.
      users.groups.reorgz-bridge = { };
      systemd.tmpfiles.settings.reorgz-bridge."/run/reorgz-bridge".d = { inherit user; group = "reorgz-bridge"; mode = "2750"; };
      systemd.services.reorgz.serviceConfig.SupplementaryGroups = [ "reorgz-bridge" ];
      systemd.services.reorgz-thunderbird = {
        description = "Thunderbird on a hidden screen, for Thoughty";
        wantedBy = [ "multi-user.target" ];
        wants = [ "network-online.target" ];
        after = [ "network-online.target" ];
        environment = { HOME = home; REORGZ_THUNDERBIRD = "/run/reorgz-bridge/reorgz-thunderbird"; DISPLAY = ":77"; FONTCONFIG_FILE = fonts; MOZ_ENABLE_WAYLAND = "0"; };
        path = [ pkgs.tigervnc pkgs.openbox pkgs.xauth pkgs.openssl ];
        # Only members of the group can open the screen, through SSH. It has no port. The programs share
        # one service, so if Thunderbird stops, all of them start again.
        script = ''
          export XAUTHORITY=/tmp/xauthority
          xauth -q add :77 . "$(openssl rand -hex 16)" 2>/dev/null
          Xvnc :77 -auth "$XAUTHORITY" -nolisten tcp -nolisten local -geometry 1280x900 -SecurityTypes None \
            -rfbport -1 -rfbunixpath /run/${user}/screen -rfbunixmode 432 &
          for _ in $(seq 100); do [ -S /tmp/.X11-unix/X77 ] && break; sleep 0.1; done
          openbox &
          exec ${lib.getExe (mail.with-server cfg.package)}
        '';
        serviceConfig = safe // {
          RuntimeDirectory = user;
          RuntimeDirectoryMode = "0750";
          SupplementaryGroups = [ "reorgz-bridge" ];
          ReadWritePaths = [ "/run/reorgz-bridge" ];
        };
      };
    })

    (lib.mkIf (cfg.enable && cfg.protonBridge.enable) {
      systemd.services.reorgz-proton = {
        description = "Proton Mail Bridge, for Thoughty";
        wantedBy = [ "multi-user.target" ];
        wants = [ "network-online.target" ];
        after = [ "network-online.target" ];
        script = ''
          ${protonStore}
          exec ${proton} --noninteractive
        '';
        serviceConfig = safe;
      };
      services.reorgz.protonSignIn = pkgs.writeShellScript "reorgz-proton" ''
        # Only one Bridge can run at a time.
        systemctl stop reorgz-proton.service
        trap 'systemctl start reorgz-proton.service' EXIT
        ${pkgs.util-linux}/bin/runuser -u ${user} -- ${pkgs.writeShellScript "proton" ''
          cd ${home}
          ${protonStore}
          exec ${proton} --cli
        ''}
      '';
    })
  ];
}
