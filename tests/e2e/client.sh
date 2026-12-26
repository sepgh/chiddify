#!/usr/bin/env bash
# The end-to-end test. Run it as a normal user on the machine under test, while servers.py runs elsewhere.
# usage: client.sh CHIDDIFY SERVER_HOST
# It uses its own files and its own unit, so an existing chiddify is not touched.
set -uo pipefail

chiddify=$1 host=$2
work=$(mktemp -d)
export XDG_CONFIG_HOME=$work/config XDG_STATE_HOME=$work/state XDG_CACHE_HOME=$work/cache CHIDDIFY_UNIT=chiddify-e2e
failed=0
# shellcheck disable=SC2329 # used by trap
cleanup() {
	"$chiddify" down >/dev/null 2>&1
	rm -rf "$work"
}
trap cleanup EXIT

# check NAME EXPECTED ACTUAL: the actual text must contain the expected one.
check() {
	if [[ $3 == *"$2"* ]]; then
		echo "ok    $1"
	else
		echo "FAIL  $1: expected \"$2\", got: $3"
		failed=1
	fi
}
page() { curl --silent --max-time 10 --proxy socks5h://127.0.0.1:2080 http://check.test/; }

check "status before" "3" "$("$chiddify" status >/dev/null; echo $?)"
check "add a subscription" 'Added 8 servers to "Test sub ✓".' "$("$chiddify" add "http://$host:19080/all" 2>"$work/err")"
check "rejected links are named" 'nouser' "$(cat "$work/err")"
check "usage and expiry" "3.0 MB of 10.0 GB, until 2030-03-1" "$("$chiddify" sub list)"
check "list" "8" "$("$chiddify" list | wc -l)"
check "piped output has no escapes" "0" "$("$chiddify" list | grep -c $'\e')"
check "test without a connection" "8" "$("$chiddify" test --all | grep -c ' ms ')"
check "no core is left after a test" "0" "$(pgrep -u "$UID" -f "$work" | wc -l)"
"$chiddify" use A-ws >/dev/null
check "connect" "Connected through A-ws." "$("$chiddify" up)"
for server in A-reality A-xhttp A-ws A-kcp B-reality B-xhttp B-ws B-kcp; do
	"$chiddify" use "$server" >/dev/null
	check "traffic through $server" "exit=${server:0:1}" "$(page)"
done
check "a real site" "200" "$(curl --silent --max-time 15 --output /dev/null --write-out '%{http_code}' --proxy http://127.0.0.1:2080 https://www.debian.org/)"
check "proxy variables" "exit=B" "$(eval "$("$chiddify" env)"; curl --silent --max-time 10 http://check.test/)"
check "status" '"server": "B-kcp"' "$("$chiddify" status --json)"
check "update while connected" '"Test sub ✓": 8 servers, 0 new, 0 gone.' "$("$chiddify" sub update 2>&1)"
pid=$(systemctl --user show chiddify-e2e -p MainPID --value)
echo "      core memory: $(awk '/^VmRSS/ {print $2}' "/proc/$pid/status") kB, chiddify processes: $(pgrep -cx chiddify)"
kill -9 "$pid"
sleep 5
check "the core comes back after a crash" "exit=B" "$(page)"
check "disconnect" "Disconnected." "$("$chiddify" down)"
check "no core is left" "0" "$(pgrep -u "$UID" -f "$work" | wc -l)"
check "automatic choice" "the fastest server" "$("$chiddify" use auto >/dev/null; "$chiddify" up)"
check "traffic when automatic" "exit=" "$(page)"
check "files are private" "600" "$(stat -c %a "$work/state/chiddify/state.json" "$work/state/chiddify/core/config.json" | sort -u)"
check "the user ID is not in the log" "0" "$("$chiddify" logs | grep -cE '[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}')"
exit "$failed"
