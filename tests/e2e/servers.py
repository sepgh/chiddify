#!/usr/bin/env python3
"""Local servers and a subscription for the end-to-end test.

usage: servers.py XRAY CORE DIRECTORY HOST [LISTEN]

XRAY and CORE are the Xray and hiddify-core programs, DIRECTORY gets the configs and keys, HOST is this
machine's address as the client sees it, and LISTEN is the address to listen on (default 127.0.0.1).
Needs openssl.

Servers A and B are Xray, each with four kinds of VLESS: REALITY, REALITY with XHTTP, WebSocket and mKCP.
Server C is hiddify-core with other protocols, most of them with a TLS certificate of its own. When the
client is on this machine (LISTEN is given), C also has a server that listens on IPv6.
Each answers http://check.test/ with its own name, which shows which one carried a request, and sends UDP
packets for check.test back with its name in front. A and B also answer for one advertising name, to test
lists of names. Runs until it is stopped.
"""
import base64
import http.server
import json
import pathlib
import signal
import socket
import ssl
import subprocess
import sys
import threading
import time
import uuid

XRAY, CORE, DIRECTORY, HOST = sys.argv[1], sys.argv[2], pathlib.Path(sys.argv[3]), sys.argv[4]
LISTEN = sys.argv[5] if len(sys.argv) > 5 else "127.0.0.1"
SUBSCRIPTION = 19080
# The site that REALITY servers imitate. It runs here, so that no test depends on a site elsewhere.
SITE, SITE_PORT = "site.test", 19443
# The servers also answer for this address, for clients that cannot send a name. It belongs to nobody.
PAGE = "203.0.113.7"

DIRECTORY.mkdir(parents=True, exist_ok=True)
user = str(uuid.uuid4())
keys = [line.split(": ", 1)[1].strip()
        for line in subprocess.run([XRAY, "x25519"], check=True, capture_output=True, text=True).stdout.splitlines()]
reality = {"security": "reality", "realitySettings": {
    "dest": f"127.0.0.1:{SITE_PORT}", "serverNames": [SITE], "privateKey": keys[0], "shortIds": ["ab12"]}}


def inbound(port, network, **stream):
    client = {"id": user}
    if network == "raw":
        client["flow"] = "xtls-rprx-vision"
    return {"listen": LISTEN, "port": port, "protocol": "vless",
            "settings": {"clients": [client], "decryption": "none"},
            "streamSettings": {"network": network, **stream}}


def server(name, port, page):
    allow = {"firewall": [{"action": "allow"}]}
    config = {
        "log": {"loglevel": "error"},
        "inbounds": [inbound(port, "raw", **reality),
                     inbound(port + 1, "xhttp", xhttpSettings={"path": "/x"}, **reality),
                     inbound(port + 2, "ws", wsSettings={"path": "/w"}),
                     inbound(port + 3, "kcp", finalmask={"udp": [{"type": "mkcp-legacy"}]})],
        "outbounds": [{"protocol": "freedom", "tag": "direct", "settings": allow},
                      {"protocol": "freedom", "tag": "page", "settings": {"redirect": f"127.0.0.1:{page}", **allow}}],
        "routing": {"rules": [{"type": "field", "domain": ["full:check.test", "full:pagead2.googlesyndication.com"], "outboundTag": "page"},
                              {"type": "field", "ip": [PAGE], "outboundTag": "page"}]}}
    path = DIRECTORY / f"{name}.json"
    path.write_text(json.dumps(config))
    start = f"vless://{user}@{HOST}"
    secure = f"security=reality&pbk={keys[1]}&sid=ab12&sni={SITE}&fp=chrome"
    return path, [f"{start}:{port}?{secure}&flow=xtls-rprx-vision&type=tcp#{name}-reality",
                  f"{start}:{port + 1}?{secure}&type=xhttp&path=%2Fx&mode=auto#{name}-xhttp",
                  f"{start}:{port + 2}?security=none&type=ws&path=%2Fw#{name}-ws",
                  f"{start}:{port + 3}?security=none&type=kcp&headerType=none#{name}-kcp"]


