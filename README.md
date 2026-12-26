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

hiddify-core looks up where your servers are, at public sites such as ipapi.co,
ip-api.com, ipinfo.io and ipwho.is. It does this whenever a delay test succeeds,
which includes every connection and `chiddify test`. The requests go through the
proxy, so these sites see your server's address and not your own. The core has no
switch to turn this off.
