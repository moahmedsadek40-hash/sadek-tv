package com.mohamedsadek.tvremote;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URI;
import java.security.SecureRandom;
import java.util.Random;

/**
 * Small RFC 6455 WebSocket client (text frames, ping/pong, fragmentation).
 * No Origin header is sent: LG webOS rejects handshakes that carry one.
 */
public class Ws {

    public interface Listener {
        void onText(String text);
        void onFailure(Exception e);
        void onClosed(String reason);
    }

    private final Socket socket;
    private final InputStream in;
    private final OutputStream out;
    private final Listener listener;
    private final Object writeLock = new Object();
    private final Random rnd = new SecureRandom();
    private volatile boolean closed;
    private Thread reader;

    private Ws(Socket socket, Listener l) throws IOException {
        this.socket = socket;
        this.in = new BufferedInputStream(socket.getInputStream());
        this.out = socket.getOutputStream();
        this.listener = l;
    }

    public static Ws connect(String url, Listener l, int connectTimeoutMs) throws IOException {
        URI u = URI.create(url);
        String scheme = u.getScheme();
        if (scheme == null || !"ws".equalsIgnoreCase(scheme)) {
            throw new IOException("unsupported url: " + url);
        }
        String host = u.getHost();
        if (host == null) throw new IOException("bad host in " + url);
        int port = u.getPort() > 0 ? u.getPort() : 80;
        String path = u.getRawPath();
        if (path == null || path.length() == 0) path = "/";
        if (u.getRawQuery() != null) path = path + "?" + u.getRawQuery();

        Socket s = new Socket();
        s.connect(new InetSocketAddress(host, port), connectTimeoutMs);
        s.setSoTimeout(0);
        s.setTcpNoDelay(true);
        Ws ws = new Ws(s, l);
        ws.handshake(host, port, path);
        ws.start();
        return ws;
    }

    private void handshake(String host, int port, String path) throws IOException {
        byte[] nonce = new byte[16];
        rnd.nextBytes(nonce);
        String key = B64.encode(nonce);
        String req = "GET " + path + " HTTP/1.1\r\n"
                + "Host: " + host + ":" + port + "\r\n"
                + "Upgrade: websocket\r\n"
                + "Connection: Upgrade\r\n"
                + "Sec-WebSocket-Key: " + key + "\r\n"
                + "Sec-WebSocket-Version: 13\r\n"
                + "\r\n";
        out.write(req.getBytes("UTF-8"));
        out.flush();

        StringBuilder head = new StringBuilder();
        int prev3 = -1, prev2 = -1, prev1 = -1, c;
        while ((c = in.read()) >= 0) {
            head.append((char) c);
            if (head.length() > 16384) throw new IOException("handshake response too long");
            if (prev3 == '\r' && prev2 == '\n' && prev1 == '\r' && c == '\n') break;
            prev3 = prev2; prev2 = prev1; prev1 = c;
        }
        String h = head.toString();
        int sp = h.indexOf(' ');
        String status = (sp > 0 && h.length() > sp + 4) ? h.substring(sp + 1, sp + 4) : "";
        if (!"101".equals(status)) {
            String first = h.split("\r\n")[0];
            throw new IOException("handshake refused: " + first);
        }
    }

    private void start() {
        reader = new Thread(new Runnable() {
            public void run() { readLoop(); }
        }, "ws-reader");
        reader.setDaemon(true);
        reader.start();
    }

    private int read1() throws IOException {
        int b = in.read();
        if (b < 0) throw new IOException("stream closed");
        return b;
    }

    private byte[] readN(int n) throws IOException {
        byte[] buf = new byte[n];
        int off = 0;
        while (off < n) {
            int r = in.read(buf, off, n - off);
            if (r < 0) throw new IOException("stream closed");
            off += r;
        }
        return buf;
    }

    private void readLoop() {
        ByteArrayOutputStream acc = null;
        int accOpcode = 0;
        String reason = "closed";
        try {
            while (!closed) {
                int b0 = read1();
                int b1 = read1();
                boolean fin = (b0 & 0x80) != 0;
                int opcode = b0 & 0x0f;
                boolean masked = (b1 & 0x80) != 0;
                long len = b1 & 0x7f;
                if (len == 126) {
                    len = ((long) read1() << 8) | read1();
                } else if (len == 127) {
                    len = 0;
                    for (int i = 0; i < 8; i++) len = (len << 8) | read1();
                }
                if (len > 32L * 1024 * 1024) throw new IOException("frame too large: " + len);
                byte[] mask = masked ? readN(4) : null;
                byte[] payload = readN((int) len);
                if (mask != null) {
                    for (int i = 0; i < payload.length; i++) payload[i] ^= mask[i & 3];
                }
                if (opcode == 0x8) { reason = "server closed"; break; }
                if (opcode == 0x9) { sendFrame(0xA, payload); continue; }
                if (opcode == 0xA) continue;
                if (opcode == 0x0) {
                    if (acc == null) continue;
                    acc.write(payload);
                    if (!fin) continue;
                    byte[] whole = acc.toByteArray();
                    acc = null;
                    if (accOpcode == 1) deliver(new String(whole, "UTF-8"));
                    continue;
                }
                if (opcode == 1 || opcode == 2) {
                    if (!fin) {
                        accOpcode = opcode;
                        acc = new ByteArrayOutputStream();
                        acc.write(payload);
                        continue;
                    }
                    if (opcode == 1) deliver(new String(payload, "UTF-8"));
                    continue;
                }
            }
        } catch (Exception e) {
            if (!closed && listener != null) listener.onFailure(e);
            reason = (e.getMessage() == null) ? "error" : e.getMessage();
        } finally {
            boolean wasClosed = closed;
            closed = true;
            try { socket.close(); } catch (Exception ignored) { }
            if (listener != null && !wasClosed) listener.onClosed(reason);
        }
    }

    private void deliver(String text) {
        if (listener != null) {
            try { listener.onText(text); } catch (Exception ignored) { }
        }
    }

    public boolean isOpen() { return !closed && socket.isConnected() && !socket.isClosed(); }

    public void send(String text) throws IOException {
        if (closed) throw new IOException("socket closed");
        sendFrame(1, text.getBytes("UTF-8"));
    }

    private void sendFrame(int opcode, byte[] payload) throws IOException {
        synchronized (writeLock) {
            ByteArrayOutputStream buf = new ByteArrayOutputStream(payload.length + 14);
            buf.write(0x80 | opcode);
            int len = payload.length;
            if (len < 126) {
                buf.write(0x80 | len);
            } else if (len <= 0xffff) {
                buf.write(0x80 | 126);
                buf.write((len >> 8) & 0xff);
                buf.write(len & 0xff);
            } else {
                buf.write(0x80 | 127);
                for (int i = 7; i >= 0; i--) buf.write((int) (((long) len >> (8 * i)) & 0xff));
            }
            byte[] mask = new byte[4];
            rnd.nextBytes(mask);
            buf.write(mask, 0, 4);
            byte[] m = new byte[len];
            for (int i = 0; i < len; i++) m[i] = (byte) (payload[i] ^ mask[i & 3]);
            buf.write(m, 0, len);
            out.write(buf.toByteArray());
            out.flush();
        }
    }

    public void ping() throws IOException {
        if (!closed) sendFrame(0x9, new byte[0]);
    }

    public void close() {
        if (closed) return;
        closed = true;
        try { sendFrame(0x8, new byte[0]); } catch (Exception ignored) { }
        try { socket.close(); } catch (Exception ignored) { }
    }
}
