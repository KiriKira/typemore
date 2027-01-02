#!/bin/sh
# Moves to another release of the engine, along with the dictionaries that belong to it. Usage: scripts/engine.sh v0.2.0
set -eu
cd "$(dirname "$0")/.."; [ $# = 1 ] || { sed -n 2p "$0"; exit 2; }
curl --fail --silent --show-error --location --output app/dict.lock.new "https://raw.githubusercontent.com/KiriKira/ayano/$1/dict/lock"; mv app/dict.lock.new app/dict.lock
sed -i.old "s|^\(ayano = .*tag = \"\)[^\"]*|\1$1|" native/Cargo.toml; rm native/Cargo.toml.old
cargo update --manifest-path native/Cargo.toml --package ayano; scripts/dict.sh
