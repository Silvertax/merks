#!/bin/sh
# Writes what the root managers ask for updates of the module (module.prop's updateJson), pointing at the zip
# of the release TAG.
#   update-json.sh TAG OUT_JSON
set -eu
HERE=$(cd "$(dirname "$0")" && pwd)
TAG=$1
VERSION_CODE=$(sed -n 's/^versionCode=//p' "$HERE/module/module.prop")
VERSION=$(sed -n 's/^version=//p' "$HERE/module/module.prop")
cat > "$2" <<JSON
{
  "version": "$VERSION",
  "versionCode": $VERSION_CODE,
  "zipUrl": "https://github.com/Silvertax/merks/releases/download/$TAG/merks-screen-search.zip",
  "changelog": "https://raw.githubusercontent.com/Silvertax/merks/$TAG/root/screen-search/changelog.md"
}
JSON
