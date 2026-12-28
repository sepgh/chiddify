# Commands and settings

`chiddify` alone opens [the interface](interface.md). `chiddify --help` lists the commands.

| Command | What it does |
|---|---|
| `up`, `down`, `restart` | connect, disconnect, connect again with the newest servers and settings |
| `status` | the connection, its speed and its traffic |
| `use NAME` or `use auto` | choose a server, also while connected |
| `mode rule`, `global`, `direct` | see below |
| `add LINK`, `add FILE`, `add -` | import; see [Links and subscriptions](links-and-subscriptions.md) |
| `list`, `list --profile NAME` | your servers; `*` marks the chosen one |
| `test`, `test NAME`, `test --all` | measure servers, fastest first |
| `sub list`, `update`, `remove`, `enable`, `disable` | manage profiles |
| `tun on`, `tun off` | send the traffic of every program through chiddify; see [TUN](tun.md) |
| `service install`, `uninstall`, `status` | connect as a system service, also at boot; see [TUN](tun.md#the-system-service) |
| `env` | proxy variables for the shell |
| `logs`, `logs -f` | the core's log; `-f` follows it |
| `doctor` | look for problems |
| `update`, `--check`, `--rollback` | see [Updates](#updates) |

**Modes.** `rule` sends traffic through the server, except for private network
addresses and what your [rules](interface.md#rules) say. `global` sends everything through the server. `direct` sends everything
without it.

## Updates

    chiddify update              look for a new version, show what changed, ask, install
    chiddify update --check      only look
    chiddify update --rollback   return to the version before

- A new version is only installed when it is signed with the key of chiddify's owner. The
  check runs twice: after the download, and again as administrator just before installing.
- Your password is needed for the installation only. chiddify asks for it through `sudo` and
  never sees it.
- The connection keeps running with the old core. `chiddify restart` changes to the new one.
- chiddify asks GitHub through the connection when there is one. If that server does not work,
  use `chiddify down` first.
- The version before is kept in `/var/lib/chiddify`, so going back needs no network. The first
  update downloads two packages for that reason.
- Once a day, chiddify looks for a new version in the background, and `chiddify status` and the Home screen
  tell you about it. It never installs one by itself. `check_updates = no` turns the look off.

`--yes` installs without a question, for scripts.

## In scripts

`status`, `list`, `test`, `add`, `sub list`, `sub update`, `doctor` and `update --check` take `--json`.
Results go to standard output, remarks and errors to standard error. Output that does
not go to a terminal has no colours, and `NO_COLOR` turns them off everywhere.

| Exit code | Meaning |
|---|---|
| 0 | success |
| 1 | failure |
| 2 | wrong usage |
| 3 | not connected |
| 4 | `sudo` did not allow the installation |

## Settings

Settings are lines in `~/.config/chiddify/settings.conf`. All of them are optional. The interface can
change them too.
Run `chiddify restart` after a change.

    # The local proxy
    port = 2080
    # Let other computers in your network use the proxy. There is no password on it.
    allow_lan = no
    # Reach private networks, such as your router, without the server
    bypass_lan = yes
    # Tell programs about IPv6 addresses in TUN mode, for servers that have IPv6
    ipv6 = no
    # Connect when the computer starts. This needs the system service.
    at_boot = no
    # Update subscriptions in the background
    auto_update = yes
    # Look for new versions of chiddify once a day
    check_updates = yes
    # Name server for traffic that goes through the server
    remote_dns = 1.1.1.1
    # Name server for everything else: an address, or "system"
    direct_dns = system
    # What delay tests download. It must start with https://
    test_url = https://www.gstatic.com/generate_204
    # debug, info, warn or error
    log_level = warn
