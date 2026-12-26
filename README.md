# chiddify

**Hiddify for CUI**

A terminal client for proxy subscriptions, built for
[cui-linux](https://github.com/sepgh/cui-linux). It imports the links and
subscriptions that other apps use, and keeps the connection running in the
background.

It runs [hiddify-core](https://github.com/hiddify/hiddify-core) underneath.
chiddify is an independent project and is not made by or affiliated with the
Hiddify team.

**Status: early development.** The commands work in proxy mode. The full-screen
interface, TUN mode, the installable package and updates are not there yet, so
for now you build it yourself: see [Building](docs/building.md).

    chiddify add 'https://example.com/your-subscription'
    chiddify up
    chiddify status

## Documentation

- [First connection](docs/first-connection.md)
- [Links and subscriptions](docs/links-and-subscriptions.md)
- [Commands and settings](docs/commands.md)
- [Building and testing](docs/building.md)
- [Design](docs/superpowers/specs/2026-12-26-chiddify-design.md) and
  [prototype results](docs/prototype-results.md)

## Privacy

chiddify sends no telemetry.

hiddify-core looks up in which country your servers are. When a server passes a
delay test, which happens at every connection and in `chiddify test`, the core asks
public sites such as ipapi.co, ip-api.com, ipinfo.io, ipwho.is and cloudflare.com.
It asks them through that server. The sites see the server's address, and the core
may also ask them about the address you connect to, if that is a different one. They
do not see yours: chiddify sets the core up so that it cannot ask them without a
server. The core has no switch to turn the lookups off.
