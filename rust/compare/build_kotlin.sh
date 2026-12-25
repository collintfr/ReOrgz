#!/usr/bin/env bash
# Compiles both Kotlin modules, with the program that answers cases, into target/kotlin/.
# KOTLINX holds the kotlinx.serialization libraries, and SERIALIZATION_PLUGIN is the compiler plugin for them.
set -euo pipefail
cd "$(dirname "$0")/.."
mapfile -t sources < <(find ../liborgzly/src/main/kotlin ../core/src/main/kotlin compare/kotlin -name '*.kt' | sort)
sum=$(cat "${sources[@]}" "$0" | sha256sum)
if [ "$(cat target/kotlin/sum 2>/dev/null)" = "$sum" ]; then exit 0; fi
mkdir -p target/kotlin
install -m 644 "$KOTLINX"/*.jar target/kotlin/
kotlinc "${sources[@]}" -include-runtime -nowarn -Xplugin="$SERIALIZATION_PLUGIN" -cp "$(printf '%s:' "$KOTLINX"/*.jar)" -d target/kotlin/answer.jar
echo "$sum" > target/kotlin/sum
