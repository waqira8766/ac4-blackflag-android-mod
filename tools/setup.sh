#!/bin/bash
# Optional helper: fetch the build dependencies into ./tools (not committed).
# Everything here is public tooling; the port APK and the Turnip driver are
# NOT downloaded by this script — supply your own copies.
set -euo pipefail
cd "$(dirname "$0")/.."
mkdir -p tools
cd tools

[ -f apktool.jar ] || curl -sL --fail -o apktool.jar \
  "https://github.com/iBotPeaches/Apktool/releases/download/v2.9.3/apktool_2.9.3.jar"

[ -f android.jar ] || curl -sL --fail -o android.jar \
  "https://raw.githubusercontent.com/Sable/android-platforms/master/android-34/android.jar"

if [ ! -d bt ]; then
  curl -sL --fail -o bt.zip "https://dl.google.com/android/repository/build-tools_r34-linux.zip"
  unzip -q bt.zip && rm bt.zip && mv android-14 bt
fi

if [ ! -d ndk/android-ndk-r27c ]; then
  curl -sL --fail -o ndk.zip "https://dl.google.com/android/repository/android-ndk-r27c-linux.zip"
  mkdir -p ndk && unzip -q ndk.zip -d ndk && rm ndk.zip
fi

echo "done. Build with:  AC4KS_PASS=... bash tools/build.sh"
