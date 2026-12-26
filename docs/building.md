# Building and testing

You need git, curl and podman. The build runs in a Debian 13 container with a pinned,
checksummed GraalVM, and takes a few minutes the first time.

    git clone https://github.com/sepgh/chiddify.git
    cd chiddify
    scripts/fetch-core.sh        downloads the pinned hiddify-core into .core/
    scripts/build.sh             writes build/chiddify

Until there is a package, tell chiddify where the core is, and put it on your path:

    export CHIDDIFY_CORE="$PWD/.core/hiddify-core"
    install -D build/chiddify ~/.local/bin/chiddify

## Tests

    mvn test                     needs Java 25; uses the core from .core/

The tests start real cores under a systemd unit of their own. Tests that need the core
or a systemd session are skipped when it is missing.

The end-to-end test uses two local VLESS servers and a second machine, such as the
[cui-linux test VM](https://github.com/sepgh/cui-linux/blob/main/docs/testing.md).
On the first machine, with an [Xray](https://github.com/XTLS/Xray-core) program:

    tests/e2e/servers.py ./xray /tmp/chiddify-servers 10.0.2.2

On the second, where `10.0.2.2` is the first one's address:

    CHIDDIFY_CORE=~/core/hiddify-core ./client.sh ~/chiddify 10.0.2.2
