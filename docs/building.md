# Building and testing

You need git, curl and podman. The build runs in a Debian 13 container with a pinned,
checksummed GraalVM, and takes a few minutes the first time.

    git clone https://github.com/sepgh/chiddify.git
    cd chiddify
    scripts/fetch-core.sh        downloads the pinned hiddify-core into .core/
    scripts/build.sh             writes build/chiddify
    scripts/package.sh           writes build/chiddify_VERSION_amd64.deb and build/chiddify-VERSION-1.x86_64.rpm

Install the package with `sudo apt install ./build/chiddify_*_amd64.deb` or
`sudo dnf install ./build/chiddify-*.x86_64.rpm`. To use the program
without installing it, tell it where the core is, and put it on your path:

    export CHIDDIFY_CORE="$PWD/.core/hiddify-core"
    install -D build/chiddify ~/.local/bin/chiddify

## Tests

    mvn test                     needs Java 25; uses the core from .core/

The tests start real cores under a systemd unit of their own. Tests that need the core
or a systemd session are skipped when it is missing.

The end-to-end test uses local servers with VLESS (REALITY, XHTTP, WebSocket, mKCP, gRPC,
HTTPUpgrade), Trojan, VMess, Shadowsocks, Hysteria2, TUIC and AnyTLS, over TCP and UDP. On
one computer, wait for the line "ready" before you start the second command:

    tests/e2e/fetch-xray.sh /tmp/xray
    tests/e2e/servers.py /tmp/xray/xray .core/hiddify-core /tmp/servers 127.0.0.2 127.0.0.2
    CHIDDIFY_CORE=$PWD/.core/hiddify-core tests/e2e/client.sh $PWD/build/chiddify 127.0.0.2

`tests/e2e/package.sh` installs, reinstalls and removes the package, with this test in between.
It changes the system, so run it in a VM such as the
[cui-linux test VM](https://github.com/sepgh/cui-linux/blob/main/docs/testing.md). There, the
servers can stay on the first computer, started with `10.0.2.2` and without a last argument:

    ./package.sh chiddify_0.4.0_amd64.deb - 10.0.2.2

`tests/e2e/update.sh` installs a copy of the package that trusts a key made for the test, updates it
from a releases page on the same computer, offers it changed files, and returns to the first
version. It changes the system too, and needs only the package:

    tests/e2e/update.sh build/chiddify_0.4.0_amd64.deb

`tests/e2e/terminal.py build/chiddify` runs the interface in a pseudo-terminal. It checks the start time,
memory and idle CPU, and that the terminal is as before after every way to end. It changes nothing.

`tests/e2e/service.sh` tests the system service and TUN. It changes the network of the computer it runs on, and the
servers must be on another one:

    tests/e2e/service.sh build/chiddify_0.4.0_amd64.deb 10.0.2.2

`tests/e2e/container.sh` runs these four tests in a Debian or Fedora container with systemd. Your own system
stays as it is:

    tests/e2e/container.sh fedora 45 build/chiddify-0.4.0-1.x86_64.rpm /tmp/xray/xray
    tests/e2e/container.sh debian 13 build/chiddify_0.4.0_amd64.deb /tmp/xray/xray service

GitHub runs all of this for every pull request, except for the VM.
