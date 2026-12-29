# The system proxy

Desktops have a setting that tells programs which proxy to use. chiddify can point it to itself, and take that back.
Browsers such as Firefox and Chromium follow it when they use the system's proxy settings, which is their default.

Press `P` on the Home screen, or:

    chiddify system-proxy on
    chiddify system-proxy off

It needs no password and no system service. It also works in later connections, until you turn it off.

## With TUN or without

The system proxy and [TUN](tun.md) are two switches that do not change each other:

| TUN | System proxy | Who uses chiddify |
|---|---|---|
| off | off | programs that you point to `127.0.0.1:2080` yourself |
| off | on | also programs that follow the desktop's setting |
| on | off | every program |
| on | on | every program; those that follow the setting use the proxy, the others the tunnel |

A program that ignores the desktop's setting needs TUN. Most programs in a terminal do; see below. A program that is
already running may have to start again.

## What it changes

- The setting of GNOME, `org.gnome.system.proxy`. Firefox reads it on every desktop, and others such as Sway have it too.
- The setting of KDE, in `~/.config/kioslaverc`.

chiddify changes those that the system has. Both get chiddify's port as the SOCKS proxy, and also as the proxy for HTTP and
HTTPS. It is the same port, and browsers then leave looking up names to chiddify. With only a SOCKS proxy, some look
names up themselves, around the connection.

Programs reach this computer directly, and also private networks, unless you set `bypass_lan = no`.

- **When you disconnect,** the setting that was there before comes back, so that programs do not ask a proxy that is
  gone. The next connection sets it again.
- **After a power cut or a crash,** chiddify corrects the setting at your next login.
- **When something else changes the setting,** chiddify leaves that change alone, also when you turn the system proxy off.
  `chiddify doctor` tells you about it. `chiddify system-proxy on` takes the setting again.

Turn the system proxy off before you remove chiddify or go back to a version before 0.6.0, which does not know it.

## In a terminal

Programs such as `curl` and `git` do not follow the desktop. In cui-linux's terminal session there is no desktop at all. For
them, use the variables of one shell:

    eval "$(chiddify env)"

To have them in every new shell that starts while chiddify is connected, put this line into `~/.bashrc`:

    eval "$(chiddify env 2>/dev/null)"

A shell keeps the variables when you disconnect. Or use TUN, which needs none of this.
