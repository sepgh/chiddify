#!/usr/bin/env python3
"""Local VLESS servers and a subscription for the end-to-end test.

usage: servers.py XRAY DIRECTORY HOST

XRAY is the Xray program, DIRECTORY gets the configs and keys, and HOST is this machine's address as the
client sees it. Two servers, A and B, each listen on four ports: REALITY, REALITY with XHTTP, WebSocket and
mKCP. Both answer http://check.test/ with their own name, which shows which one carried a request.
Runs until it is stopped. Everything listens on 127.0.0.1 only.
"""
import base64
import http.server
import json
import pathlib
import signal
import subprocess
import sys
import threading
import uuid

XRAY, DIRECTORY, HOST = sys.argv[1], pathlib.Path(sys.argv[2]), sys.argv[3]
SUBSCRIPTION = 19080
SITE = "www.debian.org"

DIRECTORY.mkdir(parents=True, exist_ok=True)
user = str(uuid.uuid4())
keys = [line.split(": ", 1)[1].strip()
        for line in subprocess.run([XRAY, "x25519"], check=True, capture_output=True, text=True).stdout.splitlines()]
reality = {"security": "reality", "realitySettings": {
    "dest": SITE + ":443", "serverNames": [SITE], "privateKey": keys[0], "shortIds": ["ab12"]}}


def inbound(port, network, **stream):
    client = {"id": user}
    if network == "raw":
        client["flow"] = "xtls-rprx-vision"
    return {"listen": "127.0.0.1", "port": port, "protocol": "vless",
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
        "routing": {"rules": [{"type": "field", "domain": ["full:check.test"], "outboundTag": "page"}]}}
    path = DIRECTORY / f"{name}.json"
    path.write_text(json.dumps(config))
    start = f"vless://{user}@{HOST}"
    secure = f"security=reality&pbk={keys[1]}&sid=ab12&sni={SITE}&fp=chrome"
    return path, [f"{start}:{port}?{secure}&flow=xtls-rprx-vision&type=tcp#{name}-reality",
                  f"{start}:{port + 1}?{secure}&type=xhttp&path=%2Fx&mode=auto#{name}-xhttp",
                  f"{start}:{port + 2}?security=none&type=ws&path=%2Fw#{name}-ws",
                  f"{start}:{port + 3}?security=none&type=kcp&headerType=none#{name}-kcp"]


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

    web = http.server.ThreadingHTTPServer(("127.0.0.1", port), Handler)
    threading.Thread(target=web.serve_forever, daemon=True).start()


configs, links = [], []
for name, port, page in (("A", 19100, 19091), ("B", 19200, 19092)):
    path, more = server(name, port, page)
    configs.append(path)
    links += more
    pages(page, lambda _, name=name: (200, {}, f"exit={name}\n"))


def subscription(path):
    if path == "/broken":
        return 200, {}, "<html>login</html>"
    chosen = links if path == "/all" else links[:3] if path == "/few" else None
    if chosen is None:
        return 404, {}, ""
    body = "\n".join([*chosen, "foo://unknown", "vless://bad#nouser"])
    return 200, {"profile-title": "base64:" + base64.b64encode("Test sub ✓".encode()).decode(),
                 "subscription-userinfo": "upload=1000000; download=2000000; total=10000000000; expire=1900000000",
                 "profile-update-interval": "6"}, base64.b64encode(body.encode()).decode()


pages(SUBSCRIPTION, subscription)
running = [subprocess.Popen([XRAY, "run", "-c", str(path)], stdout=subprocess.DEVNULL) for path in configs]
print(f"subscription: http://{HOST}:{SUBSCRIPTION}/all", flush=True)
signal.signal(signal.SIGTERM, lambda *_: sys.exit(0))
try:
    signal.pause()
finally:
    for process in running:
        process.terminate()
