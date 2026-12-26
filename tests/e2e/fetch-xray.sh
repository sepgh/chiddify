#!/usr/bin/env bash
# Download the pinned Xray for the test servers, and check it. usage: fetch-xray.sh DIRECTORY
set -euo pipefail

VERSION=26.12.22
SHA256=70d9c5eaee8950b117c1a00ee118ae1e65d3bfd4217c7447a4b37b0cb9d7d34e

mkdir -p "$1"
curl --fail --silent --show-error --location --output "$1/xray.zip" \
	"https://github.com/XTLS/Xray-core/releases/download/v$VERSION/Xray-linux-64.zip"
echo "$SHA256  $1/xray.zip" | sha256sum --check --quiet
unzip -q -o "$1/xray.zip" -d "$1"
