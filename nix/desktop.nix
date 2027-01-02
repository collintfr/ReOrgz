# The desktop app for Linux. After you change a library in gradle/libs.versions.toml, run `nix run .#desktop-libraries`.
{ lib, stdenv, makeRustPlatform, rust, gradle_9, jdk21, jre_minimal, makeWrapper, makeDesktopItem, copyDesktopItems, xdg-utils, pkg-config, openssl, zlib, pkgs, version }:
let
  files = paths: lib.fileset.toSource { root = ../.; fileset = lib.fileset.intersection (lib.fileset.gitTracked ../.) (lib.fileset.unions paths); };

  # The Rust code as a library, and the Kotlin code that calls it.
  core = (makeRustPlatform { cargo = rust; rustc = rust; }).buildRustPackage {
    pname = "reorgz-core";
    inherit version;
    src = files [ ../rust ../desktop/uniffi.toml ];
    sourceRoot = "source/rust";
    cargoLock.lockFile = ../rust/Cargo.lock;
    cargoBuildFlags = [ "-p" "phone" "--features" "bindings" ];
    # `nix run .#rust` runs the tests.
    doCheck = false;
    nativeBuildInputs = [ pkg-config ];
    buildInputs = [ openssl zlib ];
    # The same Git and libssh2 as on the phone. OpenSSL comes from Nix, which updates it.
    preBuild = "export LIBGIT2_NO_VENDOR=0";
    installPhase = ''
      runHook preInstall
      built=target/${stdenv.hostPlatform.rust.rustcTarget}/release
      install -D $built/libreorgz.so $out/libreorgz.so
      $built/bindings generate $out/libreorgz.so --language kotlin --no-format --config ../desktop/uniffi.toml --out-dir $out/kotlin
      runHook postInstall
    '';
  };

  # The whole Java kit takes 1 GB. The app needs only these parts of it.
  java = jre_minimal.override {
    jdk = jdk21;
    jdkOnBuild = jdk21;
    modules = [
      "java.desktop" "java.logging" "java.management" "java.naming" "java.net.http" "java.rmi" "java.security.jgss" "java.sql"
      "jdk.accessibility" "jdk.charsets" "jdk.crypto.ec" "jdk.localedata" "jdk.net" "jdk.security.auth" "jdk.unsupported" "jdk.zipfs"
    ];
  };
in
stdenv.mkDerivation (finalAttrs: {
  pname = "reorgz";
  inherit version;
  src = files [
    ../build.gradle.kts ../settings.gradle.kts ../gradle.properties ../gradle/libs.versions.toml ../shared/src/kotlin
    ../desktop/build.gradle.kts ../desktop/uniffi.toml ../desktop/src/main ../desktop/com.collintfr.reorgz.svg
    ../app/src/main/res/values/strings.xml ../app/src/main/res/values/strings_service.xml
  ];

  nativeBuildInputs = [ gradle_9 jdk21 makeWrapper copyDesktopItems ];
  # Every library, with its checksum.
  mitmCache = gradle_9.fetchDeps { pkg = finalAttrs.finalPackage; data = ./desktop-libraries.json; };
  __darwinAllowLocalNetworking = true;
  env = {
    DESKTOP_ONLY = "1";
    RUST_FOR_DESKTOP = core;
    JAVA_HOME = jdk21.home;
  };
  gradleFlags = [ "--no-configuration-cache" "-Dorg.gradle.java.home=${jdk21.home}" "-Dorg.gradle.java.installations.auto-download=false" ];
  gradleBuildTask = ":desktop:collect";
  # The phone's tests and :desktop:test already check this code.
  doCheck = false;

  installPhase = ''
    runHook preInstall
    mkdir -p $out/share/reorgz
    cp desktop/build/app/*.jar $out/share/reorgz
    install -D desktop/com.collintfr.reorgz.svg -t $out/share/icons/hicolor/scalable/apps
    makeWrapper ${java}/bin/java $out/bin/reorgz \
      --add-flags "-Xmx1g -XX:+UseSerialGC -Djna.library.path=${core} -cp $(echo $out/share/reorgz/*.jar | tr ' ' :) com.collintfr.reorgz.desktop.MainKt" \
      --prefix LD_LIBRARY_PATH : ${lib.makeLibraryPath (import ./desktop-libraries.nix pkgs)} \
      --suffix PATH : ${lib.makeBinPath [ xdg-utils ]}
    runHook postInstall
  '';

  desktopItems = [
    (makeDesktopItem {
      name = "com.collintfr.reorgz";
      desktopName = "ReOrgz";
      comment = "Notes, tasks and your calendar in org files";
      exec = "reorgz";
      icon = "com.collintfr.reorgz";
      categories = [ "Office" "Calendar" "ProjectManagement" ];
      startupWMClass = "com-collintfr-reorgz-desktop-MainKt";
    })
  ];

  passthru = { inherit core; };
  meta = {
    description = "Org notes, tasks and calendar, with Thoughty on your own server";
    homepage = "https://github.com/collintfr/ReOrgz";
    license = lib.licenses.gpl3Only;
    mainProgram = "reorgz";
    platforms = [ "x86_64-linux" ];
  };
})
