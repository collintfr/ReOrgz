#!/usr/bin/env bash
# Compiles the Kotlin org library, with the program that answers cases, into target/kotlin.jar.
set -euo pipefail
cd "$(dirname "$0")/.."
sources=(../liborgzly/src/main/kotlin/com/collintfr/orgzly/*.kt compare/kotlin/*.kt)
sum=$(cat "${sources[@]}" | sha256sum)
if [ -f target/kotlin.jar ] && [ "$(cat target/kotlin.sum 2>/dev/null)" = "$sum" ]; then exit 0; fi
mkdir -p target
kotlinc "${sources[@]}" -include-runtime -nowarn -d target/kotlin.jar
echo "$sum" > target/kotlin.sum
