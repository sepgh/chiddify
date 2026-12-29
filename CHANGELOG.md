# Changes

## 0.6.0

- **System proxy**: `P` on the Home screen, or `chiddify system-proxy on`, points the desktop's proxy setting to chiddify, for
  browsers and other programs that follow it. `off` puts back what was there before. It is separate from TUN: both can
  be on, both off, or only one of them. It works with the settings of GNOME and KDE, and needs no password.
- The old setting also comes back while there is no connection, so programs do not ask a proxy that is gone.
- Before `chiddify update --rollback` to an older version, run `chiddify system-proxy off`.

## 0.5.0

- **Choose a DNS provider** in the settings: Cloudflare, Google, Quad9, AdGuard or OpenDNS, or type an address as
  before. In the settings file: `remote_dns = quad9`. Lookups through the server are then encrypted up to the provider.
- Before `chiddify update --rollback` to an older version, put addresses instead of names into `remote_dns` and
  `direct_dns`.

## 0.4.1

- **TUN: sites that did not open.** On systems with `systemd-resolved`, such as Fedora, programs still asked your
  network's name server around the tunnel. Where that one gives false answers for some sites, they did not open in
  Firefox and other programs. Names now go through the tunnel, as the documentation says.
- If you installed the system service with an older version, it has to be renewed once: `chiddify tun on` offers it,
  or run `chiddify service install`. It asks for your password.
- `chiddify doctor` and `chiddify tun on` tell you when names are looked up outside the tunnel.

## 0.4.0

- **Ready-made rule lists**: `block ads`, and `malware`, `phishing` and `miners`; `direct country de` for the
  sites and addresses of a country. chiddify downloads them through the connection and keeps them up to date.
- **Share a server**: `y` copies its link and `Q` shows a QR code for a phone; `chiddify share NAME` with commands.
  chiddify reads the link back before it gives it to you, so a link never quietly leaves something out.
- **Edit a server** in your editor: `e`, or `chiddify edit NAME`.
- **Split the start of TLS connections**, for networks that cut them: the setting `fragment`.
- **Plain icons** for fonts and terminals that lack some signs: the setting `plain_icons`.
- Before `chiddify update --rollback` to an older version, remove rules with `list` or `country`, and the lines
  `fragment` and `plain_icons` in the settings file.

## 0.3.0

TUN mode: the traffic of every program goes through chiddify.

- `T` on the Home screen or `chiddify tun on`. It starts for a trial: when nobody confirms that the network still
  works, it goes off again by itself, also when an SSH session was cut off.
- An optional system service, which TUN needs: `chiddify service install`. The connection then stays after logout,
  and starts with the computer when you set `at_boot = yes`. The core still runs as you, not as root.
- Subscriptions are updated in the background, as often as the provider asks for, or every 12 hours. A connection
  is not interrupted. `auto_update = no` turns this off.
- chiddify looks once a day for a new version of itself and tells you. It never installs one by itself.
  `check_updates = no` turns this off.
- Before `chiddify update --rollback` to an older version, run `chiddify service uninstall`, and remove the lines
  `ipv6`, `at_boot`, `auto_update` and `check_updates` from the settings file if you use them.

## 0.2.1

chiddify for Fedora.

- A package for Fedora 44 and 45 (64-bit Intel or AMD), with the same program and the same hiddify-core as the
  one for Debian. Install it with `sudo dnf install ./chiddify-0.2.1-1.x86_64.rpm`.
- `chiddify update` and `chiddify update --rollback` work there too, with the same signature check.

## 0.2.0

The full-screen interface: run `chiddify` without a command.

- Screens for the connection, servers, profiles, rules, connections, logs and settings, with keyboard and
  mouse, in the colours of your terminal.
- Paste a link to add it. Search, sort, star and test servers, and press Enter to use one.
- Your own rules: send sites, addresses, ports or programs through the server, directly, or nowhere.
- See live connections, close them, or make a rule from one.
- New setting `bypass_lan`: whether private networks are reached directly. It is on, as before.
- `chiddify status` is readable in dark themes.
- Not there yet: TUN mode, automatic subscription updates, and ready-made rules such as ad blocking.

## 0.1.0

The first version: commands for a proxy connection that stays in the background.

- Imports links, subscriptions and files from Hiddify, v2rayN, Clash, sing-box and other apps.
- Connects, chooses the fastest server or the one you name, and measures delays.
- Updates itself with `chiddify update`, and returns with `chiddify update --rollback`.
- Not there yet: the full-screen interface, TUN mode and automatic subscription updates.