def make_certificate(host):
    certificate, key = DIRECTORY / f"{host}.pem", DIRECTORY / f"{host}.key"
    subprocess.run(["openssl", "req", "-x509", "-newkey", "ec", "-pkeyopt", "ec_paramgen_curve:prime256v1", "-nodes",
                    "-days", "30", "-subj", f"/CN={host}", "-addext", f"subjectAltName=DNS:{host}",
                    "-keyout", str(key), "-out", str(certificate)], check=True, capture_output=True)
    return certificate, key


def site():
    """A TLS 1.3 site with HTTP/2 in its handshake, which is all that REALITY looks at."""
    context = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
    context.minimum_version = ssl.TLSVersion.TLSv1_3
    context.load_cert_chain(*make_certificate(SITE))
    context.set_alpn_protocols(["h2", "http/1.1"])

    def serve(plain):
        try:
            plain.settimeout(10)
            with context.wrap_socket(plain, server_side=True) as secure:
                while secure.recv(4096):
                    pass
        except OSError:
            pass

    def run():
        while True:
            threading.Thread(target=serve, args=(listener.accept()[0],), daemon=True).start()

    listener = socket.create_server(("127.0.0.1", SITE_PORT))
    threading.Thread(target=run, daemon=True).start()


def other_protocols(name, port, page):
    """hiddify-core as a server."""
    certificate, key = make_certificate("tls.test")
    def tls(*alpn):
        return {"tls": {"enabled": True, "server_name": "tls.test", "certificate_path": str(certificate),
                        "key_path": str(key), **({"alpn": list(alpn)} if alpn else {})}}

    secret = base64.urlsafe_b64encode(b"aes-256-gcm:" + user.encode()).decode().rstrip("=")
    vmess = base64.b64encode(json.dumps({"v": "2", "ps": f"{name}-vmess", "add": HOST, "port": str(port + 3), "id": user,
                                         "aid": "0", "scy": "auto", "net": "ws", "path": "/v", "tls": ""}).encode()).decode()
    query = "security=tls&sni=tls.test&allowInsecure=1"
    kinds = [
        ("trojan", {"users": [{"password": user}], **tls()}, f"trojan://{user}@%s?{query}&type=tcp"),
        ("vless", {"users": [{"uuid": user}], **tls("h2"), "transport": {"type": "grpc", "service_name": "g"}},
         f"vless://{user}@%s?{query}&type=grpc&serviceName=g&encryption=none"),
        ("vless", {"users": [{"uuid": user}], **tls(), "transport": {"type": "httpupgrade", "path": "/u"}},
         f"vless://{user}@%s?{query}&type=httpupgrade&path=%%2Fu&encryption=none"),
        ("vmess", {"users": [{"uuid": user}], "transport": {"type": "ws", "path": "/v"}}, "vmess://" + vmess),
        ("shadowsocks", {"method": "aes-256-gcm", "password": user}, f"ss://{secret}@%s"),
        ("hysteria2", {"users": [{"password": user}], **tls("h3")}, f"hysteria2://{user}@%s?sni=tls.test&insecure=1"),
        ("tuic", {"users": [{"uuid": user, "password": "p"}], **tls("h3")},
         f"tuic://{user}:p@%s?sni=tls.test&alpn=h3&allow_insecure=1&congestion_control=bbr"),
        ("anytls", {"users": [{"password": user}], **tls()}, f"anytls://{user}@%s?sni=tls.test&insecure=1")]
    names = ["trojan", "grpc", "httpupgrade", "vmess", "shadowsocks", "hysteria2", "tuic", "anytls"]
    inbounds, more = [], []
    for i, ((kind, options, link), label) in enumerate(zip(kinds, names)):
        inbounds.append({"type": kind, "tag": label, "listen": LISTEN, "listen_port": port + i, **options})
        more.append(link if kind == "vmess" else link % f"{HOST}:{port + i}" + f"#{name}-{label}")
    if LISTEN.startswith("127.") and len(sys.argv) > 5:
        inbounds.append({"type": "shadowsocks", "tag": "ipv6", "listen": "::1", "listen_port": port + 20,
                         "method": "aes-256-gcm", "password": user})
        more.append(f"ss://{secret}@[::1]:{port + 20}#{name}-ipv6")
    path = DIRECTORY / f"{name}.json"
    path.write_text(json.dumps({
        "log": {"level": "error"},
        "inbounds": inbounds,
        "outbounds": [{"type": "direct", "tag": "internet"},
                      {"type": "direct", "tag": "page", "domain_resolver": "names"}],
        "dns": {"servers": [{"type": "local", "tag": "dns"},
                            {"type": "hosts", "tag": "names", "predefined": {"check.test": "127.0.0.1"}}]},
        "route": {
            "default_domain_resolver": "dns",
            "rules": [
                {"ip_cidr": [PAGE], "outbound": "page", "override_address": "127.0.0.1", "override_port": page},
                {"domain": ["check.test"], "outbound": "page", "override_address": "127.0.0.1", "override_port": page},
                # AnyTLS sends UDP over TCP, and the core does not compare its names with the rule above.
                {"inbound": ["anytls"], "network": "udp", "outbound": "page"}],
            "final": "internet"}}))
    return path, more


