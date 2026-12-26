#!/usr/bin/env bash
# Print the version from pom.xml.
set -euo pipefail
cd "$(dirname "$0")/.."
sed -n '/<artifactId>chiddify</,/<name>/s/.*<version>\([0-9.]*\)<\/version>.*/\1/p' pom.xml | grep .
