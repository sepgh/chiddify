#!/usr/bin/env bash
# Build the native program into build/chiddify, inside a Debian 13 container. Needs podman.
# The tests run outside, with: mvn test
set -euo pipefail
cd "$(dirname "$0")/.."

IMAGE=localhost/chiddify-build:2

podman image exists "$IMAGE" || podman build --tag "$IMAGE" --file scripts/Containerfile scripts
mkdir -p build
podman volume exists chiddify-maven || podman volume create chiddify-maven >/dev/null
podman run --rm --security-opt label=disable \
	--volume "$PWD:/src:ro" --volume "$PWD/build:/out" --volume chiddify-maven:/root/.m2 \
	"$IMAGE" sh -euc '
		mkdir /work
		cp -r /src/pom.xml /src/src /work/
		cd /work
		mvn --batch-mode --quiet -Dmaven.test.skip=true package
		native-image -jar target/chiddify.jar -o /out/chiddify
	'
ls -l build/chiddify
