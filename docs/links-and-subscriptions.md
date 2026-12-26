# Links and subscriptions

`chiddify add` takes a link, a file, or `-` for text from standard input.

| You have | Works with |
|---|---|
| A server link | `vless`, `vmess`, `trojan`, `ss`, `hysteria`, `hysteria2`, `hy2`, `tuic`, `anytls`, `socks` and others that hiddify-core reads |
| A subscription address | `https://...` or `http://...` |
| A link for another app | `hiddify://`, `clash://`, `clashmeta://`, `sing-box://`, `v2ray://`, `v2rayn://`, `v2rayng://`, `sub://` |
| A list | one link on each line, plain or in base64 |
| A file | Clash YAML, sing-box JSON, Xray JSON, Shadowsocks JSON (SIP008), a WireGuard `.conf` |

Not supported yet: configs that a provider encrypted for the Hiddify app (`henc://`).
An `ssh://` link needs the server's host key in it.

Single servers are collected in a profile called "My servers". Each subscription
becomes a profile of its own.

## Entries that are left out

chiddify checks every entry and tells you what it left out and why:

    Added 8 servers to "Main".
    2 entries left out:
      line 9: foo: not understood by the core
      line 10: vless "old": the user ID is missing

Some providers send messages as fake servers, for example "expires in 3 days" on
the address `0.0.0.0`. These are left out too.

## What a provider cannot do

A list can contain more than addresses and passwords: the core has server types and
options that start programs, read files or open your network. chiddify only passes on
the types and options it knows to be harmless, and names every server it leaves out
for this reason. Types that are left out completely include `tor`, `psiphon`,
`tailscale`, `openvpn` and `openconnect`.

## Subscriptions

    chiddify sub list                 servers, used traffic and expiry
    chiddify sub update               update all of them
    chiddify sub update Main          update one
    chiddify sub update --due         only those whose interval has passed
    chiddify sub disable Main         keep it, but do not use its servers
    chiddify sub remove Main

- Updating does not interrupt a connection. `chiddify restart` starts using the new
  servers.
- If an update fails or comes back empty, the old servers stay.
- The server you chose stays chosen when the provider changes its details, as long as
  its address or its name can still be recognized.
- Updates do not run by themselves yet.

When a provider sends fewer than three servers, chiddify asks again under the names of
other apps, because some providers only answer apps they know. To always use one name:

    chiddify add 'https://example.com/sub' --user-agent 'v2rayNG/1.10.16'

## Where your data is

Servers and their credentials are in `~/.local/state/chiddify`, readable only by you.
They are not encrypted.
