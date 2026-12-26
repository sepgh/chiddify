# Prototype results

2026-12-26. A throwaway test of the risky parts of the
[design](superpowers/specs/2026-12-26-chiddify-design.md). None of its code is kept.

**Setup:** hiddify-core 6.2.1 in a virtual machine with cui-linux on Debian 13.8,
connecting to two local Xray 26.12.22 servers in containers. Each server answered a
test address with its own name, which proves which one carried the traffic.

## What works

| Question | Result |
|---|---|
| VLESS over REALITY with Vision, REALITY with XHTTP, WebSocket, mKCP | All connected, on both servers, to the test address and a public site |
| Switch servers without a restart | Yes; the exit changed each time |
| TUN without root | Yes; runs as the normal user with `CAP_NET_ADMIN` only |
| Stop TUN | Interface and routing rules were removed |
| Start and stop without `sudo` | Yes, through a polkit rule; another service was refused |
| Undo TUN after 15 seconds | Yes, by a system timer |
| SSH while TUN is on | A session open from the local network stayed up; new connections through the default route worked |
| Rules by process | For the user's own programs; not for root's |
| DNS without `systemd-resolved` | Yes |
| Memory of the core | About 103 MB RSS, 24 MB private, with eight servers |

## What we learned

- **Do not exclude the SSH client from TUN.** Excluding one address made the core
  send local network traffic into the tunnel too. SSH to the machine stopped, and
  only its console could recover it. Without the exclusion, SSH kept working.
- **The core looks up server locations by itself.** Nine lookups were logged in a
  run of about 30 seconds. No option turns them off. Found later: it also does
  this for the `direct` outbound, where the sites would see the user's own address.
  The design describes how chiddify prevents that.
- **The delay test in the core's API ignores `http://` addresses** and uses
  `https://www.gstatic.com/generate_204` instead.
- **New Xray servers refuse private addresses by default.** This only matters for
  test servers like ours.

## Tested later, with the command-line version

- Trojan, VMess, Shadowsocks, Hysteria2, TUIC, AnyTLS, and VLESS over gRPC and HTTPUpgrade.
- TLS certificates (accepted without a check, as the links ask for), IPv6 to the server, and
  UDP through every kind of server.
- In the cui-linux VM: installing, reinstalling while connected and removing the package; a
  damaged state file; a full disk; a network that goes away and returns; logging out with and
  without lingering.

## Not tested

- An open SSH session that comes through the default route while TUN starts.
- Boot start, sleep and wake, or changing to another network.
- Real hardware, and a real server on the other side of the internet.
- Configs that a provider encrypted for the Hiddify app; chiddify refuses them.
- The interface itself, including Zellij, themes and `cui-ssh`.
