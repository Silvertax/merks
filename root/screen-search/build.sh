#!/bin/sh
# Builds the module: the overlay as an APK, signed, inside a zip for KernelSU or Magisk.
#   build.sh ANDROID_JAR BUILD_TOOLS_DIR OUT_ZIP
# With MERKS_RELEASE_TAG set (a release), also writes merks-screen-search.json next to the zip: what the
# root managers ask for updates (module.prop's updateJson), pointing at the zip of that release.
# Signed with the keystore in MERKS_KEYSTORE (passwords in MERKS_KEYSTORE_PASSWORD, MERKS_KEY_ALIAS,
# MERKS_KEY_PASSWORD) when it is set, else with a key made for this build only.
set -eu
HERE=$(cd "$(dirname "$0")" && pwd)
JAR=$1
TOOLS=$2
OUT=$(cd "$(dirname "$3")" && pwd)/$(basename "$3")
WORK=$(mktemp -d)
trap 'rm -rf "$WORK"' EXIT
VERSION_CODE=$(sed -n 's/^versionCode=//p' "$HERE/module/module.prop")
VERSION=$(sed -n 's/^version=//p' "$HERE/module/module.prop")

"$TOOLS/aapt2" compile --dir "$HERE/overlay/res" -o "$WORK/res.zip"
"$TOOLS/aapt2" link -I "$JAR" --manifest "$HERE/overlay/AndroidManifest.xml" \
  --min-sdk-version 35 --target-sdk-version 36 --version-code "$VERSION_CODE" --version-name "$VERSION" \
  -o "$WORK/unsigned.apk" "$WORK/res.zip"
"$TOOLS/zipalign" -p -f 4 "$WORK/unsigned.apk" "$WORK/aligned.apk"
if [ -n "${MERKS_KEYSTORE:-}" ]; then
  "$TOOLS/apksigner" sign --ks "$MERKS_KEYSTORE" --ks-pass env:MERKS_KEYSTORE_PASSWORD \
    --ks-key-alias "$MERKS_KEY_ALIAS" --key-pass env:MERKS_KEY_PASSWORD \
    --out "$WORK/MerksScreenSearch.apk" "$WORK/aligned.apk"
else
  keytool -genkeypair -keystore "$WORK/build.jks" -storepass buildonly -keypass buildonly -alias build \
    -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=Merks screen search" >/dev/null 2>&1
  "$TOOLS/apksigner" sign --ks "$WORK/build.jks" --ks-pass pass:buildonly --ks-key-alias build \
    --out "$WORK/MerksScreenSearch.apk" "$WORK/aligned.apk"
fi
"$TOOLS/apksigner" verify "$WORK/MerksScreenSearch.apk"

mkdir -p "$WORK/module"
cp -R "$HERE/module/." "$WORK/module/"
# Overlays are only looked for on /product, /system_ext, /vendor and the like, not on /system itself;
# /system_ext comes last, so its overlays win. The managers put system/system_ext onto /system_ext.
mkdir -p "$WORK/module/system/system_ext/overlay"
cp "$WORK/MerksScreenSearch.apk" "$WORK/module/system/system_ext/overlay/MerksScreenSearch.apk"
rm -f "$OUT"
(cd "$WORK/module" && zip -q -r -X "$OUT" META-INF module.prop common.sh customize.sh service.sh action.sh uninstall.sh system)
echo "$OUT"

if [ -n "${MERKS_RELEASE_TAG:-}" ]; then
  JSON=$(dirname "$OUT")/merks-screen-search.json
  cat > "$JSON" <<JSON
{
  "version": "$VERSION",
  "versionCode": $VERSION_CODE,
  "zipUrl": "https://github.com/Silvertax/merks/releases/download/$MERKS_RELEASE_TAG/merks-screen-search.zip",
  "changelog": "https://raw.githubusercontent.com/Silvertax/merks/$MERKS_RELEASE_TAG/root/screen-search/changelog.md"
}
JSON
  echo "$JSON"
fi
