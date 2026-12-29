# The interface

`chiddify` without a command opens it. The connection does not depend on it: `q` closes only the
interface, and `chiddify down` or `Space` on the home screen disconnects.

The bottom line shows the keys that work now, `?` shows all of them, and `:` finds a command by a part
of its name. The mouse works too. The terminal must have at least 60 columns and 15 rows.

| Key | Everywhere |
|---|---|
| `1` to `7`, `Tab` | go to a screen |
| arrows or `h` `j` `k` `l`, `PageUp`, `PageDown`, `g`, `G` | move |
| `a`, or paste a link | add a link, a subscription or a file; it is shown first, and Enter adds it |
| `R` | connect again, with the newest servers, rules and settings |
| `Esc` | close a box, end a test, clear a search |

## Screens

1. **Home**: the connection, the data that your subscription has left, and the speed of the last minutes.
   `Space` connects and disconnects, `m` changes the [mode](commands.md), `t` tests the server.
   `T` turns [TUN](tun.md) on or off, and `P` the [system proxy](system-proxy.md).
2. **Servers**: Enter uses a server, and connects when there is no connection. `t` tests one, `T` all in
   the list. `/` searches, `s` sorts, `f` puts a star on a server to keep it on top, `p` shows one profile.
   `y` copies the link of a server, `Q` shows it as a QR code, `e` changes it in your editor.
3. **Profiles**: `u` updates a subscription, `U` all of them. Enter shows details, such as the
   entries that were left out and why. `Space` disables, `r` renames, `d` deletes, `K` and `J` move.
4. **Rules**: see below.
5. **Connections**: what uses the proxy now. `n` makes a rule for a site, `d` closes a connection,
   `Space` stops the list. The core knows the program only for some connections.
6. **Logs**: what the core writes. `v` shows only warnings or errors, `y` copies a line. For more
   detail, set the log level to `info` or `debug` in Settings.
7. **Settings**: the [settings](commands.md#settings), an update of chiddify, and a check for problems.

Copying uses `wl-copy` on a Wayland desktop. Elsewhere, also through SSH, the terminal does it, when it
allows that.

## Rules

Rules say where traffic goes in the mode `rule`. The first one that fits counts. Traffic that fits
none goes through the server, except for private networks, which stay direct unless you change that.

`n` adds a rule, `K` and `J` change the order, `Space` switches one off, and `t` tells which rule an
address gets. Press `R` afterwards: a running connection keeps the old rules until it starts again.

The rules are lines in `~/.config/chiddify/rules.conf`, which `e` opens in your editor (`$VISUAL` or
`$EDITOR`):

| Line | What it is for |
|---|---|
| `direct suffix example.com` | the site and everything below it |
| `direct domain www.example.com` | only this name |
| `block keyword ads` | every name with this in it |
| `direct ip 192.0.2.0/24` | addresses |
| `proxy port 6881-6889` | ports |
| `direct process ssh` | a program, by its name or its full path |
| `block list ads` | a ready-made list: `ads`, `malware`, `phishing` or `miners` |
| `direct country de` | the sites and addresses of a country, by its two letters |
| `off direct suffix example.org` | a rule that is switched off |

`direct example.com` is enough for a site, an address or a port. A line that starts with `#` is a comment;
a comment cannot follow a rule on the same line.

- Ready-made lists come from [hiddify-geo](https://github.com/hiddify/hiddify-geo) and
  [sing-geoip](https://github.com/SagerNet/sing-geoip) on GitHub. chiddify downloads one when a rule needs it, through
  your server, and again every week. Without a connection it waits. Until the first download has worked,
  the list is empty.
- `country` is for sites that end in the country's letters, and for addresses in that country. For
  a few countries there is also a list of sites. A program that uses the proxy gives chiddify only a name, so the
  addresses mostly count in [TUN mode](tun.md).
- Names of sites that are `direct` are also looked up directly, not through the server.
- `ip` rules are for programs that connect to an address. When a program asks for a name, the name counts.
- `process` rules work for your own programs, not for those of other users.
