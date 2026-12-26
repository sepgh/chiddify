#!/usr/bin/env bash
# Put the pinned hiddify-core into .core/ and check it. Downloads it only when .core/ holds something else.
# The version and checksums are in src/main/resources/chiddify.properties.
set -euo pipefail
cd "$(dirname "$0")/.."

pin() { sed -n "s/^core\.$1=//p" src/main/resources/chiddify.properties | grep .; }
version=$(pin version) archive=$(pin archive.sha256) program=$(pin program.sha256) library=$(pin library.sha256)

# matches DIRECTORY: true when it holds exactly the pinned files.
matches() {
	sha256sum --check --status <<<"$program  $1/hiddify-core
$library  $1/libcronet.so" 2>/dev/null
}

if matches .core; then
	echo "hiddify-core $version is already in .core/"
	exit 0
fi
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
curl --fail --silent --show-error --location --output "$work/core.tar.gz" \
	"https://github.com/hiddify/hiddify-core/releases/download/v$version/hiddify-core-linux-amd64.tar.gz"
echo "$archive  $work/core.tar.gz" | sha256sum --check --quiet
mkdir "$work/core"
tar -xzf "$work/core.tar.gz" -C "$work/core" --strip-components=1
matches "$work/core" || { echo "the files in the archive are not the pinned ones" >&2; exit 1; }
rm -rf .core
mv "$work/core" .core
echo "hiddify-core $version is in .core/"
