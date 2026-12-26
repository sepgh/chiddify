# chiddify design

Slogan: Hiddify for CUI. Status: waiting for the owner's approval.

Labels: **[owner]** was decided or asked for by the owner. **[proposed]** is a
call made while writing this and can be changed. **[measured]** was observed in
a throwaway test on 2026-12-26.

## Intent

The owner wants what nekoray, v2rayNG, Clash Verge and Hiddify do, inside a
terminal, as pleasant to use as Claude Code, and at home in
[cui-linux](https://github.com/sepgh/cui-linux). [owner]

What matters most, in order:

1. It accepts the links and subscriptions that other apps use, Hiddify's
   included. The owner's own servers are mostly VLESS. [owner]
2. It is easy: paste, pick, connect. [owner]
3. It uses little memory. [owner]

### Goals

- Import, update, test, choose and connect, without leaving the terminal.
- Proxy mode with no root at all. TUN mode with no `sudo` after one install step.
- Close the interface and stay connected. Never run two copies.
- Everyday actions can also be scripted: connect, choose, test, import, update.
  Editing rules and settings from a script means editing their files.

### Non-goals for version 1

- Windows, macOS, ARM, and distributions other than Debian 13 amd64.
- Running a proxy server, or being a router for other machines.
- Using two servers at once for different apps (rules may still send traffic
  direct or block it).
- Translations. English only.

### Anti-goals

- A background Java process.
- A link that fails silently, or is imported as something it is not.
- Leaving someone locked out of a remote machine because TUN was switched on.

## Approaches considered

| Core | For | Against |
|---|---|---|
| **hiddify-core** (picked) | Reads share links, base64, Clash YAML, sing-box and Xray JSON; mKCP, XHTTP; Hiddify's own formats | About 96 MB RSS idle, 19 MB private [measured]; fast-moving fork |
| mihomo | 46 MB RSS idle, 13 MB private [measured]; stable API | No sing-box or Xray JSON; no VLESS over mKCP |
| Xray | 31 MB RSS idle [measured]; new VLESS features first | More manual TUN on Linux; fewest input formats |

| Language | For | Against |
|---|---|---|
| **Java 25, GraalVM native-image, TamboUI** (picked) | The owner's language; probe used 23 MB RSS, 4.5 MB private [measured] | TamboUI is young; slow native builds |
| Go, Bubble Tea | Mature, simple static binary | Not the owner's language |
| Rust, Ratatui | Probably the leanest | Hardest for the owner to maintain |

The owner accepted the memory cost of hiddify-core for its link support. If the
prototype (milestone 0) fails, mihomo is the fallback, and that is a question for
the owner, not a silent switch.

## How it fits together

```
chiddify (native Java)                 only while open, or for one command
   |  runs `hiddify-core parse` once per import
   |  HTTP on 127.0.0.1 with a random secret
   v
hiddify-core srun -c config.json       supervised by systemd
```

- **No daemon of ours.** Quitting the interface leaves the core running.
- **Importing.** `hiddify-core parse` turns any supported input into sing-box
  outbounds. chiddify stores them, then writes the full core config itself:
  inbounds, DNS, routing, a `select` group and an `auto` group.
- **Checking imports.** The parser cannot be trusted alone: it turned
  `vless://bad` into a server with an empty UUID and dropped `foo://x` without
  a word [measured]. chiddify compares what went in with what came out, checks
  required fields, and keeps a list of rejected entries with a reason. When a
  reason is unknown it says "not understood by the core".
- **Control.** Status, traffic, connections, logs, delay tests, mode and server
  selection use the core's Clash-compatible API. Switching servers is live and
  survives a core restart; calls without the secret get 401 [measured]. Changes
  the API cannot make (TUN, ports, DNS, rules, a new server list) restart the core.
- **Thin layers.** The core sits behind one interface and TamboUI behind another,
  so either can be replaced.

### Which servers are loaded [proposed]

The core holds the servers of every enabled profile, so switching between
profiles is as live as switching between servers. Auto picks the fastest across
all of them. Disabling a profile removes its servers, which also saves memory.

### Updates while connected [proposed]

A background update is saved but never interrupts a working connection. The new
list is used at the next connect, or at once when the user picks "Apply now",
which restarts the core. The interface shows that an update is waiting.

### Testing while disconnected [proposed]

Delay tests work without a connection. chiddify starts a temporary core with no
proxy port and no TUN, and stops it when the test ends. "Disconnected" always
means that no core is running.

### Services

| | User service | System service |
|---|---|---|
| Set up by | first `chiddify up`, no root | `sudo chiddify service install` |
| Runs as | the user | the same user, never root |
| Extra rights | none | `CAP_NET_ADMIN`, and only what milestone 0 proves necessary |
| Modes | proxy | proxy and TUN |
| Starts | when asked | at boot, if enabled |
| Ends | on disconnect, or when the user's last session on the machine ends | on disconnect or shutdown |

- A polkit rule lets that one user start, stop and restart that one unit.
- Only one service is active at a time. Installing the system service moves the
  current profile to it.
- No file capabilities on the core binary: that would let any user gain them.
- `service uninstall` removes the unit and the rule and keeps the user's profiles.
- A short-lived systemd timer runs `chiddify sub update --due`.
- Detaching is quitting. The core belongs to systemd, so closing the pane or the
  interface does not stop it. With the user service, logging out of every session
  does, unless lingering is enabled; `doctor` explains this. The system service
  has no such limit.

### Single instance

A lock file under `$XDG_RUNTIME_DIR` allows one open interface per user. Opening
a second says where the first one is and offers to take over. Commands still work
while the interface is open; writes to stored files take a short lock, and the
interface picks up the change.

### Files

| What | Where |
|---|---|
| Settings, own rules, overrides | `$XDG_CONFIG_HOME/chiddify` |
| Profiles, servers, favourites, generated config | `$XDG_STATE_HOME/chiddify` |
| Downloads, rule sets | `$XDG_CACHE_HOME/chiddify` |

Links are credentials: directories are 0700, files 0600, writes are atomic, and
logs and error messages never contain a full link.

## Input that must work

| Kind | Examples |
|---|---|
| Share links | `vless` (TCP, REALITY, Vision, WS, gRPC, HTTPUpgrade, XHTTP, mKCP), `vmess`, `trojan`, `ss`, `hysteria`, `hysteria2`/`hy2`, `tuic`, `anytls`, `wg`, `ssh`, `socks`, `http` proxies, and whatever else the core's parser accepts |
| Lists | plain text and base64 |
| Files | Clash YAML, sing-box JSON, Xray JSON, SIP008 JSON, WireGuard `.conf` |
| App links | `hiddify://import/...`, `hiddify://install-config?url=`, `clash://`, `clashmeta://`, `sing-box://`, `v2ray://`, `v2rayn://`, `v2rayng://` with `?url=` |
| Encrypted by the provider for Hiddify | passed to the core unchanged; works only if the official core build can open it. chiddify never tries to reveal such a config |

Servers from an encrypted config are locked: they can be used, tested and
starred, but not viewed, edited, copied, shown as QR or exported.

SIP008, WireGuard files and encrypted configs have not been tried yet. An
`http(s)` address is treated as a subscription; an HTTP proxy is added through
the form or as `phttp://`.

### Subscriptions

- Read `profile-title`, `subscription-userinfo`, `profile-update-interval`,
  `support-url` and `profile-web-page-url`, from headers and from `#key: value`
  lines. A malformed value is ignored, not fatal.
- Some panels answer by app. If a reply has fewer than three usable servers, ask
  again as Happ, mihomo and v2rayNG and keep the reply with the most. A user agent
  set by hand is always respected.
- An update that fails or comes back empty keeps the old servers.
- The chosen server and favourites survive an update when the server still exists.
  A server is the same one when protocol, address, port and credentials match; if
  not, when its name is unique and unchanged. [proposed]
- Edits to a subscription's server are kept as an override across updates, with a
  "reset" action. Deleting one hides it until it is restored. [proposed]
- Fetch directly, or through the proxy when connected; fall back to the other.

## Interface

Seven screens: `1` Home, `2` Servers, `3` Profiles, `4` Rules, `5` Connections,
`6` Logs, `7` Settings. The top line always shows connection state, mode, server
and speed. The bottom line always shows the keys that work right now.

```
╭ chiddify ─ 1 Home  2 Servers  3 Profiles  4 Rules  5 Conns  6 Logs  7 Set ───╮
│ ● Connected   TUN   Rule   Frankfurt-2 · 84 ms       ↓ 12.4 MB/s ↑ 1.1 MB/s  │
├──────────────────────────────────────────────────────────────────────────────┤
│  Profile   Main sub                    Uptime    02:14:09                    │
│  Used      41.2 / 100 GB  ▓▓▓▓▓░░░░░░  Expires   in 18 days                  │
│                                                                              │
│  Down  12.4 MB/s   ▁▂▃▅▇▆▅▇█▇▅▃▂▃▅▆▇▇▅▃▂▁▂▃▅▆▇                               │
│  Up     1.1 MB/s   ▁▁▂▁▁▂▃▂▁▁▁▂▁▁▂▂▁▁▁▂▁▁▂▁▁▁▂                               │
│                                                                              │
│  Proxy     127.0.0.1:2080 (HTTP + SOCKS5)      Service   system, at boot     │
╰ Space disconnect · m mode · t TUN · a add · : commands · ? help · q detach ──╯
```

Servers, showing only the list part:

```
│ / fra_                                             sort: delay   42 servers  │
├──────────────────────────────────────────────────────────────────────────────┤
│   ★ Frankfurt-2      vless  reality tcp     Main sub      84 ms  ▂  active   │
│ ▌   Frankfurt-5      vless  tls xhttp       Main sub     112 ms  ▃           │
│     Frankfurt-7      hy2    tls             Backup       timeout ✕           │
╰ Enter connect · t test · T test all · f star · s sort · y copy · e edit ─────╯
```

### Features

**v1** is the first release. **Later** is wanted but not promised.

| Area | Feature | When |
|---|---|---|
| Start | First-run screen: paste a link, open a file, or quit | v1 |
| Start | Full-screen interface; resize while running; message below 80x24 | v1 |
| Everywhere | Command palette on `:` with search over every action | v1 |
| Everywhere | `?` help for the current screen, `/` search in every list | v1 |
| Everywhere | Mouse click, scroll and tabs | v1 |
| Everywhere | Paste a link on any screen to import it | v1 |
| Everywhere | Short notices for results and errors, with details on Enter | v1 |
| Home | Connect and disconnect; state, uptime, server, delay | v1 |
| Home | Live speed graphs and session totals | v1 |
| Home | Mode: Rule, Global, Direct | v1 |
| Home | TUN on and off, with the 15-second safety check | v1 |
| Home | Remaining traffic and expiry of the profile | v1 |
| Home | Exit IP and country, only when asked for | v1 |
| Servers | All servers or one profile; search, sort, filter by type | v1 |
| Servers | Test one, test all, cancel; delay shown as number and bar | v1 |
| Servers | Switch live; Auto (fastest) entry | v1 |
| Servers | Favourites; details panel | v1 |
| Servers | Add by link or form (VLESS, Trojan, Shadowsocks, SOCKS, HTTP); edit; delete | v1 |
| Servers | Copy link; show QR code | v1 |
| Servers | Download speed test | Later |
| Servers | Chain one server through another; load balancing | Later |
| Profiles | Add subscription, file, pasted text or app link | v1 |
| Profiles | Update one or all; automatic updates; last update and result | v1 |
| Profiles | Rename, reorder, enable, delete; own user agent and interval | v1 |
| Profiles | Import report: added, changed, removed, rejected with reasons | v1 |
| Profiles | Open the provider's support or web page address (copy over SSH) | v1 |
| Profiles | Export to a file; back up and restore everything | v1 |
| Profiles | Read a QR code from an image | Later |
| Rules | Presets: everything through proxy, bypass LAN, bypass a chosen country, block ads | v1 |
| Rules | Own rules by domain, suffix, keyword, IP range, port or process: proxy, direct, block | v1 |
| Rules | Reorder, disable, and test which rule an address would hit | v1 |
| Rules | Adding your own remote rule sets | Later |
| Connections | Live list with host, rule, server, traffic; search, sort, pause | v1 |
| Connections | Close one or all; make a rule from a connection | v1 |
| Logs | Live log with level filter, search, pause, copy, open in `$EDITOR` | v1 |
| Settings | Ports, allow LAN (off), DNS, IPv6, fragment, log level, test address | v1 |
| Settings | Icons: Nerd Font or plain text | v1 |
| Settings | Service: install, start at boot, status, uninstall | v1 |
| Settings | Edit the settings file or a raw JSON override in `$EDITOR`, checked before use | v1 |
| Settings | Versions, licences and a self-check (`doctor`) | v1 |
| Settings | Kill switch; WARP; per-app proxy | Later |

The country and ad-block presets need published rule sets. They are downloaded
only when such a preset is switched on, from one documented source, checked, and
refreshed weekly by the subscription timer. [proposed]

chiddify does not change the proxy settings of other programs in v1. TUN covers
everything; without it, `chiddify env` prints the variables. [proposed]

"Own rules by process" depends on what an unprivileged core may read; milestone 0
decides whether it stays in v1.

### Behaviour rules [owner]

These come from the owner's brief for cui-linux and are requirements.

- **Colours:** default foreground and background plus the 16 ANSI colours by
  index. 4 accent, 0 selected row, 15 strong, 7 secondary, 8 hints and borders,
  1 error, 2 success, 3 warning, 12 blue. Never paint the main background, never
  show meaning by colour alone, respect `NO_COLOR`. No theme setting. The desktop
  changes the palette while the program runs.
- **Layout:** usable at 80x24, thin rounded borders, plain-text icon option.
- **Keys:** never Super, `Alt+Space` or `Ctrl+g`. Arrows and `hjkl` move, Enter
  opens, `/` searches, `?` helps, `q` quits, Esc goes back. No need for a mouse.
- **Terminal:** alternate screen; restored on exit, crash, SIGINT, SIGTERM and
  SIGHUP. A fatal error waits for a key when interactive.
- **Clipboard:** `wl-copy` when `WAYLAND_DISPLAY` is set, otherwise OSC 52.
- **Elevation:** never store passwords; ask only for the action that needs it.
- **Pipes:** when output is not a terminal: plain text, no prompts, useful exit
  codes.

### Safe TUN

Before TUN is enabled, a transient systemd timer is set to turn it off after 15
seconds. "Keep it?" cancels the timer. The timer lives outside the interface, so
it also works when the change cuts off the SSH session that made it.

The address of the current SSH client is also kept out of the tunnel, so the
session should survive in the first place; the timer is the safety net.
`chiddify tun on --yes` skips both the question and the timer. TUN is started at
boot only after it has been confirmed once on that machine. [proposed]

## Commands

```
chiddify                          open the interface
chiddify up | down | restart | status
chiddify use NAME | auto          choose a server
chiddify mode rule|global|direct
chiddify tun on|off
chiddify list [--profile P]
chiddify test [NAME|--all]
chiddify add LINK|FILE|-          import; `-` reads standard input
chiddify sub list|update|remove
chiddify logs [-f]
chiddify env                      print proxy variables for the shell
chiddify service install|uninstall|status
chiddify doctor
```

`--json` on `status`, `list`, `test`, `add`, `sub list` and `doctor`; `--help` and
`--version` everywhere. Exit codes: 0 success, 1 failure, 2 wrong usage, 3 not
connected, 4 needs elevation.

## Privacy

hiddify-core looks up exit IPs at public sites (ipapi.co and ip-api.com were
seen) on its own, right after start [measured]. No off switch was found in its
options. chiddify should make no lookup the user did not ask for, so milestone 0
must find a way to stop this. If there is none, the owner decides, and the
README says so plainly.

chiddify sends no telemetry and does not check for updates by itself.

## Packaging

- One amd64 `.deb`, built in a Debian 13 container: the native binary, a pinned
  and checksummed hiddify-core with its library and licence, systemd units, shell
  completion, a man page, and a `.desktop` file (`Terminal=true`, Name, Comment,
  Exec).
- No `curl | sh`, snap or flatpak.
- The README documents the optional shortcut `Super+w = run chiddify` for
  `~/.config/cui/keys.conf`, applied with `cui-keys apply`.
- hiddify-core is GPL-3.0 and runs as a separate program. The licence of chiddify
  itself is open; cui-linux uses MIT.

## Budgets [proposed]

| | Target |
|---|---|
| Interface open | 50 MB RSS or less |
| Interface closed | 0 MB of ours |
| Interface idle | under 1% of one CPU core |
| Start to first screen | under 200 ms |
| Lists | 5,000 servers without visible lag |

## Milestones

0. **Prototype, thrown away.** With a real VLESS server: connect, switch live,
   TUN as an unprivileged user in the cui-linux VM, 15-second rollback, stop the
   IP lookups, rules by process. Report, then decide whether hiddify-core stays.
1. Core control and storage, `up`, `down`, `status`, `use`.
2. Importing and subscriptions, with a set of sample inputs from many apps.
3. Interface: Home, Servers, Profiles.
4. Interface: Rules, Connections, Logs, Settings.
5. System service and TUN.
6. Package, documentation, and the full test pass.

## Testing

- Automated: parsing samples with invented credentials, rendering at 80x24 and
  large sizes, key handling, terminal state after each signal, piped output.
- In the cui-linux VM: install, boot start, TUN, upgrade and uninstall.
- By hand, as asked for by the owner: themes aurora and porcelain; `Super+t` while running;
  resizing; inside Zellij; over `cui-ssh`, and after disconnecting and
  reconnecting.
- Every release note lists what could not be tested.

## Left to the builder

Class structure, JSON library, storage format, exact wording, and any key not
named above. Keep dependencies few: each one costs memory and native-image work.