def echo(port, name):
    """Sends every UDP packet back with the server's name in front."""
    udp = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
    udp.bind(("127.0.0.1", port))

    def run():
        while True:
            data, sender = udp.recvfrom(2048)
            udp.sendto(f"exit={name} ".encode() + data, sender)

    threading.Thread(target=run, daemon=True).start()


def pages(port, answer):
    class Handler(http.server.BaseHTTPRequestHandler):
        def do_GET(self):
            status, headers, body = answer(self.path)
            self.send_response(status)
            for key, value in headers.items():
                self.send_header(key, value)
            self.end_headers()
            self.wfile.write(body.encode())

        def log_message(self, *_):
            pass

    web = http.server.ThreadingHTTPServer((LISTEN if port == SUBSCRIPTION else "127.0.0.1", port), Handler)
    threading.Thread(target=web.serve_forever, daemon=True).start()


programs, links = [], []
for name, port, page in (("A", 19100, 19091), ("B", 19200, 19092), ("C", 19300, 19093)):
    if name == "C":
        path, more = other_protocols(name, port, page)
        programs.append([CORE, "srun", "-c", str(path)])
    else:
        path, more = server(name, port, page)
        programs.append([XRAY, "run", "-c", str(path)])
    links += more
    pages(page, lambda _, name=name: (200, {}, f"exit={name}\n"))
    echo(page, name)


def subscription(path):
    if path != "/all":
        return 404, {}, ""
    body = "\n".join([*links, "foo://unknown", "vless://bad#nouser"])
    return 200, {"profile-title": "base64:" + base64.b64encode("Test sub ✓".encode()).decode(),
                 "subscription-userinfo": "upload=1000000; download=2000000; total=10000000000; expire=1900000000",
                 "profile-update-interval": "6"}, base64.b64encode(body.encode()).decode()


pages(SUBSCRIPTION, subscription)
site()
running = [subprocess.Popen(command, cwd=DIRECTORY, stdout=subprocess.DEVNULL) for command in programs]


def answers(port):
    """REALITY servers pass a stranger on to the real site, which they can only do once they reached it."""
    command = ["openssl", "s_client", "-connect", f"{LISTEN}:{port}", "-servername", SITE, "-verify_return_error",
               "-CAfile", str(DIRECTORY / f"{SITE}.pem")]
    try:
        return subprocess.run(command, stdin=subprocess.DEVNULL, capture_output=True, timeout=5).returncode == 0
    except subprocess.TimeoutExpired:
        return False


signal.signal(signal.SIGTERM, lambda *_: sys.exit(0))
try:
    # After its start, Xray studies the real site for some seconds, and REALITY connections are slow or fail.
    time.sleep(12)
    for port in (19100, 19101, 19200, 19201):
        for _ in range(30):
            if answers(port):
                break
            time.sleep(1)
        else:
            sys.exit(f"the REALITY server on port {port} does not reach {SITE}")
    print(f"ready: {len(links)} servers, http://{HOST}:{SUBSCRIPTION}/all", flush=True)
    signal.pause()
finally:
    for process in running:
        process.terminate()
