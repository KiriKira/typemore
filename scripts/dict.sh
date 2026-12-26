#!/bin/sh
# The dictionaries live in the repository compressed, in pieces that a phone can unpack side by side.
#   scripts/dict.sh unpack DIR   write zh.bin moe.bin jp.bin en.bin ja.bin hant.bin to DIR (engine tests and tools want them like that)
#   scripts/dict.sh pack DIR     compress DIR/*.bin into the app after rebuilding them (see data/README.md); what has not changed stays as it is
set -eu
cd "$(dirname "$0")/.."; A="$PWD/app/src/main/assets/dict"; PIECE=27262976
[ $# = 2 ] || { sed -n 2,4p "$0"; exit 2; }
case $1 in
unpack)
  mkdir -p "$2"
  while read -r n size _ id; do
    for p in "$A/$n".*.xz; do xz -dc "$p"; done > "$2/$n.bin"
    [ "$(sha256sum "$2/$n.bin" | cut -c1-12)" = "$id" ] || { echo "$n.bin does not match dict/index" >&2; exit 1; }
  done < "$A/index";;
pack)
  t=$(mktemp -d); trap 'rm -rf "${t:?}"' EXIT
  for n in zh moe jp en ja hant; do
    id=$(sha256sum "$2/$n.bin" | cut -c1-12)
    if grep -q "^$n .* $id$" "$A/index"; then cp "$A/$n".*.xz "$t/"; grep "^$n " "$A/index" >> "$t/index"; continue; fi
    split -b $PIECE -d -a 1 "$2/$n.bin" "$t/$n."
    echo "$n $(($(wc -c < "$2/$n.bin"))) $PIECE $id" >> "$t/index"
  done
  ls "$t"/*.[0-9] 2>/dev/null | xargs -r -P "$(nproc)" -n 1 xz -T1 --check=crc64 --lzma2=preset=9e,dict=8MiB
  mkdir -p "$A"; rm -f "${A:?}"/*.xz; mv "$t"/*.xz "$t/index" "$A/"; du -ch "$A"/*.xz | tail -1;;
*) echo "unknown command $1" >&2; exit 2;;
esac
