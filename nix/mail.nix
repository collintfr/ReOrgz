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
    export PATH=${lib.makeBinPath [ pkgs.pass pkgs.gnupg pkgs.coreutils pkgs.findutils pkgs.gnugrep pkgs.diffutils ]}
    if [ ! -e "$PASSWORD_STORE_DIR/.gpg-id" ]; then
      install -d -m 700 "$GNUPGHOME"
      gpg --batch --quiet --passphrase "" --quick-generate-key ${user} default default never
      pass init ${user}
    fi
  '';
  proton = lib.getExe pkgs.protonmail-bridge;
  accounts = "/run/reorgz-bridge/proton-accounts";
  progress = "/run/reorgz-bridge/proton-progress";
  certificate = "/run/reorgz-bridge/proton-certificate";
  proton-cli = pkgs.writeShellScript "proton-cli" ''
    ${protonStore}
    # A long line must not wrap, because the page in the app reads whole lines.
    ${pkgs.coreutils}/bin/stty cols 500
    export TERM=dumb
    # Its log would come between the questions.
    exec ${proton} --log-level panic --cli 2>/dev/null
  '';
in
{
  options.services.reorgz = {
    thunderbird.enable = lib.mkOption {
      type = lib.types.bool;
      default = lib.any (account: account.kind == "thunderbird" && account.socket == null) (lib.attrValues cfg.mail);
      defaultText = lib.literalMD "true if an account in `services.reorgz.mail` uses Thunderbird";
      description = "Whether to run Thunderbird on a hidden screen. You sign in to your accounts there once.";
    };
    protonBridge.enable = lib.mkOption {
      type = lib.types.bool;
      default = lib.any (account: account.kind == "proton") (lib.attrValues cfg.mail);
      defaultText = lib.literalMD "true if an account in `services.reorgz.mail` uses Proton";
      description = "Whether to run Proton Mail Bridge without a screen. You sign in to it once.";
    };
  };

  config = lib.mkMerge [
    (lib.mkIf (cfg.enable && (cfg.thunderbird.enable || cfg.protonBridge.enable)) {
      users.users.${user} = { isSystemUser = true; group = user; inherit home; };
      users.groups.${user} = { };
      # Both programs meet the server in this folder. The group also opens the hidden screen, which the server
      # shows in the app while you sign in.
      users.groups.reorgz-bridge = { };
      systemd.tmpfiles.settings.reorgz-bridge."/run/reorgz-bridge".d = { inherit user; group = "reorgz-bridge"; mode = "2750"; };
      systemd.services.reorgz.serviceConfig.SupplementaryGroups = [ "reorgz-bridge" user ];
    })

    (lib.mkIf (cfg.enable && cfg.thunderbird.enable) {
      systemd.services.reorgz-thunderbird = {
        description = "Thunderbird on a hidden screen, for Thoughty";
        wantedBy = [ "multi-user.target" ];
        wants = [ "network-online.target" ];
        after = [ "network-online.target" ];
        environment = { HOME = home; REORGZ_THUNDERBIRD = "/run/reorgz-bridge/reorgz-thunderbird"; DISPLAY = ":77"; FONTCONFIG_FILE = fonts; MOZ_ENABLE_WAYLAND = "0"; };
        path = [ pkgs.tigervnc pkgs.openbox pkgs.xauth pkgs.openssl ];
        # Only members of the group can open the screen: the server, and who you add for SSH. It has no port. The programs share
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
        # Bridge makes a password for other programs, and the server needs it. So ask Bridge about its accounts, and
        # give the server what it says. It may need a while to open them. With 5 accounts or fewer, each answer comes
        # after its own list. Bridge also made its own certificate, and the server trusts only that one. NixOS updates Bridge, so it must not update itself.
        preStart = ''
          ${protonStore}
          umask 027
          rm -f ${accounts} ${progress} ${certificate} "$HOME/proton-password"
          install -d -m 700 "$HOME/certificate"
          for wait in 5 15 30; do
            (sleep "$wait"; echo change imap-security; echo no; echo cert export; echo "$HOME/certificate"; echo updates autoupdates disable; echo yes; for n in 0 1 2 3 4; do echo list; echo "info $n"; done; echo exit) \
              | timeout 60 ${proton} --log-level panic --cli 2>/dev/null > ${accounts}.new || true
            if ! grep -q '(locked' ${accounts}.new; then break; fi
          done
          # The server talks to Bridge only with encryption from the start. Bridge asks about the setting that it doesn't have now.
          if grep -q 'IMAP setting to "SSL"' ${accounts}.new; then
            (sleep 5; echo change imap-security; echo yes; echo exit) | timeout 60 ${proton} --log-level panic --cli >/dev/null 2>&1 || true
          fi
          # Bridge writes its key there too. Only the certificate leaves the folder.
          rm -f "$HOME/certificate/key.pem"
          install -m 640 "$HOME/certificate/cert.pem" ${certificate} || echo "Bridge gave no certificate, so the server can't read its email"
          mv ${accounts}.new ${accounts}
        '';
        script = ''
          ${protonStore}
          # The app shows how far the download is. Only the log of Bridge tells, and only the server can read this copy.
          umask 027
          touch "$HOME/started"
          while sleep 3; do
            find "$HOME/.local/share/protonmail/bridge-v3/logs" -name '*.log' -newer "$HOME/started" -exec grep -h 'event="Sync' {} + 2>/dev/null \
              | sort | tail -n 100 > ${progress}.new || true
            if cmp -s ${progress}.new ${progress}; then rm ${progress}.new; else mv ${progress}.new ${progress}; fi
          done &
          exec ${proton} --noninteractive
        '';
        serviceConfig = safe // {
          SupplementaryGroups = [ "reorgz-bridge" ];
          ReadWritePaths = [ "/run/reorgz-bridge" ];
          # Asking about the accounts can take several tries.
          TimeoutStartSec = 300;
        };
      };

      # The app opens this to sign in. Only one Bridge can run at a time, so the other one waits.
      systemd.sockets.reorgz-proton-sign-in = {
        wantedBy = [ "sockets.target" ];
        after = [ "systemd-tmpfiles-setup.service" ];
        socketConfig = {
          ListenStream = "/run/reorgz-bridge/proton";
          SocketGroup = "reorgz-bridge";
          SocketMode = "0660";
          Accept = true;
          MaxConnections = 1;
        };
      };
      systemd.services."reorgz-proton-sign-in@" = {
        description = "Sign in to Proton Mail Bridge";
        serviceConfig = safe // {
          Restart = "no";
          RuntimeMaxSec = 900;
          ReadWritePaths = [ "/run/reorgz-bridge" ];
          StandardInput = "socket";
          StandardOutput = "socket";
          StandardError = "journal";
          ExecStartPre = [ "+${pkgs.systemd}/bin/systemctl stop reorgz-proton.service" "${pkgs.coreutils}/bin/rm -f ${accounts}" ];
          ExecStart = "${lib.getExe pkgs.socat} - EXEC:${proton-cli},pty,setsid,ctty,echo=0";
          ExecStopPost = "+${pkgs.systemd}/bin/systemctl start --no-block reorgz-proton.service";
        };
      };
    })
  ];
}
