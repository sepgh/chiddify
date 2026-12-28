#!/usr/bin/env bash
# Run the end-to-end tests in a container with systemd, which leaves this system as it is. Needs podman.
# usage: container.sh debian|fedora VERSION PACKAGE XRAY [TEST...]
# The tests: package, terminal, update, service. Without a name, all of them.
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd)
system=$1 version=$2 package=$(realpath "$3") xray=$(realpath "$4")
shift 4
[[ $# -gt 0 ]] || set -- package terminal update service
image=localhost/chiddify-$system:$version name=chiddify-$system-$version-$$

podman build --quiet --tag "$image" --build-arg "VERSION=$version" --file "$here/$system.containerfile" "$here" >/dev/null
podman network create "$name" >/dev/null
# shellcheck disable=SC2317,SC2329 # used by trap
cleanup() {
	podman stop --time 3 "$name" >/dev/null 2>&1 || true
	podman stop --time 3 "$name-servers" >/dev/null 2>&1 || true
	podman network rm "$name" >/dev/null || true
}
trap cleanup EXIT
common=(--rm --detach --security-opt label=disable --network "$name" --volume "$here/../..:/src:ro" --volume "$xray:/given/xray:ro"
	--volume "$(dirname "$package"):/packages:ro")
podman run --name "$name" --systemd=always --privileged "${common[@]}" "$image" >/dev/null
inside() {
	podman exec --user tester --env USER=tester --env XDG_RUNTIME_DIR=/run/user/1000 --workdir /home/tester "$name" \
		bash -euc "$1"
}
for _ in {1..100}; do
	podman exec "$name" test -S /run/user/1000/bus && break
	sleep 0.2
done
# shellcheck disable=SC2016 # expanded inside
inside '. /etc/os-release; echo "$PRETTY_NAME"; systemctl --user show --property=Version'
file=/packages/$(basename "$package")
unpack="rpm2cpio $file | cpio --extract --make-directories --quiet"
[[ $system == fedora ]] || unpack="dpkg-deb --extract $file ."

for test in "$@"; do
	echo "=== $test"
	case $test in
	package) inside "/src/tests/e2e/package.sh $file /given/xray" ;;
	terminal) inside "mkdir program; cd program; $unpack; /src/tests/e2e/terminal.py usr/bin/chiddify" ;;
	update) inside "/src/tests/e2e/update.sh $file" ;;
	service)
		# On a machine of their own, so that TUN does not take the servers' traffic.
		podman run --name "$name-servers" "${common[@]}" "$image" bash -c "mkdir /work; cd /work; $unpack
			address=\$(hostname --ip-address | cut -d' ' -f1)
			exec python3 /src/tests/e2e/servers.py /given/xray /work/usr/lib/chiddify/hiddify-core /work/servers \$address 0.0.0.0" >/dev/null
		for _ in {1..60}; do
			ready=$(podman logs "$name-servers" 2>&1 | sed -n 's#^ready.*http://\([^:]*\):.*#\1#p' || true)
			[[ -z $ready ]] || break
			sleep 1
		done
		[[ -n $ready ]] || { echo "the servers did not start" >&2; exit 1; }
		inside "/src/tests/e2e/service.sh $file $ready"
		;;
	*)
		echo "there is no test $test" >&2
		exit 2
		;;
	esac
done
echo "$system $version passed"
