{
  description = "ReOrgz: an org app for Android";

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
  };

  outputs = { nixpkgs, flake-utils, android-nixpkgs, ... }:
    flake-utils.lib.eachSystem [ "x86_64-linux" "aarch64-darwin" "x86_64-darwin" ] (system:
      let
        pkgs = import nixpkgs { inherit system; };

        androidSdk = android-nixpkgs.sdk.${system} (sdk: with sdk; [
          cmdline-tools-latest
          platform-tools
          build-tools-36-0-0
          platforms-android-37-0
        ]);

        androidHome = "${androidSdk}/share/android-sdk";

        # Real servers and Emacs, which the tests compare against.
        testTools = [ pkgs.emacs-nox pkgs.rclone pkgs.syncthing pkgs.git pkgs.openssh ];
        # The Rust org library, and the compiler for the Kotlin copy that it is compared with.
        rustTools = [ pkgs.cargo pkgs.rustc pkgs.clippy pkgs.rustfmt pkgs.cargo-fuzz pkgs.stdenv.cc pkgs.kotlin pkgs.jdk21 ];
        buildTools = [ pkgs.jdk21 pkgs.python3 androidSdk ] ++ testTools ++ rustTools;

        rustChecks = ''
          (cd rust && cargo fmt --check && cargo clippy --quiet --all-targets -- -D warnings && cargo test --quiet --release)
        '';

        environment = ''
          export JAVA_HOME=${pkgs.jdk21.home}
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
          mutate = command "mutate" ''./gradlew mutationTest "$@"'';
          # Checks that the Rust org library gives the same results as the Kotlin one.
          compare = program rustTools "compare" ''
            cd rust
            compare/build_kotlin.sh
            cargo run --release --quiet -p compare -- target/kotlin.jar "$@"
          '';
          # Does the same, but looks for cases that reach new code. It runs until you stop it.
          fuzz = program rustTools "fuzz" ''
            cd rust
            compare/build_kotlin.sh
            mkdir -p fuzz/corpus/same_as_kotlin
            # The fuzzer needs a compiler setting that is still new. The library has no unsafe code to check.
            export RUSTC_BOOTSTRAP=1 KOTLIN_JAR="$PWD/target/kotlin.jar"
            cargo fuzz run --sanitizer none same_as_kotlin fuzz/corpus/same_as_kotlin -- -max_len=1500 -timeout=20 "$@"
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
