# Thunderbird with our own add-on, which the server uses to read email. See rust/server/src/bridge.rs.
{ lib, runCommand, writeTextDir, zip, thunderbird-esr }:
rec {
  addon = runCommand "reorgz-thunderbird.xpi" { nativeBuildInputs = [ zip ]; } ''
    cp -r --no-preserve=mode ${../rust/server/addon} work && cd work
    find . -exec touch -d @315532800 {} +
    TZ=UTC zip -qrX $out manifest.json background.js
  '';
  # Thunderbird starts the server's program for the add-on, and for no other one.
  with-server = server: thunderbird-esr.override (old: {
    nativeMessagingHosts = (old.nativeMessagingHosts or [ ]) ++ [
      (writeTextDir "lib/mozilla/native-messaging-hosts/reorgz.json" (builtins.toJSON {
        name = "reorgz";
        description = "Connects Thunderbird to Thoughty";
        path = lib.getExe server;
        type = "stdio";
        allowed_extensions = [ "thoughty@reorgz" ];
      }))
    ];
    # Nobody watches the hidden screen, so nothing may open there by itself.
    extraPrefs = (old.extraPrefs or "") + ''
      lockPref("app.donation.eoy.version.viewed", 999);
      lockPref("datareporting.policy.dataSubmissionPolicyBypassNotification", true);
      // Drawing a screen that nobody sees costs power. 10 times a second is enough to sign in.
      lockPref("layout.frame_rate", 10);
      lockPref("ui.prefersReducedMotion", 1);
      lockPref("mail.rights.version", 1);
      lockPref("mail.shell.checkDefaultClient", false);
      lockPref("mailnews.start_page.enabled", false);
      // Thunderbird checks only the inbox by itself. Thoughty also searches the other folders.
      lockPref("mail.server.default.check_all_folders_for_new", true);
      // The server has no web browser, so Thunderbird must show the sign-in pages of Microsoft and Google itself.
      lockPref("mailnews.oauth.useExternalBrowser", false);
    '';
    extraPolicies = (old.extraPolicies or { }) // {
      DisableAppUpdate = true;
      DisableTelemetry = true;
      ExtensionSettings = {
        # Nothing else that can read your email.
        "*".installation_mode = "blocked";
        "thoughty@reorgz" = { installation_mode = "force_installed"; install_url = "file://${addon}"; };
      };
    };
  });
}
