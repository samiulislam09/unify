#!/bin/bash
# Prepare local assets only. Publish the two files together on the matching release.
set -euo pipefail
root=$(cd "$(dirname "$0")/.." && pwd)
app=${1:?Pass the full path to the final signed Unify.app}
out=${2:?Pass a new or empty local output directory}
key=${TAURI_SIGNING_PRIVATE_KEY_PATH:-$root/.local/update.key}
config="$root/desktop/src-tauri/tauri.conf.json"
version=$(/usr/libexec/PlistBuddy -c "Print :CFBundleShortVersionString" "$app/Contents/Info.plist")
test "$(basename "$app")" = Unify.app
codesign --verify --deep --strict "$app"
lipo "$app/Contents/MacOS/unify" -verify_arch x86_64 arm64
mkdir -p "$out"
archive="$out/Unify.app.tar.gz"
test ! -e "$archive" && test ! -e "$out/latest.json" || { echo "Choose a new output folder"; exit 1; }
python3 - "$config" "$version" "$key.pub" <<'PY'
import json, sys, pathlib
config=json.load(open(sys.argv[1]))
if config["version"] != sys.argv[2] or config["plugins"]["updater"]["pubkey"] != pathlib.Path(sys.argv[3]).read_text().strip():
    raise SystemExit("Version or signing identity mismatch")
PY
COPYFILE_DISABLE=1 tar -czf "$archive" -C "$(dirname "$app")" Unify.app
"$root/desktop/node_modules/.bin/tauri" signer sign -f "$key" --app-version "$version" "$archive" >/dev/null
python3 - "$archive" "$version" <<'PY'
import pathlib,json,sys
archive=pathlib.Path(sys.argv[1])
version=sys.argv[2]
asset={"url":f"https://github.com/samiulislam09/unify/releases/download/v{version}/{archive.name}",
       "signature":pathlib.Path(str(archive)+".sig").read_text().strip()}
manifest={"version":version,"platforms":{p:asset for p in ("darwin-aarch64","darwin-x86_64")}}
(archive.parent/"latest.json").write_text(json.dumps(manifest,indent=2)+"\n")
PY
echo "Prepared local Mac updater assets for v$version"
