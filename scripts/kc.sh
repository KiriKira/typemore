#!/bin/sh
# Compile check with short output.
cd "$(dirname "$0")/.." && ANDROID_HOME=${ANDROID_HOME:-/opt/android-sdk} gradle --offline --console=plain -q :app:compileDebugKotlin 2>&1 | grep -E "^e:|error:|went wrong|BUILD|not found" | sed 's|file:///.*/dev/typemore/ime/||' | head -${1:-40}
