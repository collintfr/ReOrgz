# The server that runs Thoughty.
{ lib, makeRustPlatform, rust, makeWrapper, pkg-config, aws-lc, sqlite, git, openssh }:
(makeRustPlatform { cargo = rust; rustc = rust; }).buildRustPackage {
  pname = "reorgz-server";
  version = "0.1.0";
  src = lib.fileset.toSource {
    root = ../rust;
    fileset = lib.fileset.intersection (lib.fileset.gitTracked ../.) ../rust;
  };
  cargoLock.lockFile = ../rust/Cargo.lock;
  cargoBuildFlags = [ "-p" "server" ];
  # `nix run .#rust` runs the tests.
  doCheck = false;
  nativeBuildInputs = [ makeWrapper pkg-config ];
  # reqwest uses aws-lc for safe connections. The contacts are in an SQLite file.
  buildInputs = [ aws-lc sqlite ];
  postInstall = ''
    wrapProgram $out/bin/reorgz-server --prefix PATH : ${lib.makeBinPath [ git openssh ]}
  '';
  meta = {
    description = "Runs Thoughty on your own server";
    homepage = "https://github.com/collintfr/ReOrgz";
    license = lib.licenses.gpl3Only;
    mainProgram = "reorgz-server";
    platforms = lib.platforms.linux;
  };
}
