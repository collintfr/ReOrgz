{
  description = "ReOrgz: an org app for Android and Linux";

  # The links use git+https and channel archives because some build machines
  # can't reach the GitHub API that "github:" links need.
  inputs = {
    nixpkgs.url = "https://channels.nixos.org/nixos-unstable/nixexprs.tar.xz";
    systems.url = "git+https://github.com/nix-systems/default?shallow=1";
    flake-utils = {
      url = "git+https://github.com/numtide/flake-utils?shallow=1";
      inputs.systems.follows = "systems";
    };
    devshell = {
      url = "git+https://github.com/numtide/devshell?shallow=1";
      inputs.nixpkgs.follows = "nixpkgs";
    };
    android-nixpkgs = {
      url = "git+https://github.com/tadfisher/android-nixpkgs?shallow=1";
      inputs.nixpkgs.follows = "nixpkgs";
      inputs.flake-utils.follows = "flake-utils";
      inputs.devshell.follows = "devshell";
    };
    # The Rust compiler from nixpkgs can't build for Android.
    rust-overlay = {
      url = "git+https://github.com/oxalica/rust-overlay?shallow=1";
      inputs.nixpkgs.follows = "nixpkgs";
    };
  };

  outputs = { self, nixpkgs, flake-utils, android-nixpkgs, rust-overlay, ... }:
    # The server that runs Thoughty. See docs/SERVER.md.
    flake-utils.lib.eachSystem [ "x86_64-linux" "aarch64-linux" ] (system:
      let
        pkgs = import nixpkgs { inherit system; overlays = [ rust-overlay.overlays.default ]; };
      in
      {
        packages = {
          server = pkgs.callPackage ./nix/server.nix { rust = pkgs.rust-bin.stable.latest.minimal; };
          # On a Linux without NixOS, install this add-on in your own Thunderbird.
          thunderbird-addon = self.legacyPackages.${system}.mail.addon;
        } // nixpkgs.lib.optionalAttrs (system == "x86_64-linux") {
          # The desktop app. See docs/DESKTOP.md.
          desktop = pkgs.callPackage ./nix/desktop.nix { rust = pkgs.rust-bin.stable.latest.minimal; version = "0.1.0"; };
        };
        legacyPackages.mail = pkgs.callPackage ./nix/thunderbird.nix { };
        checks = {
          server = pkgs.testers.runNixOSTest (import ./nix/test.nix self.nixosModules.default);
          mail = pkgs.testers.runNixOSTest (import ./nix/test-mail.nix self.nixosModules.default);
        } // nixpkgs.lib.optionalAttrs (system == "x86_64-linux") {
          desktop = pkgs.callPackage ./nix/test-desktop.nix { reorgz = self.packages.${system}.desktop; };
        };
      }) // {
      nixosModules.default = import ./nix/module.nix self.packages self.legacyPackages;
    } // flake-utils.lib.eachSystem [ "x86_64-linux" "aarch64-darwin" "x86_64-darwin" ] (system:
      let
        pkgs = import nixpkgs { inherit system; overlays = [ rust-overlay.overlays.default ]; };

        androidSdk = android-nixpkgs.sdk.${system} (sdk: with sdk; [
          cmdline-tools-latest
          platform-tools
          build-tools-36-0-0
          platforms-android-37-0
          ndk-29-0-14206865
        ]);

        androidHome = "${androidSdk}/share/android-sdk";

        # Real servers for the sync tests.
        testTools = [ pkgs.rclone pkgs.syncthing pkgs.git pkgs.openssh ];
        rust = pkgs.rust-bin.stable.latest.default.override { targets = [ "aarch64-linux-android" "x86_64-linux-android" ]; };
        # Emacs checks that org text means the same there. Dovecot is a real mailbox for the server's tests.
        rustTools = [ rust pkgs.stdenv.cc pkgs.perl pkgs.gnumake pkgs.emacs-nox pkgs.git pkgs.openssh pkgs.openssl pkgs.dovecot ];
        buildTools = [ pkgs.jdk21 pkgs.python3 pkgs.cargo-ndk androidSdk ] ++ testTools ++ rustTools;

        rustChecks = ''
          (cd rust && cargo fmt --check && cargo clippy --quiet --all-targets -- -D warnings && cargo test --quiet --release)
        '';

        environment = ''
          export JAVA_HOME=${pkgs.jdk21.home}
        '' + pkgs.lib.optionalString pkgs.stdenv.isLinux ''
          export DESKTOP_LIBRARIES=${pkgs.lib.makeLibraryPath (import ./nix/desktop-libraries.nix pkgs)}
        '' + ''
          export ANDROID_HOME=${androidHome}
          export ANDROID_SDK_ROOT=${androidHome}
        '';

        program = tools: name: text: {
          type = "app";
          program = "${pkgs.writeShellApplication {
            inherit name;
            runtimeInputs = tools;
            inherit text;
          }}/bin/${name}";
          meta.description = "ReOrgz: ${name}";
        };
        commandWith = tools: name: text: program (buildTools ++ tools) name (environment + text);
        command = commandWith [ ];
      in
      {
        devShells.default = pkgs.mkShell {
          packages = buildTools;
          shellHook = environment;
        };

        apps = {
          build = command "build" ''./gradlew :app:assembleDebug "$@"'';
          test = command "test" ''
            ./gradlew check "$@"
            ${rustChecks}
          '';
          # Checks only the Rust code, which takes a few seconds.
          rust = program rustTools "rust" rustChecks;
          # Runs the Rust tests on new random cases, 1,000 for each. Set another number like this: nix run .#fuzz -- 10000
          fuzz = program rustTools "fuzz" ''
            cd rust
            PROPTEST_CASES="''${1:-1000}" cargo test --release
          '';
          # Writes down every library of the desktop app again, with its checksum.
          desktop-libraries = program [ ] "desktop-libraries" ''
            "$(nix build --no-link --print-out-paths .#desktop.mitmCache.updateScript)"
          '';
          # Only GitHub runs this. See docs/RELEASES.md.
          release = commandWith [ pkgs.semantic-release ] "release" ''semantic-release "$@"'';
          setup-key = program [ pkgs.jdk21 pkgs.git pkgs.gh pkgs.openssl ] "setup-key" ''bash scripts/setup_key.sh "$@"'';
          install = command "install" ''
            ./gradlew :app:assembleDebug
            adb "$@" install -r app/build/outputs/apk/debug/app-debug.apk
          '';
        };
      });
}
