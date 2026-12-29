#!/usr/bin/env bash
# Build build/chiddify_VERSION_amd64.deb and build/chiddify-VERSION-1.x86_64.rpm from build/chiddify and .core/. Needs podman.
# Run scripts/build.sh first. The packages always hold the pinned core, which is checked here.
set -euo pipefail
cd "$(dirname "$0")/.."

version=$(scripts/version.sh)
core=$(sed -n "s/^core\.version=//p" src/main/resources/chiddify.properties)
deb=chiddify_${version}_amd64.deb
rpm=chiddify-$version-1.x86_64.rpm
root=build/package
[[ -x build/chiddify ]] || { echo "build/chiddify is missing; run scripts/build.sh" >&2; exit 1; }

scripts/fetch-core.sh
[[ $(build/chiddify --version) == "chiddify $version with hiddify-core $core" ]] || {
	echo "build/chiddify is not this version; run scripts/build.sh" >&2
	exit 1
}

rm -rf "$root"
install -D -m 755 build/chiddify "$root/usr/bin/chiddify"
install -D -m 755 .core/hiddify-core "$root/usr/lib/chiddify/hiddify-core"
install -D -m 644 .core/libcronet.so "$root/usr/lib/chiddify/libcronet.so"
install -D -m 644 .core/LICENSE.md "$root/usr/share/doc/chiddify/hiddify-core-LICENSE.md"
sed "s/@CORE@/$core/g" packaging/copyright >"$root/usr/share/doc/chiddify/copyright"
install -D -m 644 -t "$root/usr/lib/systemd/user" packaging/chiddify-background.{service,timer}
mkdir "$root/usr/lib/systemd/user/timers.target.wants"
ln -s ../chiddify-background.timer "$root/usr/lib/systemd/user/timers.target.wants/"
install -m 644 packaging/chiddify-session.service "$root/usr/lib/systemd/user/"
mkdir "$root/usr/lib/systemd/user/default.target.wants"
ln -s ../chiddify-session.service "$root/usr/lib/systemd/user/default.target.wants/"
for page in first-connection links-and-subscriptions commands system-proxy; do
	install -m 644 "docs/$page.md" "$root/usr/share/doc/chiddify/"
done
find "$root" -type d -exec chmod 755 {} +
chmod 644 "$root/usr/share/doc/chiddify/copyright"

container() {
	podman run --rm --network=none --security-opt label=disable --volume "$PWD/build:/build" \
		--volume "$PWD:/src:ro" --env "SOURCE_DATE_EPOCH=$(git log -1 --format=%ct)" localhost/chiddify-build:2 "$@"
}
container /src/scripts/rpm.sh /build/package "$version" "$core" "/build/$rpm"

size=$(du -sk "$root" | cut -f1)
mkdir "$root/DEBIAN"
sed "s/@VERSION@/$version/; s/@SIZE@/$size/; s/@CORE@/$core/" packaging/control >"$root/DEBIAN/control"
install -m 755 packaging/postrm packaging/prerm "$root/DEBIAN/"
chmod 755 "$root/DEBIAN"
chmod 644 "$root/DEBIAN/control"
container dpkg-deb --root-owner-group --build /build/package "/build/$deb"
rm -rf "$root"
echo "build/$deb build/$rpm"
