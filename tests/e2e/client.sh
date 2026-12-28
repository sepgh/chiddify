#!/usr/bin/env bash
# The end-to-end test. Run it as a normal user on the machine under test, while servers.py runs elsewhere.
# usage: client.sh CHIDDIFY SERVER_HOST
# Needs curl and python3.
# It uses its own files and its own unit, so an existing chiddify is not touched.
set -uo pipefail

chiddify=$1 host=$2
work=$(mktemp -d)
export XDG_CONFIG_HOME=$work/config XDG_STATE_HOME=$work/state XDG_CACHE_HOME=$work/cache CHIDDIFY_UNIT=chiddify-e2e
failed=0
port=29080
mkdir -p "$work/config/chiddify"
echo "port = $port" >"$work/config/chiddify/settings.conf"
# shellcheck disable=SC2317,SC2329 # used by trap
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
page() { curl --silent --max-time 10 --proxy socks5h://127.0.0.1:$port http://check.test/; }

# udp HOST: send a UDP packet through the proxy, print the answer.
udp() {
	python3 - "$port" "$1" <<'PY'
import socket, struct, sys
tcp = socket.create_connection(("127.0.0.1", int(sys.argv[1])), 5)
tcp.sendall(b"\5\1\0")
assert tcp.recv(2) == b"\5\0"
tcp.sendall(b"\5\3\0\1" + bytes(6))
answer = tcp.recv(64)
assert answer[1] == 0, answer
udp = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
udp.settimeout(3)
name = sys.argv[2].encode()
packet = b"\0\0\0\3" + bytes([len(name)]) + name + struct.pack(">H", 19093) + b"ping"
for _ in range(3):
    udp.sendto(packet, ("127.0.0.1", struct.unpack(">H", answer[8:10])[0]))
    try:
        print(udp.recv(2048).split(b"exit=")[-1].join((b"exit=", b"")).decode())
        break
    except TimeoutError:
        pass
PY
}

check "status before" "3" "$("$chiddify" status >/dev/null; echo $?)"
check "add a subscription" 'servers to "Test sub ✓".' "$("$chiddify" add "http://$host:19080/all" 2>"$work/err")"
mapfile -t servers < <("$chiddify" list --json | python3 -c 'import json, sys; [print(s["name"]) for s in json.load(sys.stdin)]')
count=${#servers[@]}
check "every kind of server was imported" "yes" "$( ((count >= 16)) && echo yes || echo "only $count")"
check "rejected links are named" 'nouser' "$(cat "$work/err")"
check "usage and expiry" "3.0 MB of 10.0 GB, until 2030-03-1" "$("$chiddify" sub list)"
check "list" "$count" "$("$chiddify" list | wc -l)"
check "piped output has no escapes" "0" "$("$chiddify" list | grep -c $'\e')"
tested=$("$chiddify" test --all)
check "test without a connection" "$count of $count" "$(grep -c ' ms ' <<<"$tested") of $count: $(grep -v ' ms ' <<<"$tested")"
check "no core is left after a test" "0" "$(pgrep -u "$UID" -f "$work" | wc -l)"
"$chiddify" use A-ws >/dev/null
check "connect" "Connected through A-ws." "$("$chiddify" up)"
for server in "${servers[@]}"; do
	"$chiddify" use "$server" >/dev/null
	check "traffic through $server" "exit=${server:0:1}" "$(page)"
	check "UDP through $server" "exit=${server:0:1} ping" "$(udp check.test 2>&1)"
done
"$chiddify" use B-kcp >/dev/null
check "a real site" "200" "$(curl --silent --max-time 15 --output /dev/null --write-out '%{http_code}' --proxy http://127.0.0.1:$port https://www.debian.org/)"
check "proxy variables" "exit=B" "$(eval "$("$chiddify" env)"; curl --silent --max-time 10 http://check.test/)"
check "status" '"server": "B-kcp"' "$("$chiddify" status --json)"
check "update while connected" '"Test sub ✓": '"$count"' servers, 0 new, 0 gone.' "$("$chiddify" sub update 2>&1)"
pid=$(systemctl --user show chiddify-e2e -p MainPID --value)
echo "      core memory: $(awk '/^VmRSS/ {print $2}' "/proc/$pid/status") kB, chiddify processes: $(pgrep -cx chiddify)"
# 0 means that it is not running, and "kill 0" would end this script.
((pid > 1)) && kill -9 "$pid"
sleep 5
check "the core comes back after a crash" "exit=B" "$(page)"
# The test server answers for this name, so that only the rule can stop it. A timeout (28) is not a block.
ads() {
	curl --silent --max-time 5 --proxy socks5h://127.0.0.1:$port http://pagead2.googlesyndication.com/
	local code=$?
	((code == 0)) || echo "curl: $code"
}
check "an advertising name without a rule" "exit=B" "$(ads)"
echo "block ads" >"$work/config/chiddify/rules.conf"
check "a ready-made list" "Loaded 1 rule list" "$("$chiddify" restart)"
sleep 1
site() { curl --silent --max-time 15 --output /dev/null --write-out '%{http_code}' --proxy socks5h://127.0.0.1:$port "$1"; }
blocked=$(ads)
check "it blocks" "yes" "$([[ $blocked == "curl: "* && $blocked != "curl: 28" ]] && echo yes || echo "$blocked")"
check "and nothing else" "200" "$(site https://www.debian.org/)"
rm "$work/config/chiddify/rules.conf"
"$chiddify" restart >/dev/null
check "without the rule again" "exit=B" "$(ads)"
for fragment in records packets; do
	echo -e "port = $port\nfragment = $fragment" >"$work/config/chiddify/settings.conf"
	"$chiddify" restart >/dev/null
	for server in A-reality A-xhttp C-trojan C-grpc C-anytls; do
		"$chiddify" use "$server" >/dev/null
		check "$fragment, $server" "exit=${server:0:1}" "$(page)"
	done
done
echo "port = $port" >"$work/config/chiddify/settings.conf"
for server in "${servers[@]}"; do
	"$chiddify" share "$server"
done >"$work/shared" 2>&1
check "every server has a link" "$count links" "$(grep -c '://' "$work/shared") links"
check "the same servers" "0 new" "$(XDG_STATE_HOME=$work/state2 "$chiddify" add "$work/shared" >/dev/null 2>&1
	diff <(XDG_STATE_HOME=$work/state2 "$chiddify" list --json | grep -E '"(name|type|transport|host|port)"') \
		<("$chiddify" list --json | grep -E '"(name|type|transport|host|port)"') | wc -l) new"
check "a QR code" "▀" "$("$chiddify" share A-ws --qr)"
check "disconnect" "Disconnected." "$("$chiddify" down)"
check "no core is left" "0" "$(pgrep -u "$UID" -f "$work" | wc -l)"
check "automatic choice" "the fastest server" "$("$chiddify" use auto >/dev/null; "$chiddify" up)"
check "traffic when automatic" "exit=" "$(page)"
check "files are private" "600" "$(stat -c %a "$work/state/chiddify/state.json" "$work/state/chiddify/core/config.json" | sort -u)"
check "the user ID is not in the log" "0" "$("$chiddify" logs | grep -cE '[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}')"
exit "$failed"
