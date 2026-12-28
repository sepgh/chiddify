# Changes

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
