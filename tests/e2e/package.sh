#!/usr/bin/env bash
# Install the package, run the end-to-end test with it, reinstall it while connected, and remove it.
# usage: package.sh DEB XRAY [SERVER_HOST]
# Changes this system with sudo, so run it in a VM or on a CI runner. With SERVER_HOST, servers.py already
# runs there; otherwise it is started here.
set -euo pipefail

here=$(cd "$(dirname "$0")" && pwd)
deb=$(realpath "$1") xray=$2 host=${3:-127.0.0.2}
export XDG_STATE_HOME=${XDG_STATE_HOME:-$HOME/.local/state}

if [[ $(dpkg-query --show --showformat='${db:Status-Status}' chiddify 2>/dev/null) == installed ]]; then
	echo "chiddify is already installed here; remove it first" >&2
	exit 1
fi
sudo apt-get install --yes --quiet "$deb" >/dev/null
[[ $(command -v chiddify) == /usr/bin/chiddify ]]
chiddify --version
pin=$(sed -n 's/^core\.program\.sha256=//p' "$here/../../src/main/resources/chiddify.properties" 2>/dev/null || true)
if [[ -n $pin ]]; then
	echo "$pin  /usr/lib/chiddify/hiddify-core" | sha256sum --check
fi
# "doctor" also compares the installed core with the one this version was tested with.
unset CHIDDIFY_CORE
chiddify doctor

if [[ $# -lt 3 ]]; then
	work=$(mktemp -d)
	"$here/servers.py" "$xray" /usr/lib/chiddify/hiddify-core "$work/servers" "$host" "$host" >"$work/ready" &
	servers=$!
	trap 'kill "$servers"; wait "$servers" 2>/dev/null || true; rm -rf "$work"' EXIT
	until grep -s ready "$work/ready"; do
		kill -0 "$servers"
		sleep 0.5
	done
fi
"$here/client.sh" /usr/bin/chiddify "$host"

echo "== reinstall while connected"
export CHIDDIFY_UNIT=chiddify-package
export XDG_STATE_HOME=${work:=$(mktemp -d)}/state XDG_CONFIG_HOME=$work/config
chiddify add "http://$host:19080/all" >/dev/null 2>&1
chiddify use A-ws >/dev/null
chiddify up
before=$(systemctl --user show "$CHIDDIFY_UNIT" -p MainPID --value)
sudo apt-get install --yes --quiet --reinstall "$deb" >/dev/null
[[ $(systemctl --user show "$CHIDDIFY_UNIT" -p MainPID --value) == "$before" ]]
[[ $(curl --silent --max-time 10 --proxy http://127.0.0.1:2080 http://check.test/) == exit=A ]]
chiddify restart
[[ $(curl --silent --max-time 10 --proxy http://127.0.0.1:2080 http://check.test/) == exit=A ]]
chiddify down

echo "== remove"
sudo apt-get remove --yes --quiet chiddify >/dev/null
[[ ! -e /usr/bin/chiddify && ! -e /usr/lib/chiddify ]]
[[ -s $XDG_STATE_HOME/chiddify/state.json ]]
echo "package test passed"
