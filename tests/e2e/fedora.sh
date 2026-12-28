#!/usr/bin/env bash
# Run the package, update and interface tests in a Fedora container with systemd. Needs podman.
# usage: fedora.sh FEDORA_VERSION RPM XRAY
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd)
version=$1 package=$(realpath "$2") xray=$(realpath "$3")
image=localhost/chiddify-fedora:$version name=chiddify-fedora-$version-$$

podman build --quiet --tag "$image" --build-arg "VERSION=$version" --file "$here/Fedora.containerfile" "$here" >/dev/null
podman run --rm --detach --name "$name" --systemd=always --privileged --volume "$here/../..:/src:ro" \
	--volume "$package:/given/$(basename "$package"):ro" --volume "$xray:/given/xray:ro" "$image" >/dev/null
trap 'podman stop --time 5 "$name" >/dev/null' EXIT
inside() {
	podman exec --user tester --env XDG_RUNTIME_DIR=/run/user/1000 --workdir /home/tester "$name" bash -euc "$1"
}
for _ in {1..100}; do
	podman exec "$name" test -S /run/user/1000/bus && break
	sleep 0.2
done
inside 'head -1 /etc/fedora-release; systemctl --user show --property=Version; rpm --version'
inside '/src/tests/e2e/package.sh /given/*.rpm /given/xray'
inside 'mkdir program; cd program; rpm2cpio /given/*.rpm | cpio --extract --make-directories --quiet; /src/tests/e2e/terminal.py usr/bin/chiddify'
inside '/src/tests/e2e/update.sh /given/*.rpm'
echo "Fedora $version passed"
