#!/usr/bin/env bash
# Print what CHANGELOG.md says about a version. Reads another file when one is given.
# usage: changes.sh VERSION [FILE]
set -euo pipefail
file=${2:-$(dirname "$0")/../CHANGELOG.md}
text=$(awk -v version="$1" '/^## / { found = ($2 == version); next } found' "$file")
[[ $text == *[![:space:]]* ]] || { echo "CHANGELOG.md says nothing about $1" >&2; exit 1; }
sed '/./,$!d' <<<"$text"
