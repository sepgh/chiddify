# Core control and importing: implementation plan

> **For agentic workers:** use superpowers:executing-plans (chosen: native, in one
> session). Steps use checkboxes.

**Goal:** a command-line chiddify that imports links and subscriptions, connects in
proxy mode, switches and tests servers. Milestones 1 and 2 of the design.

**Architecture:** one short-lived Java program. It stores profiles as JSON, asks
`hiddify-core parse` to read foreign formats, writes the core's config, starts the
core as a transient systemd user unit and talks to its HTTP API.

**Tech stack:** Java 25, Maven, JUnit 5, GraalVM native-image. No runtime
dependencies in this plan.

**Spec:** [design](../specs/2026-12-26-chiddify-design.md)

Later plans: interface (milestones 3 and 4), system service and TUN (5), package
and updates (6).

## Global constraints

- Package `io.github.sepgh.chiddify`. Target Debian 13 amd64.
- Directories 0700, files 0600, atomic writes. No full link in logs or errors.
- XDG directories for config, state, cache and runtime files.
- Exit codes: 0 success, 1 failure, 2 wrong usage, 3 not connected, 4 needs elevation.
- Not a terminal: plain text, no colours, no prompts. Respect `NO_COLOR`.
- Proxy listens on 127.0.0.1:2080 unless changed. API on a random local port with
  a random secret.
- hiddify-core 6.2.1, found through `CHIDDIFY_CORE`, then
  `/usr/lib/chiddify/hiddify-core`, then `PATH`.

## Review focus

1. A list with one broken link: every other server is imported (Task 3).
2. An update that fails or is empty: old servers, selection and favourites stay (Task 4).
3. Two servers with the same address and user but another path or SNI: both kept (Task 3).
4. The proxy port is already in use: a clear message, nothing left running (Task 5).
5. Names with control characters or escape sequences: cannot touch the terminal (Task 6).

## Tasks

### Task 1: JSON, paths and safe files

Files: `json/Json`, `store/Paths`, `store/SafeFiles`, `store/FileLock`.

Produces: `Json.parse(String) -> Object` (LinkedHashMap, ArrayList, String, Long,
Double, Boolean, null), `Json.write(Object)`, `Json.pretty(Object)`;
`Paths.of(Map<String,String> env)`; `SafeFiles.write(Path, String)`.

- [x] Tests: round trip with escapes, unicode, nesting and numbers; malformed and
  too deeply nested text throws `JsonException`; XDG variables respected and
  relative ones ignored; written file is 0600 in a 0700 directory and replaces
  the old one whole.
- [x] Implement, run `mvn test`, commit.

### Task 2: model, store and settings

Files: `model/Server`, `model/Profile`, `model/State`, `store/StateStore`, `store/Settings`.

Produces: `Server(id, name, kind, outbound, favourite)`; `Profile` with source, user
agent, interval, enabled, servers, rejected, usage, last result; `State` with
profiles, selected id (or `auto`) and mode; `StateStore.update(UnaryOperator)` under
the lock; `Settings` read from `settings.conf` as `name = value`.

- [x] Tests: state survives a round trip; a file with a newer format number is
  refused, not overwritten; unknown setting or bad value names the line.
- [x] Implement, test, commit.

### Task 3: reading input

Files: `importer/InputReader` (classify, unwrap app links, base64, SIP008),
`importer/CoreParser`, `importer/Importer`, `importer/ServerCheck`.

Produces: `InputReader.read(String) -> Input` (`Subscription(url, name)`,
`Links(list)`, `Document(text)`); `Importer.read(Input, boolean remote) ->
ImportResult(servers, rejected)`; `Rejected(entry, reason)` with the entry shortened
so that it holds no credentials.

- Links are renamed `c0`, `c1`, ... before parsing (fragment, or `ps` in VMess), so
  every result maps back to its line. Real names are put back after.
- A batch that fails is split in half until the bad link is alone.
- Server id: hash of the profile id and the full outbound without its tag.
- [x] Tests: every row of the design's input table that needs no network; one bad
  link among many; `foo://x` and `vless://bad` reported; near-identical servers both
  kept; exact duplicates merged; provider notices on `0.0.0.0` or port 1 rejected
  for subscriptions.
- [x] Implement, test against the real core, commit.

### Task 4: subscriptions

Files: `sub/SubscriptionInfo`, `sub/Fetcher`, `sub/Updater`.

Produces: `Fetcher.fetch(url, userAgent, via) -> Reply(body, headers)`;
`Updater.merge(Profile old, ImportResult, info) -> Profile`.

- [x] Tests with a local HTTP server: headers and `#key: value` lines, base64 titles,
  malformed values ignored; retry as Happ, mihomo and v2rayNG when fewer than three
  servers; own user agent never replaced; failure and empty replies keep the old
  servers; selection and favourites follow a server whose path or name changed;
  size limit and redirect to a non-HTTP address refused.
- [x] Implement, test, commit.

### Task 5: running the core

Files: `core/CoreConfig`, `core/CoreApi`, `core/CoreService`, `core/Tester`.

Produces: `CoreConfig.build(State, Settings, Endpoint)`; `CoreApi.select/mode/delay/
traffic`; `CoreService.start/stop/status` with `systemd-run --user`; `Tester`, which
uses the running core or a temporary one without a proxy port.

- [x] Tests: the config passes the real core's own check; references between
  outbounds are kept; an occupied port gives a clear error; a temporary core is gone
  after a test, also when the test fails.
- [x] Implement, test, commit.

### Task 6: commands

Files: `cli/Main`, `cli/Commands`, `cli/Out`.

`up down restart status use mode list test add sub logs env doctor`, as in the design.

- [x] Tests: usage errors give 2, `status` while disconnected gives 3, `--json` is
  valid JSON, control characters in names are removed, an ambiguous name lists the
  candidates.
- [x] Implement, test, commit.

### Task 7: native build and proof

Files: `scripts/build.sh`, `scripts/fetch-core.sh`, `tests/e2e/`, `docs/`, README.

- [x] Build the native binary in a Debian 13 container.
- [x] In the cui-linux VM, against local VLESS servers: add a subscription, connect,
  switch, test, update, disconnect. Check memory, piped output and leftovers.
- [x] Usage pages for what now exists, and the privacy note in the README. Commit.
