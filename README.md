# chiddify

**Hiddify for CUI**

A terminal client for proxy subscriptions, built for
[cui-linux](https://github.com/sepgh/cui-linux). It imports the links and
subscriptions that other apps use, and keeps the connection running in the
background.

It runs [hiddify-core](https://github.com/hiddify/hiddify-core) underneath, which is
part of the package: each version of chiddify comes with the core it was tested with.
chiddify is an independent project and is not made by or affiliated with the
Hiddify team.

**Status: early development.** The interface and the commands work, as a proxy,
as the system proxy and in TUN mode.

![A tour: adding a subscription, connecting, and every screen](docs/screenshots/tour.gif)

## Install

chiddify runs on Debian 13 and on Fedora 44 and 45, on 64-bit Intel or AMD computers. Download the
package for your system from the [releases page](https://github.com/sepgh/chiddify/releases) and install it:

    sudo apt install ./chiddify_*_amd64.deb        # Debian
    sudo dnf install ./chiddify-*.x86_64.rpm       # Fedora

You can also [build it yourself](docs/building.md). Then:

    chiddify

Paste your subscription link, press Enter, then `Space` to connect. Everything also works as a command:

    chiddify add 'https://example.com/your-subscription'
    chiddify up
    chiddify status

Later, `chiddify update` looks for a new version, checks its signature, and installs it after
you agree. `chiddify update --rollback` returns to the version before.

## Screenshots

chiddify in cui-linux, with demo servers. It uses the colours of your terminal.

| | |
|---|---|
| ![Home: the connection and its speed](docs/screenshots/connected.png) Home: the connection and its speed | ![Servers: find, test and choose](docs/screenshots/servers.png) Servers: find, test and choose |
| ![Profiles: your subscriptions](docs/screenshots/profiles.png) Profiles: your subscriptions | ![Rules: what goes where](docs/screenshots/rules.png) Rules: what goes where |
| ![Connections: what uses the proxy now](docs/screenshots/connections.png) Connections: what uses the proxy now | ![Logs: what the core writes](docs/screenshots/logs.png) Logs: what the core writes |
| ![Settings](docs/screenshots/settings.png) Settings | ![Help, on every screen](docs/screenshots/help.png) Help, on every screen |
| ![The first start](docs/screenshots/welcome.png) The first start | ![Adding a subscription](docs/screenshots/add.png) Adding a subscription |
| ![On the cui-linux home screen](docs/screenshots/home.png) On the cui-linux home screen | ![The same with commands](docs/screenshots/connect.png) The same with commands |
| ![A server as a QR code](docs/screenshots/qr.png) A server as a QR code | |
| ![Self-check and updates](docs/screenshots/update.png) Self-check and updates | ![TUN: goes off by itself when the network stops working](docs/screenshots/tun.png) TUN: goes off by itself when the network stops working |

## Documentation

- [First connection](docs/first-connection.md)
- [The interface](docs/interface.md), with your own rules
- [TUN and the system service](docs/tun.md)
- [The system proxy](docs/system-proxy.md)
- [Links and subscriptions](docs/links-and-subscriptions.md)
- [Commands and settings](docs/commands.md)
- [Building and testing](docs/building.md), [releasing](docs/releasing.md)
- [Design](docs/superpowers/specs/2026-12-26-chiddify-design.md) and
  [prototype results](docs/prototype-results.md)

## Privacy

chiddify sends no telemetry. It contacts GitHub only when you run `chiddify update`, through the
connection when there is one.

hiddify-core looks up in which country your servers are. When a server passes a
delay test, which happens at every connection and in `chiddify test`, the core asks
public sites such as ipapi.co, ip-api.com, ipinfo.io, ipwho.is and cloudflare.com.
It asks them through that server. The sites see the server's address, and the core
may also ask them about the address you connect to, if that is a different one. They
do not see yours: chiddify sets the core up so that it cannot ask them without a
server. The core has no switch to turn the lookups off.

## Licence

chiddify is under the [MIT licence](LICENSE). hiddify-core is a separate program under GPL-3.0; the
package includes it unchanged, with its licence.
