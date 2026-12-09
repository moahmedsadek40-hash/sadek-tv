"""Simulated LG webOS / Samsung Tizen TV for testing the app's protocol layer."""
import base64, hashlib, json, socket, struct, sys, threading, urllib.parse

GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11"
LOG = []
LOCK = threading.Lock()


def log(**kw):
    with LOCK:
        LOG.append(kw)


def rd(conn, n):
    b = b""
    while len(b) < n:
        c = conn.recv(n - len(b))
        if not c:
            raise EOFError("closed")
        b += c
    return b


def handshake(conn):
    data = b""
    while b"\r\n\r\n" not in data:
        c = conn.recv(4096)
        if not c:
            return None
        data += c
    head, rest = data.split(b"\r\n\r\n", 1)
    lines = head.decode("utf-8", "replace").split("\r\n")
    reqline = lines[0]
    headers = {}
    for line in lines[1:]:
        if ":" in line:
            k, v = line.split(":", 1)
            headers[k.strip().lower()] = v.strip()
    if "origin" in headers:
        log(event="origin-header-present", value=headers["origin"])
        conn.close()
        raise AssertionError("client sent an Origin header")
    key = headers["sec-websocket-key"]
    acc = base64.b64encode(hashlib.sha1((key + GUID).encode()).digest()).decode()
    conn.sendall(("HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\n"
                  "Connection: Upgrade\r\nSec-WebSocket-Accept: " + acc + "\r\n\r\n").encode())
    return {"request": reqline, "headers": headers, "rest": rest}


def recv_frame(conn):
    h = rd(conn, 2)
    op = h[0] & 0x0F
    masked = h[1] & 0x80
    ln = h[1] & 0x7F
    if ln == 126:
        ln = struct.unpack(">H", rd(conn, 2))[0]
    elif ln == 127:
        ln = struct.unpack(">Q", rd(conn, 8))[0]
    mask = rd(conn, 4) if masked else None
    payload = rd(conn, ln)
    if mask:
        payload = bytes(payload[i] ^ mask[i % 4] for i in range(len(payload)))
    return op, payload


def send_text(conn, text):
    payload = text.encode("utf-8")
    h = bytes([0x81])
    n = len(payload)
    if n < 126:
        h += bytes([n])
    elif n < 65536:
        h += bytes([126]) + struct.pack(">H", n)
    else:
        h += bytes([127]) + struct.pack(">Q", n)
    conn.sendall(h + payload)


def send_ping(conn):
    conn.sendall(bytes([0x89, 0x00]))


