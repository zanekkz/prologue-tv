#!/usr/bin/env bash
set -euo pipefail

if [[ $# != 5 ]]; then
  echo 'Usage: tools/prepare-release.sh VERSION VERSION_CODE CERT_SHA256 SDK_BUILD_TOOLS RELEASE_NOTES' >&2
  exit 2
fi

version=$1
code=$2
certificate=$3
sdk_tools=$(cd "$4" && pwd)
notes="$(cd "$(dirname "$5")" && pwd)/$(basename "$5")"

[[ "$version" =~ ^[0-9]+\.[0-9]+\.[0-9]+([-._][A-Za-z0-9]+)*$ ]]
[[ "$code" =~ ^[1-9][0-9]*$ ]]
[[ "$certificate" =~ ^[0-9A-Fa-f]{64}$ ]]
[[ -s "$notes" ]]
: "${ANDROID_HOME:?Set the absolute Android SDK path}"
[[ "$ANDROID_HOME" == /* && -d "$ANDROID_HOME" ]]
: "${PROLOGUE_RELEASE_KEYSTORE:?Set the existing distribution keystore path}"
: "${PROLOGUE_RELEASE_STORE_PASSWORD:?Set the store password}"
: "${PROLOGUE_RELEASE_KEY_ALIAS:?Set the signing alias}"
: "${PROLOGUE_RELEASE_KEY_PASSWORD:?Set the signing key password}"
[[ "$PROLOGUE_RELEASE_KEYSTORE" == /* && -f "$PROLOGUE_RELEASE_KEYSTORE" ]]

cd "$(git rev-parse --show-toplevel)"
tag="v$version"
if [[ "$(git rev-parse --verify "$tag^{commit}")" != "$(git rev-parse HEAD)" ||
      -n "$(git status --porcelain --untracked-files=normal)" ]]; then
  echo "Build from a clean checkout at $tag." >&2
  exit 1
fi

primary=https://raw.githubusercontent.com/zanekkz/prologue-tv/main/updates.json
mirror=https://gitee.com/zanekkz/prologue-tv/raw/main/updates.json
github="https://github.com/zanekkz/prologue-tv/releases/download/$tag"
gitee="https://gitee.com/zanekkz/prologue-tv/releases/download/$tag"
out="build/distribution/$tag"
mkdir -p build/distribution
if [[ -e "$out" ]]; then
  echo "$out already exists. Move it aside before rebuilding." >&2
  exit 1
fi
work=$(mktemp -d "build/distribution/.prepare.XXXXXX")
trap 'rm -rf -- "$work"' EXIT

archive="$work/PROLOGUE-$version-source.zip"
git archive --format=zip --prefix="PROLOGUE-$version/" "$tag" > "$archive"
unzip -q "$archive" -d "$work"
source_dir="$work/PROLOGUE-$version"
(
  cd "$source_dir"
  ./gradlew :app:assembleRelease -PprologueSourceDirectory= \
    "-PprologueUpdatePrimary=$primary" "-PprologueUpdateMirror=$mirror"
)
arm64="prologue-v2-$version-arm64-v8a.apk"
armv7="prologue-v2-$version-armeabi-v7a.apk"
for apk in "$arm64" "$armv7"; do
  cp "$source_dir/app/build/outputs/apk/release/$apk" "$work/"
  signer=$("$sdk_tools/apksigner" verify --print-certs "$work/$apk")
  if [[ "$signer" == *"CN=Android Debug"* ]]; then
    echo "Debug signing certificates are for local testing." >&2
    exit 1
  fi
done
cp "$notes" "$work/release-notes.txt"
python3 tools/update-manifest.py --sdk-tools "$sdk_tools" \
  --version "$version" --code "$code" --notes "$work/release-notes.txt" --certificate "$certificate" \
  --arm64 "$work/$arm64" --armv7 "$work/$armv7" \
  --arm64-github "$github/$arm64" --armv7-github "$github/$armv7" \
  --arm64-gitee "$gitee/$arm64" --armv7-gitee "$gitee/$armv7" > "$work/updates.json"

license_archive="PROLOGUE-$version-licenses.zip"
(
  cd "$source_dir"
  zip -q -r "../$license_archive" LICENSE NOTICE.md LICENSES docs/third-party.md
)
rm -rf -- "$source_dir"
(
  cd "$work"
  python3 - "$arm64" "$armv7" "PROLOGUE-$version-source.zip" "$license_archive" <<'PYTHON'
from hashlib import file_digest
from pathlib import Path
import sys

with Path("SHA256SUMS.txt").open("w", encoding="utf-8") as sums:
    for name in sys.argv[1:]:
        with Path(name).open("rb") as artifact:
            print(f"{file_digest(artifact, 'sha256').hexdigest()}  {name}", file=sums)
PYTHON
)
mv "$work" "$out"
printf 'Prepared %s\n' "$out"
