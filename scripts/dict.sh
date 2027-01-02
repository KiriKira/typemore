#!/bin/sh
# Downloads the dictionaries of the engine into the app. app/dict.lock says from which release of https://github.com/KiriKira/ayano,
# and what the files have to look like. What is there already stays. Gradle runs this before it builds.
set -eu
cd "$(dirname "$0")/../app"; URL="${AYANO_DICT_URL:-https://github.com/KiriKira/ayano/releases/download}/$(head -1 dict.lock)"; D=src/main/assets/dict; mkdir -p "$D"
if command -v sha256sum > /dev/null; then sum() { sha256sum "$1" | cut -d' ' -f1; }; else sum() { shasum -a 256 "$1" | cut -d' ' -f1; }; fi
for f in "$D"/*; do [ ! -e "$f" ] || grep -q "  ${f##*/}$" dict.lock || rm -f "$f"; done # from another release
tail -n +2 dict.lock | while read -r want n; do
  f="$D/$n"; [ ! -f "$f" ] || [ "$(sum "$f")" != "$want" ] || continue
  echo "$URL/$n"; curl --fail --silent --show-error --location --retry 5 --retry-all-errors --output "$f.part" "$URL/$n"
  [ "$(sum "$f.part")" = "$want" ] || { echo "$n is not the file that app/dict.lock names" >&2; rm -f "$f.part"; exit 1; }
  mv "$f.part" "$f"
done