def serve_lg(main_port, ptr_port, reject_first=False):
    srv = socket.socket()
    srv.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
    srv.bind(("127.0.0.1", main_port))
    srv.listen(4)
    log(event="lg-listening", port=main_port)

    def handle(conn):
        try:
            info = handshake(conn)
            if info is None:
                return
            log(event="lg-handshake", request=info["request"])
            while True:
                op, payload = recv_frame(conn)
                if op == 0x8:
                    log(event="lg-client-close")
                    return
                if op == 0x9:
                    conn.sendall(bytes([0x8A, 0x00]))
                    log(event="lg-got-ping")
                    continue
                if op == 0xA:
                    log(event="lg-got-pong")
                    continue
                msg = json.loads(payload.decode("utf-8"))
                t = msg.get("type")
                if t == "register":
                    pl = msg.get("payload", {})
                    man = pl.get("manifest", {})
                    perms = man.get("permissions", [])
                    log(event="lg-register", pairingType=pl.get("pairingType"),
                        hasClientKey=("client-key" in pl),
                        manifestPerms=len(perms),
                        appVersion=man.get("appVersion"),
                        signed=bool(man.get("signed")),
                        signedNames=len(man.get("signed", {}).get("localizedAppNames", {})),
                        hasInputText=("CONTROL_INPUT_TEXT" in perms),
                        hasMouseKb=("CONTROL_MOUSE_AND_KEYBOARD" in perms),
                        forcePairing=pl.get("forcePairing"))
                    if reject_first and len([e for e in LOG if e["event"] == "lg-register"]) == 1:
                        send_text(conn, json.dumps({"type": "error", "id": msg.get("id"),
                                                    "error": "403 blacklisted certificate detected"}))
                        continue
                    send_text(conn, json.dumps({"type": "response", "id": msg.get("id"),
                                                "payload": {"pairingType": "PROMPT"}}))
                    send_text(conn, json.dumps({"type": "registered", "id": msg.get("id"),
                                                "payload": {"client-key": "test-client-key-42"}}))
                elif t == "request":
                    uri = msg.get("uri")
                    if uri == "ssap://com.webos.service.networkinput/getPointerInputSocket":
                        send_text(conn, json.dumps({"type": "response", "id": msg.get("id"),
                                                    "payload": {"socketPath":
                                                    "ws://127.0.0.1:%d/resources/pointer" % ptr_port}}))
                    else:
                        log(event="lg-request", uri=uri, payload=msg.get("payload"))
                        send_text(conn, json.dumps({"type": "response", "id": msg.get("id"),
                                                    "payload": {"returnValue": True}}))
                else:
                    log(event="lg-unknown", msg=msg)
        except AssertionError as e:
            log(event="ASSERT", what=str(e))
        except Exception as e:
            log(event="lg-end", err=repr(e))
        finally:
            try:
                conn.close()
            except Exception:
                pass

    def handle_ptr(conn):
        try:
            info = handshake(conn)
            log(event="ptr-handshake", request=info["request"] if info else None)
            while True:
                op, payload = recv_frame(conn)
                if op == 0x8:
                    return
                if op == 0x9:
                    conn.sendall(bytes([0x8A, 0x00]))
                    continue
                if op == 0xA:
                    continue
                # Faithful webOS pointer socket: messages are key:value lines,
                # one per line, terminated by a blank line. Anything else is ignored.
                txt = payload.decode("utf-8", "replace")
                if not txt.endswith("\n\n"):
                    log(event="ptr-bad-frame", raw=txt)
                    continue
                msg = {}
                bad = False
                for line in txt[:-2].split("\n"):
                    if ":" not in line:
                        bad = True
                        break
                    k, v = line.split(":", 1)
                    msg[k] = v
                if bad or "type" not in msg:
                    log(event="ptr-bad-frame", raw=txt)
                    continue
                log(event="ptr-command", msg=msg)
        except Exception as e:
            log(event="ptr-end", err=repr(e))
        finally:
            try:
                conn.close()
            except Exception:
                pass

    def ptr_server():
        s = socket.socket()
        s.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
        s.bind(("127.0.0.1", ptr_port))
        s.listen(2)
        log(event="ptr-listening", port=ptr_port)
        while True:
            c, _ = s.accept()
            threading.Thread(target=handle_ptr, args=(c,), daemon=True).start()

    threading.Thread(target=ptr_server, daemon=True).start()
    while True:
        c, _ = srv.accept()
        threading.Thread(target=handle, args=(c,), daemon=True).start()


def serve_samsung(port):
    srv = socket.socket()
    srv.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
    srv.bind(("127.0.0.1", port))
    srv.listen(4)
    log(event="ss-listening", port=port)

    def handle(conn):
        try:
            info = handshake(conn)
            if info is None:
                return
            req = info["request"]
            log(event="ss-handshake", request=req)
            q = urllib.parse.urlparse(req.split(" ")[1])
            params = urllib.parse.parse_qs(q.query)
            name = params.get("name", [""])[0]
            try:
                decoded = base64.b64decode(name).decode("utf-8")
            except Exception:
                decoded = "BAD"
            log(event="ss-name", decoded=decoded, path=q.path)
            send_text(conn, json.dumps({"event": "ms.channel.connect", "id": "conn",
                                        "data": {"token": "test-token-7"}}))
            while True:
                op, payload = recv_frame(conn)
                if op == 0x8:
                    return
                if op == 0x9:
                    conn.sendall(bytes([0x8A, 0x00]))
                    continue
                if op == 0xA:
                    continue
                msg = json.loads(payload.decode("utf-8"))
                p = msg.get("params", {})
                if p.get("TypeOfRemote") == "SendInputString":
                    log(event="ss-text", text=base64.b64decode(p["Cmd"]).decode("utf-8"))
                else:
                    log(event="ss-key", cmd=p.get("Cmd"), key=p.get("DataOfCmd"))
        except AssertionError as e:
            log(event="ASSERT", what=str(e))
        except Exception as e:
            log(event="ss-end", err=repr(e))
        finally:
            try:
                conn.close()
            except Exception:
                pass

    while True:
        c, _ = srv.accept()
        threading.Thread(target=handle, args=(c,), daemon=True).start()


if __name__ == "__main__":
    mode = sys.argv[1]
    outfile = sys.argv[2]
    args = sys.argv[3:]
    reject = False
    if args and args[-1] == "reject":
        reject = True
        args = args[:-1]
    if mode == "lg":
        threading.Thread(target=serve_lg, args=(int(args[0]), int(args[1]), reject),
                         daemon=True).start()
    else:
        threading.Thread(target=serve_samsung, args=(int(args[0]),), daemon=True).start()
    import time
    deadline = time.time() + float(args[-1])
    while time.time() < deadline:
        time.sleep(0.2)
    with open(outfile, "w") as f:
        json.dump(LOG, f, ensure_ascii=False, indent=1)
    print("wrote", outfile, len(LOG), "events")
