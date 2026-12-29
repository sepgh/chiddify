#!/usr/bin/env bash
# Test "chiddify update" for real: update, refuse bad updates, and return to the version before.
# usage: update.sh PACKAGE
# Changes this system with sudo, so run it in a VM or on a CI runner, where chiddify is not installed.
#
# The owner's key cannot sign test releases. So this makes two copies of the package that differ from it only in
# the text of the built-in key and address, and one of them also in its version.
set -euo pipefail

here=$(cd "$(dirname "$0")" && pwd)
given=$(realpath "$1")
describe=$here/describe.sh
[[ -x $describe ]] || describe=$here/../../scripts/describe.sh
# shellcheck source=tests/e2e/system.sh
source "$here/system.sh"
work=$(mktemp -d -p /var/tmp)
export XDG_CONFIG_HOME=$work/config XDG_STATE_HOME=$work/state XDG_CACHE_HOME=$work/cache CHIDDIFY_UNIT=chiddify-update
unset CHIDDIFY_CORE
server=
# shellcheck disable=SC2317,SC2329 # used by trap
cleanup() {
	chiddify down >/dev/null 2>&1 || true
	[[ $kind == rpm ]] || sudo dpkg --purge --force-remove-reinstreq chiddify-test-broken >/dev/null 2>&1 || true
	[[ -z $server ]] || kill "$server" 2>/dev/null || true
	rm -rf "$work"
}
trap cleanup EXIT

fail() {
	echo "FAIL  $1"
	exit 1
}
# refused NAME CODE TEXT COMMAND...: the command must fail in this way, and leave the installed version alone.
refused() {
	local name=$1 code=$2 text=$3 output status=0
	shift 3
	output=$("$@" 2>&1 </dev/null) || status=$?
	[[ $status == "$code" && $output == *"$text"* ]] || fail "$name: code $status: $output"
	[[ $(installed) == "$old" ]] || fail "$name: $(installed) is installed"
	echo "ok    $name"
}
# tamper FILE: change one byte. A fixed new value would change nothing when the byte has it already.
tamper() {
	python3 -I - "$1" <<'PY'
import sys
with open(sys.argv[1], "r+b") as file:
    file.seek(5_000_000)
    old = file.read(1)
    file.seek(5_000_000)
    file.write(bytes([old[0] ^ 255]))
PY
}

