#!/usr/bin/env bash
# Test the system service and TUN: install it, take all traffic, undo, crash, boot, and remove it.
# usage: service.sh PACKAGE SERVER_HOST
# Changes this system and its network with sudo, so run it in a VM or a container, as a user who may use sudo without
# a password. servers.py must run on another machine: TUN would send a local server's own traffic back to it.
set -uo pipefail

here=$(cd "$(dirname "$0")" && pwd)
package=$(realpath "$1") host=$2
unset CHIDDIFY_UNIT CHIDDIFY_CORE XDG_STATE_HOME XDG_CONFIG_HOME
# shellcheck source=tests/e2e/system.sh
source "$here/system.sh"
[[ ! -e $HOME/.local/state/chiddify && ! -e $HOME/.config/chiddify ]] || {
	echo "this user has chiddify data already" >&2
	exit 1
}
failed=0
# shellcheck disable=SC2317,SC2329 # used by trap
cleanup() {
	[[ -z $(installed) ]] || purge_package
	rm -rf "$HOME/.local/state/chiddify" "$HOME/.config/chiddify"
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
# The servers answer for this address themselves, and nobody else on the internet has it.
direct() { curl --noproxy '*' --silent --max-time "${1:-8}" http://203.0.113.7/ || echo "no answer"; }
proxied() { curl --silent --max-time 8 --proxy socks5h://127.0.0.1:2080 http://check.test/ || echo "no answer"; }
main() { systemctl show chiddify.service -p "$1" --value; }
leftovers() { echo "$(ip rule | grep -c 2022) rules, $(ip -br link | grep -c chiddify) interfaces"; }
# until SECONDS COMMAND...: wait until the command works.
until_true() {
	local end=$((SECONDS + $1))
	shift
	until "$@" >/dev/null 2>&1; do
		((SECONDS < end)) || return 1
		sleep 0.5
	done
}

install_package "$package"
mkdir -p "$HOME/.config/chiddify"
chiddify add "http://$host:19080/all" >/dev/null 2>&1
chiddify use A-ws >/dev/null
echo "== the service"
check "connect without the service" "Connected through A-ws" "$(chiddify up)"
check "TUN needs the service" "nobody can answer" "$(chiddify tun on 2>&1 </dev/null)"
check "install while connected" "You are connected through it" "$(chiddify service install 2>&1)"
check "the old service is gone" "inactive" "$(systemctl --user is-active chiddify.service)"
pid=$(main MainPID)
check "the core runs as the user" "$USER" "$(ps -o user:32= -p "$pid")"
check "its only right is the network" "0000000000001000" "$(sed -n 's/^CapEff:\t//p' "/proc/$pid/status")"
check "it cannot get more" "0000000000001000" "$(sed -n 's/^CapBnd:\t//p' "/proc/$pid/status")"
check "traffic" "exit=A" "$(proxied)"
check "no TUN yet" "no answer" "$(direct 3)"
check "restart without a password" "Connected" "$(chiddify restart 2>&1)"
check "another unit is refused" "code 1" "$(systemctl --no-ask-password start chiddify-boot.service >/dev/null 2>&1; echo "code $(($? > 0))")"
check "still connected" "exit=A" "$(proxied)"
check "logs" "code 0" "$(chiddify logs >/dev/null; echo "code $?")"
check "doctor" "system service, connected" "$(chiddify doctor)"

echo "== TUN"
check "turn it on" "TUN stays on" "$(chiddify tun on --yes 2>&1)"
check "traffic of a program without a proxy" "exit=A" "$(direct)"
check "the proxy still works" "exit=A" "$(proxied)"
check "status" '"tun": true' "$(chiddify status --json)"
if systemctl is-active --quiet systemd-resolved; then
	# It asks the name servers of each interface around the tunnel, unless the tunnel has one.
	check "the tunnel has a name server" "172.19.0.2" "$(resolvectl dns chiddify0)"
	check "names go into the tunnel" "link: chiddify0" "$(resolvectl query --cache=no --legend=no www.debian.org 2>&1)"
	check "nobody else may change name servers" "denied" "$(resolvectl --no-ask-password dns chiddify0 192.0.2.1 2>&1 || echo denied)"
	check "it still has it" "172.19.0.2" "$(resolvectl dns chiddify0)"
	echo "== the service of an older version"
	sudo python3 - <<'PY'
import pathlib, re
rules = pathlib.Path("/etc/polkit-1/rules.d/50-chiddify.rules")
text = rules.read_text()
rules.write_text(re.sub(r"    // The core tells.*?\n    }\n", "", text, flags=re.S))
assert "resolve1" not in rules.read_text()
unit = pathlib.Path("/etc/systemd/system/chiddify.service")
unit.write_text(re.sub(r"# Rule 2.*\n", "", unit.read_text()))
PY
	sudo systemctl daemon-reload
	sleep 1
	check "the problem is reported" "renew it with: chiddify service install" "$(chiddify restart 2>&1)"
	check "the doctor sees it" "names are looked up outside the tunnel" "$(chiddify doctor 2>&1)"
	chiddify tun off >/dev/null 2>&1
	check "TUN renews the service" "TUN stays on" "$(chiddify tun on --yes 2>&1)"
	check "and names go into the tunnel again" "172.19.0.2" "$(resolvectl dns chiddify0)"
	check "nothing to report" "0" "$(chiddify restart 2>&1 | grep -c "outside the tunnel")"
fi
chiddify use B-ws >/dev/null
check "another server" "exit=B" "$(direct)"
# A site on the internet can fail for reasons of its own. So the same address is also tried around the tunnel: when it
# answers there, the tunnel is at fault. When it does not, another site has to do.
card=$(ip route show default table main | sed -n 's/.* dev \([^ ]*\).*/\1/p' | head -n 1)
names="no site answered"
for name in www.debian.org www.kernel.org www.python.org example.com; do
	address=$(getent ahostsv4 "$name" | awk 'NR == 1 { print $1 }')
	fetch() {
		curl --noproxy '*' --silent --max-time 8 --output /dev/null --resolve "$name:443:$address" \
			--write-out '%{http_code} connect %{time_connect} total %{time_total} %{errormsg}' "$@" "https://$name/"
	}
	tunnel=$(fetch)
	[[ $tunnel != [23]* ]] || { names="fine"; break; }
	around=$(fetch --interface "$card")
	echo "      $name at ${address:-no address}: through the tunnel $tunnel; around it $around"
	chiddify logs | grep -v -e '/kcp:' | tail -n 8 | cut -c1-220 | sed 's/^/      /'
	[[ -n $address && $around != [23]* ]] || { names="$name only fails through the tunnel"; break; }
done
check "names" "fine" "$names"
check "no IPv6 addresses" "none" "$(python3 -c '
import socket
try: print(socket.getaddrinfo("www.debian.org", 443, socket.AF_INET6))
except socket.gaierror: print("none")')"
check "the local network" "answer" "$(curl --noproxy '*' --silent --max-time 5 "http://$host:19080/all" >/dev/null && echo answer)"
check "test servers meanwhile" " ms " "$(chiddify test B-kcp)"
echo "direct ip 203.0.113.7" >"$HOME/.config/chiddify/rules.conf"
chiddify restart >/dev/null
check "a rule for direct traffic" "no answer" "$(direct 3)"
rm "$HOME/.config/chiddify/rules.conf"
chiddify restart >/dev/null
check "TUN stays after a restart" "exit=B" "$(direct)"
kill -9 "$(main MainPID)"
sleep 0.3
check "the network after a crash" "answer" "$(curl --noproxy '*' --silent --max-time 5 "http://$host:19080/all" >/dev/null && echo answer)"
sleep 4
check "TUN comes back after a crash" "exit=B" "$(direct)"
chiddify down >/dev/null
check "nothing is left after disconnecting" "0 rules, 0 interfaces" "$(leftovers)"
check "turn it off" "TUN is off" "$(chiddify tun off)"

echo "== nobody confirms"
chiddify tun on --yes >/dev/null 2>&1
# TUN was confirmed before, which must not bring it back.
chiddify down >/dev/null
python3 -I - <<'PY'
import os, pty, time
child, terminal = pty.fork()
if child == 0:
    os.execvp("chiddify", ["chiddify", "tun", "on"])
seen = b""
while b"Keep it?" not in seen:
    seen += os.read(terminal, 4096)
# The whole program is gone, as when the computer cannot be reached any more.
os.kill(child, 9)
os.waitpid(child, 0)
PY
check "TUN is on at first" "exit=B" "$(direct)"
until_true 40 bash -c '! ip -br link | grep -q chiddify'
until_true 15 bash -c 'chiddify status'
check "TUN went off by itself" "0 rules, 0 interfaces" "$(leftovers)"
check "the proxy goes on" "exit=B" "$(proxied)"
check "TUN is not remembered" "off" "$(chiddify service status | grep TUN)"

echo "== a mistake in the settings"
chiddify tun on --yes >/dev/null 2>&1
echo "nonsense = 1" >"$HOME/.config/chiddify/settings.conf"
check "TUN off reports it" "nonsense" "$(chiddify tun off 2>&1)"
check "and the network is free" "0 rules, 0 interfaces" "$(leftovers)"
rm "$HOME/.config/chiddify/settings.conf"

echo "== boot"
chiddify down >/dev/null
sudo systemctl start chiddify-boot.service
check "not at boot unless asked" "Not connected" "$(chiddify status)"
echo "at_boot = yes" >>"$HOME/.config/chiddify/settings.conf"
sudo systemctl start chiddify-boot.service
check "at boot" "exit=B" "$(proxied)"

echo "== updates in the background"
check "the timer" "active" "$(systemctl --user is-active chiddify-background.timer)"
# The timer may start a run at any moment now. "systemctl start" would only join that one, which has read the old state.
systemctl --user stop chiddify-background.timer chiddify-background.service
python3 - <<'PY'
import json, pathlib
file = pathlib.Path.home() / ".local/state/chiddify/state.json"
state = json.loads(file.read_text())
for profile in state["profiles"]:
    profile["checked"] = 1
file.write_text(json.dumps(state))
PY
check "a run" "success" "$(systemctl --user start chiddify-background.service && echo success)"
check "a subscription that is due" "yes" "$(python3 -c '
import json, pathlib
state = json.loads((pathlib.Path.home() / ".local/state/chiddify/state.json").read_text())
print("yes" if all(p["checked"] > 1 for p in state["profiles"]) else "no")')"

echo "== the system proxy"
rm "$HOME/.config/chiddify/settings.conf"
gnome() { gsettings get "org.gnome.system.proxy$1" "$2"; }
kde() { kreadconfig6 --file kioslaverc --group "Proxy Settings" --key "$1"; }
desktop() { echo "$(gnome "" mode) $(gnome .socks host):$(gnome .socks port) $(gnome .https port) KDE $(kde ProxyType) $(kde socksProxy)"; }
# like_a_browser: what a program gets that follows the desktop's setting, and nothing else.
like_a_browser() {
	local through=(--noproxy '*')
	[[ $(gnome "" mode) != "'manual'" ]] || through=(--proxy "http://$(gnome .http host | tr -d "'"):$(gnome .http port)")
	curl "${through[@]}" --silent --max-time 5 http://203.0.113.7/ || echo "no answer"
}
on="'manual' '127.0.0.1':2080 2080 KDE 1 socks://127.0.0.1 2080"
chiddify restart >/dev/null
gsettings set org.gnome.system.proxy.socks host old.test
kwriteconfig6 --file kioslaverc --group "Proxy Settings" --key socksProxy "socks://old.test 1080"
gsettings set org.gnome.system.proxy.socks port 1080
before=$(desktop)
check "both off" "no answer no answer" "$(like_a_browser) $(direct 3)"
check "only the system proxy" "The system proxy is on" "$(chiddify system-proxy on 2>&1)"
check "the desktop's setting" "$on" "$(desktop)"
check "only programs that follow it" "exit=B no answer" "$(like_a_browser) $(direct 3)"
check "both on" "TUN stays on" "$(chiddify tun on --yes 2>&1)"
check "every program" "exit=B exit=B" "$(like_a_browser) $(direct)"
check "status of both" '"tun": true "system_proxy": true' "$(chiddify status --json | grep -E '"(tun|system_proxy)"' | tr -d ',\n' | tr -s ' ')"
check "only TUN" "The system proxy is off" "$(chiddify system-proxy off 2>&1)"
check "the old setting is back" "$before" "$(desktop)"
check "TUN goes on" "exit=B" "$(direct)"
chiddify system-proxy on >/dev/null
check "TUN off again" "TUN is off" "$(chiddify tun off)"
check "the system proxy goes on" "exit=B no answer" "$(like_a_browser) $(direct 3)"
check "doctor" "the system proxy is on" "$(chiddify doctor)"
chiddify down >/dev/null
check "nothing points to a proxy that is off" "$before" "$(desktop)"
chiddify up >/dev/null
check "it comes back with the connection" "$on" "$(desktop)"
echo "port = 2090" >"$HOME/.config/chiddify/settings.conf"
chiddify restart >/dev/null
check "another port" "'127.0.0.1':2090 2090" "$(desktop)"
rm "$HOME/.config/chiddify/settings.conf"
chiddify restart >/dev/null
# As after a power cut: the setting is there, and the connection is not.
sudo systemctl stop chiddify.service
check "a dead proxy is reported" "still sends its programs" "$(chiddify doctor 2>&1)"
systemctl --user start chiddify-session.service
check "the next login puts it back" "$before" "$(desktop)"
# This session is older than the package.
systemctl --user daemon-reload
check "that belongs to every login" "chiddify-session.service" "$(systemctl --user list-dependencies --plain default.target)"
# The boot connects before anybody logs in, without the desktop's session.
echo "at_boot = yes" >"$HOME/.config/chiddify/settings.conf"
sudo systemctl start chiddify-boot.service
systemctl --user start chiddify-session.service
check "with a connection from the boot" "$on" "$(desktop)"
gsettings set org.gnome.system.proxy.http port 9999
check "somebody else's change is reported" "the desktop does not use it" "$(chiddify doctor 2>&1)"
chiddify system-proxy off >/dev/null
check "and it stays" "9999" "$(gnome .http port)"
gsettings reset-recursively org.gnome.system.proxy
for part in http https socks; do gsettings reset-recursively "org.gnome.system.proxy.$part"; done

echo "== remove"
chiddify tun on --yes >/dev/null 2>&1
check "uninstall the service" "The system service is gone" "$(chiddify service uninstall 2>&1)"
check "nothing of it is left" "0 rules, 0 interfaces 0" "$(leftovers) $(sudo find /etc/systemd /etc/polkit-1 -name '*chiddify*' | wc -l)"
check "connected without it" "exit=B" "$(proxied)"
chiddify service install >/dev/null 2>&1
reinstall_package "$package"
check "a reinstallation keeps the service" "exit=B" "$(proxied)"
remove_package
check "removing the package removes it" "0 inactive" "$(sudo find /etc/systemd /etc/polkit-1 -name '*chiddify*' | wc -l) $(systemctl is-active chiddify.service)"
((failed == 0)) && echo "service test passed"
exit "$failed"
