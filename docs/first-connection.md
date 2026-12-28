# First connection

You need Debian 13 or Fedora 44 or 45 on a 64-bit Intel or AMD computer, a systemd user session (any
normal login has one), and chiddify: see [Install](../README.md#install). After that, no
root is needed.

The quickest way is the interface: run `chiddify`, paste your link, press Enter, and press
`Space` to connect. See [The interface](interface.md). The same with commands:

**1. Add your servers.** Put the link in single quotes, because links contain
characters that the shell would change:

    chiddify add 'https://example.com/your-subscription'

A link on the command line stays in your shell history. To avoid that, let chiddify
read it: run `chiddify add -`, paste, press Enter and then `Ctrl+d`.

**2. Test them** (optional). This also works before you connect:

    chiddify test --all

**3. Choose one**, by its name or a part of it. `auto` uses the fastest and is the
default:

    chiddify use frankfurt

**4. Connect:**

    chiddify up

The connection now runs in the background. You can close the terminal.

**5. Use it.** Programs have to be told about the proxy at `127.0.0.1:2080`, which
speaks both HTTP and SOCKS5. For programs that you start in the current shell:

    eval "$(chiddify env)"

In a browser, enter the address in its proxy settings.

To end the connection:

    chiddify down

## When does the connection end?

- When you run `chiddify down`.
- When you shut the computer down. It does not start by itself yet.
- When you log out of your last session on the computer. To keep it running after
  that, allow it once with `sudo loginctl enable-linger "$USER"`.

If the core crashes, systemd starts it again.

## If something does not work

    chiddify doctor      looks for problems
    chiddify logs        shows what the core said
