#!/usr/bin/env bash
# Build build/chiddify_VERSION_amd64.deb from build/chiddify and .core/. Needs podman.
# Run scripts/build.sh first. The package always holds the pinned core, which is checked here.
set -euo pipefail
cd "$(dirname "$0")/.."

version=$(scripts/version.sh)
core=$(sed -n "s/^core\.version=//p" src/main/resources/chiddify.properties)
deb=chiddify_${version}_amd64.deb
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
for page in first-connection links-and-subscriptions commands; do
	install -m 644 "docs/$page.md" "$root/usr/share/doc/chiddify/"
done
size=$(du -sk "$root" | cut -f1)
mkdir "$root/DEBIAN"
sed "s/@VERSION@/$version/; s/@SIZE@/$size/; s/@CORE@/$core/" packaging/control >"$root/DEBIAN/control"
install -m 755 packaging/postrm "$root/DEBIAN/postrm"
find "$root" -type d -exec chmod 755 {} +
chmod 644 "$root/usr/share/doc/chiddify/copyright" "$root/DEBIAN/control"

podman run --rm --network=none --security-opt label=disable --volume "$PWD/build:/build" \
	--env "SOURCE_DATE_EPOCH=$(git log -1 --format=%ct)" localhost/chiddify-build:1 \
	dpkg-deb --root-owner-group --build /build/package "/build/$deb"
rm -rf "$root"
echo "build/$deb"
