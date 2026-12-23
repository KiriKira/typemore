#!/bin/sh
# Runs host tests: scripts/ut.sh '<test filter>' [screenshot dir]. Prints a short result.
cd "$(dirname "$0")/.." || exit 1
# Robolectric fetches a 150 MB Android jar; keep it in a local folder and work offline when it is there.
R=${ROBOLECTRIC_DIR:-$HOME/.cache/robolectric}; [ -d "$R" ] || R=
log=$(mktemp); ANDROID_HOME=${ANDROID_HOME:-/opt/android-sdk} gradle --console=plain -q :app:testDebugUnitTest ${2:+-Pshots="$2"} ${R:+-ProbolectricDir="$R"} --tests "$1" >"$log" 2>&1; code=$?
grep -vE "^Picked up|^$|sun.misc.Unsafe|WARNING" "$log" | cut -c1-260 | head -${LINES_MAX:-45}; echo "exit $code"; rm -f "$log"; exit $code
