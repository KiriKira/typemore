#!/bin/sh
# For the release workflow: turns the secret SIGNING_KEY into the files $1/k.jks and $1/k.pass.
# The secret is the keystore's password on the first line and the keystore itself, in Base64, below it:
#   { cat password.txt; echo; base64 -w0 release.jks; }
set -eu; umask 077
printf '%s\n' "$SIGNING_KEY" | tr -d '\r' | sed '/^ *$/d' > "$1/k.txt"
head -1 "$1/k.txt" > "$1/k.pass"; tail -n +2 "$1/k.txt" | tr -d ' \n' | base64 -d > "$1/k.jks"
