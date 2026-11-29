#!/usr/bin/env bash
set -euo pipefail

output="${1:-}"
if [[ -n "$output" && "$output" != /* ]]; then output="$PWD/$output"; fi
cd "$(dirname "$0")"
sdk="${ANDROID_SDK_ROOT:-${ANDROID_HOME:-$HOME/Library/Android/sdk}}"
tools="$sdk/build-tools/36.0.0"
platform="$sdk/platforms/android-36/android.jar"
java_bin="${JAVA_HOME:+$JAVA_HOME/bin/}"
signing_key="${SIGNING_KEYSTORE:-$HOME/.android/control-remoto-release.p12}"
output="${output:-../dist/Control-Remoto-Android.apk}"
signing_options=()
if [[ -n "${SIGNING_PASSWORD_FILE:-}" ]]; then
    signing_options=(--ks-pass "file:$SIGNING_PASSWORD_FILE")
fi

if [[ ! -f "$platform" || ! -x "$tools/aapt2" ]]; then
    echo 'Instala Android SDK Platform 36 y Build Tools 36.0.0, y configura ANDROID_SDK_ROOT.' >&2
    exit 1
fi
if [[ ! -f "$signing_key" ]]; then
    echo 'Configura SIGNING_KEYSTORE con un almacén que contenga el alias control-remoto.' >&2
    exit 1
fi

build=$(mktemp -d "$PWD/build.XXXXXXXX")
trap 'rm -rf "$build"' EXIT
mkdir -p "$build/classes" "$build/dex" "$build/assets" "$(dirname "$output")"
cp ../DeviceHelper/FastRemote.jar "$build/assets/"
"$tools/aapt2" compile --dir app/src/main/res -o "$build/resources.zip"
"$tools/aapt2" link -I "$platform" --manifest app/src/main/AndroidManifest.xml \
    --min-sdk-version 26 --target-sdk-version 36 --version-code 1 --version-name 1.0.0 \
    -A "$build/assets" -o "$build/resources.apk" "$build/resources.zip"
sources=(app/src/main/java/org/firetvcontroller/android/*.java)
"${java_bin}javac" --release 8 -encoding UTF-8 -classpath "$platform" -d "$build/classes" "${sources[@]}"
"${java_bin}jar" cf "$build/classes.jar" -C "$build/classes" .
JAVA_HOME="${JAVA_HOME:-}" "$tools/d8" --release --min-api 26 --lib "$platform" \
    --output "$build/dex" "$build/classes.jar"
cp "$build/resources.apk" "$build/unsigned.apk"
(cd "$build/dex" && zip -q "$build/unsigned.apk" classes.dex)
"$tools/zipalign" -p -f 4 "$build/unsigned.apk" "$build/aligned.apk"
JAVA_HOME="${JAVA_HOME:-}" "$tools/apksigner" sign --ks "$signing_key" --ks-key-alias control-remoto \
    ${signing_options[@]+"${signing_options[@]}"} --v4-signing-enabled false --out "$output" "$build/aligned.apk"
JAVA_HOME="${JAVA_HOME:-}" "$tools/apksigner" verify "$output"
echo "$output"
