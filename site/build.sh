#!/usr/bin/env bash
# Builds the GitHub Pages site into _site/ (or the folder given as $1).
#
# site/index.html (the main page), site/demo.html (the clickable demo) and site/try/try.html (the browser version) may hold placeholders that this script fills
# from the latest GitHub release:
#   __VERSION__    release version without the "v" (1.28.0)
#   __MAC_URL__    direct link to the macOS .dmg
#   __WIN_URL__    direct link to the Windows NSIS .exe
#   __LINUX_URL__  direct link to the Linux .deb
#   __DEB_NAME__   file name of the .deb, for the apt install command
#   __SCRCPY__     bundled scrcpy-server version (5.2), from scrcpyServerVersion in the release tag's gradle.properties
# A missing installer falls back to the releases/latest page, so the site never links to nothing.
#
# The browser version's scripts are bundled from site/try into <out>/try, next to the scrcpy-server they run on the phone.
#
# Needs gh (signed in, or GH_TOKEN set), jq and Node. Run from anywhere: site/build.sh [out-dir]
set -euo pipefail

root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
out="${1:-$root/_site}"
repo="${GH_REPO:-jakepurple13/ScrcpyViewerV2}"
latest="https://github.com/$repo/releases/latest"

release="$(gh api "repos/$repo/releases/latest")"
tag="$(jq -r '.tag_name' <<<"$release")"
version="${tag#v}"

# First asset whose name matches the regex, or empty.
asset() { jq -r --arg re "$1" '[.assets[] | select(.name | test($re))][0] // empty | .browser_download_url' <<<"$release"; }
asset_name() { jq -r --arg re "$1" '[.assets[] | select(.name | test($re))][0] // empty | .name' <<<"$release"; }

mac="$(asset '-mac-.*\.dmg$')"
win="$(asset '-nsis\.exe$')"
linux="$(asset '\.deb$')"
deb="$(asset_name '\.deb$')"

for name in mac win linux; do
  if [[ -z "${!name}" ]]; then
    echo "::warning::No $name installer in $tag; linking to the releases page instead."
    printf -v "$name" '%s' "$latest"
  fi
done
deb="${deb:-ScrcpyViewer-${version}-linux-amd64.deb}"

# The scrcpy version the released app bundles: read at the tag, so the site never names a newer one from main.
scrcpy_from() { sed -n 's/^scrcpyServerVersion=//p' | tr -d '[:space:]'; }
scrcpy="$(gh api -H 'Accept: application/vnd.github.raw' "repos/$repo/contents/gradle.properties?ref=$tag" 2>/dev/null | scrcpy_from || true)"
if [[ -z "$scrcpy" ]]; then
  echo "::warning::Could not read scrcpyServerVersion at $tag; using this checkout's gradle.properties."
  scrcpy="$(scrcpy_from < "$root/gradle.properties")"
fi

rm -rf "$out"
mkdir -p "$out"
cp "$root/core/common/src/jvmMain/resources/icon.png" "$out/icon.png"

# '|' never appears in these values (versions, GitHub URLs, file names), so it is a safe sed delimiter.
for source in index.html demo.html try/try.html; do
  page="$(basename "$source")"
  sed -e "s|__VERSION__|$version|g" \
      -e "s|__MAC_URL__|$mac|g" \
      -e "s|__WIN_URL__|$win|g" \
      -e "s|__LINUX_URL__|$linux|g" \
      -e "s|__DEB_NAME__|$deb|g" \
      -e "s|__SCRCPY__|$scrcpy|g" \
      "$root/site/$source" > "$out/$page"

  if grep -q '__[A-Z_]*__' "$out/$page"; then
    echo "::error::Unfilled placeholders left in $page:"
    grep -o '__[A-Z_]*__' "$out/$page" | sort -u
    exit 1
  fi
done

# The browser version. Its server comes from this checkout, not from the release: the page's code must match it.
# It is hosted here because a page can't read GitHub's release files.
server="$(scrcpy_from < "$root/gradle.properties")"
server_sha="$(sed -n 's/^val scrcpyServerSha256 = "\(.*\)"$/\1/p' "$root/composeApp/build.gradle.kts")"
if [[ -z "$server" || -z "$server_sha" ]]; then
  echo "::error::Could not read the scrcpy-server version or checksum from this checkout."
  exit 1
fi
mkdir -p "$out/try"
curl -fsSL -o "$out/try/scrcpy-server" \
  "https://github.com/Genymobile/scrcpy/releases/download/v$server/scrcpy-server-v$server"
actual_sha="$( (sha256sum "$out/try/scrcpy-server" 2>/dev/null || shasum -a 256 "$out/try/scrcpy-server") | cut -d' ' -f1)"
if [[ "$actual_sha" != "$server_sha" ]]; then
  echo "::error::scrcpy-server v$server has checksum $actual_sha, not $server_sha."
  exit 1
fi
(cd "$root/site/try" && npm ci --no-audit --no-fund)
SERVER_VERSION="$server" node "$root/site/try/build.mjs" "$(cd "$out" && pwd)/try"

# The test build can reach a phone through a WebSocket. The public page must not be able to.
if grep -rlE 'new WebSocket|tryPage' "$out/try" --include='*.js'; then
  echo "::error::The browser version was built with its test hooks."
  exit 1
fi

echo "Built $out for $tag"
