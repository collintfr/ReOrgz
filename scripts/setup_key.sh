#!/usr/bin/env bash
# Makes the app's signing key and gives it to GitHub, which signs each release with it.
# Run it with: nix run .#setup-key
set -euo pipefail
umask 077
repo=collintfr/ReOrgz
cd "$(git rev-parse --show-toplevel)"
if [ ! -f scripts/setup_key.sh ]; then echo "Run this in your copy of the ReOrgz repository."; exit 1; fi

if ! gh auth status --hostname github.com >/dev/null 2>&1; then
  echo "Sign in to GitHub first."
  gh auth login --hostname github.com
fi
if ! secrets=$(gh secret list --repo "$repo"); then
  echo "GitHub didn't let you see the secrets of $repo. Sign in with the account that owns it, then run this again."
  exit 1
fi

if [ -f reorgz.jks ] && [ -f keystore.properties ]; then
  echo "Using the key in this folder."
elif [ -e reorgz.jks ] || [ -e keystore.properties ]; then
  echo "This folder has only one of reorgz.jks and keystore.properties. Restore the other one from your backup."
  exit 1
elif grep -q '^SIGNING_KEY' <<<"$secrets" && [ "${1:-}" != "--replace" ]; then
  echo "GitHub already has a key, but this folder doesn't. Copy reorgz.jks and keystore.properties here from your backup."
  echo "If you lost them, run: nix run .#setup-key -- --replace"
  echo "You must then uninstall the app before you install a version with the new key."
  exit 1
else
  echo "Making a new key..."
  PASSWORD=$(openssl rand -hex 24)
  export PASSWORD
  keytool -genkeypair -keystore reorgz.jks -storetype PKCS12 -alias reorgz -keyalg RSA -keysize 4096 \
    -validity 36500 -dname "CN=ReOrgz" -storepass:env PASSWORD 2>/dev/null
  printf 'storeFile=reorgz.jks\nstorePassword=%s\nkeyAlias=reorgz\nkeyPassword=%s\n' "$PASSWORD" "$PASSWORD" > keystore.properties
fi

base64 < reorgz.jks | tr -d '\n' | gh secret set SIGNING_KEY --repo "$repo"
gh secret set SIGNING_SETTINGS --repo "$repo" < keystore.properties

echo
echo "Done. GitHub can now sign releases."
echo "Back up these two files somewhere safe. Git ignores them, and GitHub never shows them again:"
echo "  $PWD/reorgz.jks"
echo "  $PWD/keystore.properties"
