# TUN and the system service

Without TUN, chiddify is a proxy: only programs that you point to `127.0.0.1:2080` use it. With
TUN, the traffic of every program on the computer goes through chiddify, and nothing needs to be
set up in the programs. For programs that follow the desktop's proxy setting, the [system proxy](system-proxy.md) is
enough. Both can be on at the same time.

## Turn it on

Press `T` on the Home screen, or:

    chiddify tun on

The first time, chiddify offers to install its system service. That is the only step that needs
your password. Then TUN starts for a trial, and chiddify asks whether your network still works:

- **Yes:** TUN stays on, now and for later connections.
- **No, or no answer in 15 seconds:** TUN goes off again, and the connection goes on as a proxy.

If chiddify itself or your SSH session is gone by then, systemd turns TUN off, after 25 seconds. So a
computer that you can only reach through the network does not stay cut off.

`chiddify tun on --yes` skips the question and the safety net, for scripts. `chiddify tun off`, or
`T` again, turns it off.

## What goes where

- Your [mode and rules](interface.md#rules) work as before, for every program.
- Your own network, such as your router, printers and containers, is reached directly. An SSH
  session from there keeps working.
- Names are looked up through the server, except those of sites that your rules reach directly. With
  `systemd-resolved`, the core registers a name server for the tunnel; the rule for polkit allows that to this
  service only.
- **IPv6:** programs do not hear of IPv6 addresses, because most servers cannot reach them and programs
  would wait for that. Traffic to an IPv6 address goes through the server and not around it. When your
  server has IPv6, set `ipv6 = yes`.
- Rules by program only know your own programs, not those of other users or of root.
- **After a crash** of the core, systemd starts it again after a second. In that second, traffic goes out
  directly, and also whenever you disconnect: chiddify does not block it.

## Logging in to this computer with SSH

Others can still connect to a computer that runs chiddify with TUN, for example with SSH. Answers to connections from
outside leave the way they came, and not through the tunnel. Open sessions go on when TUN is turned on or off.

- Connect to the computer's own address. The address of your proxy server does not lead to it.
- From the internet, the computer needs a public address, or a router that forwards the port, as without chiddify.
- On a computer that you only reach through the network, turn TUN on without `--yes`: when your session breaks, TUN
  goes off again by itself.

## Another VPN

Two programs that both take all traffic get in each other's way. chiddify warns you when it sees another
tunnel, and `chiddify doctor` names it. Turn the other one off first. In proxy mode, chiddify works next to it.

## The system service

    chiddify service install      install it for you; asks for your password through sudo
    chiddify service status
    chiddify service uninstall    remove it; your servers and settings stay

- With the service, the connection stays when you log out, with TUN or without.
- **At boot:** set `at_boot = yes` in the settings, and chiddify connects when the computer starts, before
  you log in. If your home directory is only unlocked when you log in, that cannot work.
- The core runs as you, not as root. The service gives it one right, to change the network
  (`CAP_NET_ADMIN`). A rule for polkit lets you start and stop this service, and no other, without a password.
  This also means that any program that runs as you can change what the service does with the network.
- It belongs to one user of the computer.
- It needs polkit, which most systems have: the package is `polkitd` in Debian and `polkit` in Fedora.
- Removing chiddify's package removes the service. An update keeps it.
- Versions before 0.3.0 do not know the service. Before `chiddify update --rollback` to one of them, run
  `chiddify service uninstall`, and remove the lines `ipv6`, `at_boot`, `auto_update` and `check_updates` from
  your settings file.

These are its files: `chiddify.service`, `chiddify-boot.service`, `chiddify-undo.service` and
`chiddify-undo.timer` in `/etc/systemd/system`, and `/etc/polkit-1/rules.d/50-chiddify.rules`.

## If the network does not work

    chiddify down                 or: sudo systemctl stop chiddify

This removes the tunnel and its routes. `chiddify logs` shows what the core said.
