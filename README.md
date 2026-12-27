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

**Status: early development.** The interface and the commands work in proxy mode.
TUN mode is not there yet.

![chiddify connected, on the cui-linux home screen](docs/screenshots/home.png)

## Install

On Debian 13 (64-bit Intel or AMD), download the package from the
[releases page](https://github.com/sepgh/chiddify/releases) and install it:

    sudo apt install ./chiddify_*_amd64.deb

If there is no release yet, [build it yourself](docs/building.md). Then:

    chiddify

Paste your subscription link, press Enter, then `Space` to connect. Everything also works as a command:

    chiddify add 'https://example.com/your-subscription'
    chiddify up
    chiddify status

Later, `chiddify update` looks for a new version, checks its signature, and installs it after
you agree. `chiddify update --rollback` returns to the version before.

## Screenshots

chiddify 0.2.0 in cui-linux, with demo servers. It uses the colours of your terminal.

| | |
|---|---|
| ![The list of servers](docs/screenshots/servers.png) Find, test and choose servers | ![Your own rules](docs/screenshots/rules.png) Your own rules |
| ![The commands](docs/screenshots/connect.png) The same with commands | ![The self-check and an update check](docs/screenshots/update.png) Self-check and updates |

## Documentation

- [First connection](docs/first-connection.md)
- [The interface](docs/interface.md), with your own rules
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
