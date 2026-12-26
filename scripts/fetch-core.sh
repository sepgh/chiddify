#!/usr/bin/env bash
# Download the pinned hiddify-core into .core/, and check it.
set -euo pipefail
cd "$(dirname "$0")/.."

VERSION=6.2.1
SHA256=2b6821856c0f401982329f12d36a7c83925517e35a619252f06c29eb7ee756ee
URL=https://github.com/hiddify/hiddify-core/releases/download/v$VERSION/hiddify-core-linux-amd64.tar.gz

if [[ -f .core/VERSION && $(<.core/VERSION) == "$VERSION" ]]; then
	echo "hiddify-core $VERSION is already in .core/"
	exit 0
fi
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
curl --fail --silent --show-error --location --output "$work/core.tar.gz" "$URL"
echo "$SHA256  $work/core.tar.gz" | sha256sum --check --quiet
mkdir "$work/core"
tar -xzf "$work/core.tar.gz" -C "$work/core" --strip-components=1
echo "$VERSION" >"$work/core/VERSION"
rm -rf .core
mv "$work/core" .core
echo "hiddify-core $VERSION is in .core/"
