#!/usr/bin/env bash
# Make an rpm of a directory that has the files as they will be installed. Needs rpmbuild.
# usage: rpm.sh DIRECTORY VERSION CORE_VERSION OUTPUT_FILE [COMPRESSION_LEVEL]
set -euo pipefail
source=$(realpath "$1") version=$2 core=$3 output=$4
level=${5:-19}
work=$(mktemp -d -p /var/tmp)
trap 'rm -rf "$work"' EXIT
rpmbuild -bb --quiet --target x86_64 --define "_topdir $work" --define "source $source" --define "version $version" \
	--define "core $core" --define "level $level" --define "_buildhost localhost" --define "use_source_date_epoch_as_buildtime 1" \
	--define "build_mtime_policy clamp_to_source_date_epoch" "$(dirname "$0")/../packaging/chiddify.spec"
cp "$work/RPMS/x86_64/chiddify-$version-1.x86_64.rpm" "$output"
