#!/bin/sh
# The next version by semver, counted from the newest tag. Usage: git ls-remote --tags origin | scripts/version.sh patch|minor|major|last
# Two early releases had a fourth number. Semver has none, so the next one counts from the first three.
set -eu
last=$(sed -nE 's|.*refs/tags/v([0-9]+(\.[0-9]+){2,3})(\^\{\})?$|\1|p' | sort -V | tail -1)
IFS=. read -r a b c _ <<END
${last:-0.0.0}
END
case ${1:-} in
  major) a=$((a + 1)); b=0; c=0;;
  minor) b=$((b + 1)); c=0;;
  patch) c=$((c + 1));;
  last) echo "$last"; exit;;
  *) echo "patch, minor, major or last" >&2; exit 2;;
esac
echo "$a.$b.$c"
