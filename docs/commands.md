# Commands and settings

`chiddify --help` lists everything.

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
| `env` | proxy variables for the shell |
| `logs`, `logs -f` | the core's log; `-f` follows it |
| `doctor` | look for problems |

**Modes.** `rule` sends traffic through the server, except for private network
addresses. `global` sends everything through the server. `direct` sends everything
without it.

## In scripts

`status`, `list`, `test`, `add`, `sub list`, `sub update` and `doctor` take `--json`.
Results go to standard output, remarks and errors to standard error. Output that does
not go to a terminal has no colours, and `NO_COLOR` turns them off everywhere.

| Exit code | Meaning |
|---|---|
| 0 | success |
| 1 | failure |
| 2 | wrong usage |
| 3 | not connected |
| 4 | needs elevation (not used yet) |

## Settings

Settings are lines in `~/.config/chiddify/settings.conf`. All of them are optional.
Run `chiddify restart` after a change.

    # The local proxy
    port = 2080
    # Let other computers in your network use the proxy. There is no password on it.
    allow_lan = no
    # Name server for traffic that goes through the server
    remote_dns = 1.1.1.1
    # Name server for everything else: an address, or "system"
    direct_dns = system
    # What delay tests download. It must start with https://
    test_url = https://www.gstatic.com/generate_204
    # debug, info, warn or error
    log_level = warn