port=19099
old=$(package_version "$given")
new=${old//[0-9]/9}
openssl genpkey -algorithm ed25519 -out "$work/key.pem"
public=$(openssl pkey -in "$work/key.pem" -pubout -outform DER | base64 --wrap=0)

# release VERSION: publish a copy of the package with this version.
release() {
	local version=$1 place=$work/site/r/download/v$1 root=$work/root
	mkdir -p "$place"
	if [[ $kind == deb ]]; then
		dpkg-deb --raw-extract "$given" "$root"
	else
		mkdir "$root"
		(cd "$root" && rpm2cpio "$given" | cpio --extract --make-directories --preserve-modification-time --quiet)
	fi
	python3 -I - "$root/usr/bin/chiddify" "$old" "$version" "$public" "http://127.0.0.1:$port/r" <<'PY'
import re, sys
path, old, version, public, url = sys.argv[1:]
data = open(path, "rb").read()
start = data.index(f"version={old}\n# The one hiddify-core".encode())
end = data.index(b"update.spare.key=", start)
text = data[start:end]
new = text.replace(f"version={old}\n".encode(), f"version={version}\n".encode(), 1)
new = re.sub(rb"(?m)^update\.key=.*$", b"update.key=" + public.encode(), new)
before = re.search(rb"(?m)^update\.url=(.*)$", new)[1]
# The text cannot grow or shrink, so slashes fill the space.
new = new.replace(before, url[:-2].encode() + b"/" * (len(before) - len(url) + 1) + b"r")
assert len(new) == len(text) and new != text
open(path, "wb").write(data[:start] + new + data[end:])
PY
	if [[ $kind == deb ]]; then
		sed -i "s/^Version: .*/Version: $version/" "$root/DEBIAN/control"
		dpkg-deb --root-owner-group -Zgzip -z1 --build "$root" "$place/$(package_name "$version")" >/dev/null
	else
		"$here/../../scripts/rpm.sh" "$root" "$version" 6.2.1 "$place/$(package_name "$version")" 1
	fi
	rm -rf "$root"
	# A release has a package of the other kind too, which must not matter here.
	for other in "chiddify_${version}_amd64.deb" "chiddify-$version-1.x86_64.rpm"; do
		[[ -e $place/$other ]] || echo "for another system" >"$place/$other"
	done
	printf -- '- Notes of %s\n' "$version" >"$work/notes"
	"$describe" "$place" "$version" 6.2.1 "$work/notes" "$work/key.pem"
}
release "$old"
release "$new"
latest=$work/site/r/latest/download
mkdir -p "$latest"
cp "$work/site/r/download/v$old/"release.json* "$latest/"
python3 -I - "$port" "$work/site" <<'PY' &
import functools, http.server, re, sys
class Handler(http.server.SimpleHTTPRequestHandler):
    def translate_path(self, path):
        return super().translate_path(re.sub("/+", "/", path))
    def log_message(self, *args):
        pass
http.server.ThreadingHTTPServer(("127.0.0.1", int(sys.argv[1])),
                                functools.partial(Handler, directory=sys.argv[2])).serve_forever()
PY
server=$!

echo "== $old is installed, and $new comes out"
install_package "$work/site/r/download/v$old/$(package_name "$old")"
[[ $(chiddify update) == "chiddify $old is the newest version." ]] || fail "newest"
cp "$work/site/r/download/v$new/"release.json* "$latest/"
[[ $(chiddify update --check --json | python3 -c 'import json, sys; r = json.load(sys.stdin); print(r["update"], r["newest"])') == "True $new" ]] || fail "check"
echo "ok    check"

package=$work/site/r/download/v$new/$(package_name "$new")
refused "no question without a terminal" 1 "add --yes" chiddify update
cp "$latest/release.json" "$work/good.json"
sed -i 's/Notes/Other/' "$latest/release.json"
refused "a changed description" 1 "not signed by chiddify's owner" chiddify update --yes
cp "$work/good.json" "$latest/release.json"
cp "$package" "$work/good.package"
tamper "$package"
refused "a changed package" 1 "not the one that was signed" chiddify update --yes
cp "$work/good.package" "$package"

mkdir "$work/bin"
printf '#!/bin/sh\nexit 1\n' >"$work/bin/sudo"
chmod +x "$work/bin/sudo"
refused "sudo says no" 4 "sudo did not allow it" env PATH="$work/bin:$PATH" chiddify update --yes

# What the root part gets may have been changed after the first check.
mkdir "$work/swapped"
cp "$work/cache/chiddify/update/"* "$work/swapped/"
tamper "$work/swapped/$(package_name "$new")"
refused "a package swapped before the root part" 5 "not the one that was signed" \
	sudo /usr/bin/chiddify update-as-root install "$work/swapped" "$new"
refused "the root part without root" 2 "this is a part of" chiddify update-as-root install "$work/swapped" "$new"
refused "nothing to return to" 1 "no earlier version" chiddify update --rollback --yes

if [[ $kind == deb ]]; then
	# apt reports a failure at every installation while some other package is broken.
	mkdir -p "$work/broken/DEBIAN"
	printf 'Package: chiddify-test-broken\nVersion: 1\nArchitecture: all\nMaintainer: test <test@example.com>\nDescription: broken\n' \
		>"$work/broken/DEBIAN/control"
	printf '#!/bin/sh\nexit 1\n' >"$work/broken/DEBIAN/postinst"
	chmod 755 "$work/broken/DEBIAN" "$work/broken/DEBIAN/postinst"
	dpkg-deb --root-owner-group --build "$work/broken" "$work/broken.deb" >/dev/null
	sudo dpkg --install "$work/broken.deb" >/dev/null 2>&1 || true
fi

echo "== update through the connection, answer the question, and press Ctrl-C while it installs"
chiddify add 'vless://11111111-2222-3333-4444-555555555555@127.0.0.2:9?security=none&type=tcp#none' >/dev/null
chiddify mode direct >/dev/null
chiddify up >/dev/null
core=$(systemctl --user show "$CHIDDIFY_UNIT" -p MainPID --value)
installing="Unpacking chiddify"
[[ $kind == deb ]] || installing="Preparing packages"
python3 -I - "$work/output" "$installing" <<'PY' || { cat "$work/output"; fail "update"; }
import os, pty, sys
child, terminal = pty.fork()
if child == 0:
    os.execvp("chiddify", ["chiddify", "update"])
seen, waiting = b"", [(b"[y/N]", b"y\n"), (sys.argv[2].encode(), b"\x03")]
while True:
    try:
        part = os.read(terminal, 4096)
    except OSError:
        break
    if not part:
        break
    seen += part
    if waiting and waiting[0][0] in seen:
        os.write(terminal, waiting.pop(0)[1])
open(sys.argv[1], "wb").write(seen)
sys.exit(os.waitstatus_to_exitcode(os.waitpid(child, 0)[1]) or len(waiting))
PY
grep -q "Notes of $new" "$work/output" || fail "the notes are missing"
[[ $kind == rpm ]] || grep -q "a problem with another package" "$work/output" || fail "the broken package is not mentioned"
grep -q "chiddify restart" "$work/output" || fail "the restart is not mentioned"
[[ $(installed) == "$new" && $(chiddify --version) == "chiddify $new with"* ]] || fail "$(installed) is installed"
[[ $(systemctl --user show "$CHIDDIFY_UNIT" -p MainPID --value) == "$core" ]] || fail "the connection was interrupted"
[[ -z $(ls "$work/cache/chiddify/update") ]] || fail "the download was left behind"
[[ $(stat -c '%U %a' /var/lib/chiddify "/var/lib/chiddify/$new" | sort -u) == "root 755" ]] || fail "the store's rights"
chiddify doctor >/dev/null
chiddify down >/dev/null
echo "ok    $new is installed, the connection stayed"

echo "== return without a network"
kill "$server"
server=
chiddify update --rollback --yes
[[ $(installed) == "$old" && $(chiddify --version) == "chiddify $old with"* ]] || fail "$(installed) is installed"
[[ $kind == rpm ]] || sudo dpkg --purge chiddify-test-broken >/dev/null
refused "an unreachable site" 1 "cannot reach the site" chiddify update
purge_package
[[ ! -e /var/lib/chiddify && ! -e /usr/bin/chiddify ]] || fail "something is left after purge"
echo "update test passed"
