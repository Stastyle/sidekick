package com.touchless.studio.smartlive876a19;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.Locale;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLPeerUnverifiedException;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

/**
 * A small WebSocket client (RFC 6455) over plain Java sockets: TLS with hostname verification, text frames out,
 * text or binary frames in (both delivered as UTF-8 text), fragments, ping / pong and close frames.
 * One reader thread and one writer thread per connection; listener calls come from the reader thread.
 */
public final class Ws {

    public interface Listener {
        /** The handshake is done; frames can be sent. */
        void onOpen();

        /** A whole message (text, or binary decoded as UTF-8). */
        void onText(String text);

        /** The connection ended after it was open. Code 1006 = lost without a close frame. */
        void onClosed(int code, String reason);

        /** It never opened: httpStatus is the handshake's HTTP status, or 0 for a network / TLS problem. */
        void onFailure(int httpStatus, String message);
    }

    private static final String GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11";
    private static final String CRLF = "\r\n";
    private static final int MAX_MESSAGE = 8 * 1024 * 1024;
    private static final byte[] POISON = new byte[0];
    private static final SecureRandom RANDOM = new SecureRandom();

    private final URI uri;
    private final Listener listener;
    private final LinkedBlockingQueue<byte[]> queue = new LinkedBlockingQueue<>();
    private final AtomicLong queuedBytes = new AtomicLong();
    private volatile Socket socket;
    private volatile boolean open;
    private volatile boolean done;
    private volatile boolean closeSent;
    private int connectTimeoutMs = 15000;
    private int idleTimeoutMs = 60000;
    private int pingEveryMs = 20000;

    public Ws(String url, Listener listener) {
        this.uri = URI.create(url);
        this.listener = listener;
    }

    /** Times in milliseconds; idle = how long without any frame from the server before the link counts as dead. */
    public Ws timeouts(int connectMs, int idleMs, int pingMs) {
        connectTimeoutMs = connectMs;
        idleTimeoutMs = idleMs;
        pingEveryMs = pingMs;
        return this;
    }

    public void connect() {
        Thread t = new Thread(this::run, "ws-reader");
        t.setDaemon(true);
        t.start();
    }

    public boolean isOpen() {
        return open && !done;
    }

    /** Bytes waiting to be written (a stalled network makes this grow). */
    public long queuedBytes() {
        return queuedBytes.get();
    }

    public boolean sendText(String text) {
        if (!isOpen() || closeSent) return false;
        enqueue(frame(0x1, text.getBytes(StandardCharsets.UTF_8), mask()));
        return true;
    }

    /** Starts a clean close; the socket is cut shortly after even when the server does not answer. */
    public void close(int code, String reason) {
        if (done) return;
        if (open && !closeSent) {
            closeSent = true;
            enqueue(frame(0x8, closePayload(code, reason), mask()));
            Thread t = new Thread(() -> {
                try {
                    Thread.sleep(1500);
                } catch (InterruptedException ignored) {
                }
                shutdown();
            }, "ws-close");
            t.setDaemon(true);
            t.start();
        } else {
            shutdown();
        }
    }

    /** Cuts the connection at once, without a close frame. */
    public void cancel() {
        shutdown();
    }

    // ---- frames (static and pure, so they can be tested) ----

    static byte[] mask() {
        byte[] m = new byte[4];
        RANDOM.nextBytes(m);
        return m;
    }

    static byte[] closePayload(int code, String reason) {
        byte[] r = reason == null ? new byte[0] : reason.getBytes(StandardCharsets.UTF_8);
        int n = Math.min(r.length, 120);
        byte[] p = new byte[2 + n];
        p[0] = (byte) (code >>> 8);
        p[1] = (byte) code;
        System.arraycopy(r, 0, p, 2, n);
        return p;
    }

    /** One final client frame: masked, as the protocol demands of clients. */
    static byte[] frame(int opcode, byte[] payload, byte[] mask) {
        int len = payload.length;
        int header = 2 + (len < 126 ? 0 : len <= 0xFFFF ? 2 : 8) + 4;
        byte[] f = new byte[header + len];
        int i = 0;
        f[i++] = (byte) (0x80 | opcode);
        if (len < 126) {
            f[i++] = (byte) (0x80 | len);
        } else if (len <= 0xFFFF) {
            f[i++] = (byte) (0x80 | 126);
            f[i++] = (byte) (len >>> 8);
            f[i++] = (byte) len;
        } else {
            f[i++] = (byte) (0x80 | 127);
            long l = len;
            for (int s = 56; s >= 0; s -= 8) f[i++] = (byte) (l >>> s);
        }
        System.arraycopy(mask, 0, f, i, 4);
        i += 4;
        for (int k = 0; k < len; k++) f[i + k] = (byte) (payload[k] ^ mask[k & 3]);
        return f;
    }

    static String acceptFor(String key) throws Exception {
        MessageDigest sha1 = MessageDigest.getInstance("SHA-1");
        return Base64.getEncoder().encodeToString(sha1.digest((key + GUID).getBytes(StandardCharsets.ISO_8859_1)));
    }

    // ---- connection ----

    private void enqueue(byte[] frame) {
        queuedBytes.addAndGet(frame.length);
        queue.offer(frame);
    }

    private void shutdown() {
        done = true;
        queue.offer(POISON);
        Socket s = socket;
        if (s != null) {
            try {
                s.close();
            } catch (IOException ignored) {
            }
        }
    }

    private void run() {
        InputStream in;
        OutputStream out;
        try {
            String host = uri.getHost();
            boolean tls = "wss".equalsIgnoreCase(uri.getScheme());
            int port = uri.getPort() > 0 ? uri.getPort() : (tls ? 443 : 80);
            Socket plain = new Socket();
            socket = plain;
            plain.connect(new InetSocketAddress(host, port), connectTimeoutMs);
            plain.setTcpNoDelay(true);
            if (tls) {
                SSLSocket ssl = (SSLSocket) ((SSLSocketFactory) SSLSocketFactory.getDefault()).createSocket(plain, host, port, true);
                socket = ssl;
                SSLParameters p = ssl.getSSLParameters();
                p.setEndpointIdentificationAlgorithm("HTTPS");
                ssl.setSSLParameters(p);
                ssl.setSoTimeout(connectTimeoutMs);
                ssl.startHandshake();
                if (!HttpsURLConnection.getDefaultHostnameVerifier().verify(host, ssl.getSession()))
                    throw new SSLPeerUnverifiedException("Certificate does not match " + host);
            }
            if (done) throw new IOException("cancelled");
            socket.setSoTimeout(connectTimeoutMs);
            in = new BufferedInputStream(socket.getInputStream(), 16 * 1024);
            out = socket.getOutputStream();

            byte[] nonce = new byte[16];
            RANDOM.nextBytes(nonce);
            String key = Base64.getEncoder().encodeToString(nonce);
            String path = (uri.getRawPath() == null || uri.getRawPath().isEmpty() ? "/" : uri.getRawPath())
                    + (uri.getRawQuery() == null ? "" : "?" + uri.getRawQuery());
            boolean defaultPort = port == (tls ? 443 : 80);
            String request = "GET " + path + " HTTP/1.1" + CRLF
                    + "Host: " + host + (defaultPort ? "" : ":" + port) + CRLF
                    + "Upgrade: websocket" + CRLF
                    + "Connection: Upgrade" + CRLF
                    + "Sec-WebSocket-Key: " + key + CRLF
                    + "Sec-WebSocket-Version: 13" + CRLF
                    + "User-Agent: SmartLive-Android" + CRLF
                    + CRLF;
            out.write(request.getBytes(StandardCharsets.ISO_8859_1));
            out.flush();

            String head = readHead(in);
            String[] lines = head.split(CRLF);
            String[] status = lines[0].split(" ", 3);
            int code = status.length > 1 ? parseInt(status[1]) : 0;
            String accept = null;
            int contentLength = -1;
            for (int i = 1; i < lines.length; i++) {
                int c = lines[i].indexOf(':');
                if (c < 0) continue;
                String name = lines[i].substring(0, c).trim().toLowerCase(Locale.US);
                String value = lines[i].substring(c + 1).trim();
                if (name.equals("sec-websocket-accept")) accept = value;
                else if (name.equals("content-length")) contentLength = parseInt(value);
            }
            if (code != 101) {
                String body = readBody(in, contentLength);
                fail(code, body.isEmpty() ? (status.length > 2 ? status[2] : "HTTP " + code) : body);
                return;
            }
            if (accept == null || !accept.equals(acceptFor(key))) {
                fail(0, "Bad WebSocket handshake");
                return;
            }
            socket.setSoTimeout(idleTimeoutMs);
        } catch (Exception e) {
            if (!done) fail(0, describe(e));
            else shutdown();
            return;
        }

        open = true;
        Thread writer = new Thread(() -> write(out), "ws-writer");
        writer.setDaemon(true);
        writer.start();
        try {
            listener.onOpen();
        } catch (RuntimeException ignored) {
        }

        int closeCode = 1006;
        String closeReason = "";
        try {
            ByteArrayOutputStream message = null;
            while (!done) {
                int b0 = in.read();
                if (b0 < 0) throw new EOFException();
                int b1 = readByte(in);
                boolean fin = (b0 & 0x80) != 0;
                int opcode = b0 & 0x0F;
                boolean masked = (b1 & 0x80) != 0;
                long len = b1 & 0x7F;
                if (len == 126) {
                    len = (readByte(in) << 8) | readByte(in);
                } else if (len == 127) {
                    len = 0;
                    for (int i = 0; i < 8; i++) len = (len << 8) | readByte(in);
                }
                if (len < 0 || len > MAX_MESSAGE) throw new IOException("Frame too large");
                byte[] m = null;
                if (masked) {
                    m = new byte[4];
                    readFully(in, m);
                }
                byte[] payload = new byte[(int) len];
                readFully(in, payload);
                if (m != null) for (int i = 0; i < payload.length; i++) payload[i] ^= m[i & 3];

                if (opcode == 0x8) {
                    if (payload.length >= 2) {
                        closeCode = ((payload[0] & 0xFF) << 8) | (payload[1] & 0xFF);
                        closeReason = new String(payload, 2, payload.length - 2, StandardCharsets.UTF_8);
                    } else {
                        closeCode = 1005;
                    }
                    if (!closeSent) {
                        closeSent = true;
                        enqueue(frame(0x8, closePayload(closeCode == 1005 ? 1000 : closeCode, ""), mask()));
                        try {
                            Thread.sleep(150);
                        } catch (InterruptedException ignored) {
                        }
                    }
                    break;
                } else if (opcode == 0x9) {
                    if (!closeSent) enqueue(frame(0xA, payload, mask()));
                } else if (opcode == 0xA) {
                    // a pong: any frame keeps the idle timer fresh
                } else if (opcode == 0x1 || opcode == 0x2) {
                    if (fin) {
                        deliver(payload);
                    } else {
                        message = new ByteArrayOutputStream(Math.max(1024, payload.length * 2));
                        message.write(payload, 0, payload.length);
                    }
                } else if (opcode == 0x0) {
                    if (message == null) throw new IOException("Unexpected continuation frame");
                    if (message.size() + payload.length > MAX_MESSAGE) throw new IOException("Message too large");
                    message.write(payload, 0, payload.length);
                    if (fin) {
                        byte[] whole = message.toByteArray();
                        message = null;
                        deliver(whole);
                    }
                }
            }
        } catch (SocketTimeoutException e) {
            closeReason = "No answer from the server";
        } catch (Exception e) {
            closeReason = done ? "" : describe(e);
        }
        boolean local = done && closeCode == 1006;
        shutdown();
        open = false;
        try {
            if (local) listener.onClosed(1000, "");
            else listener.onClosed(closeCode, closeReason);
        } catch (RuntimeException ignored) {
        }
    }

    private void write(OutputStream out) {
        long lastPing = System.currentTimeMillis();
        try {
            while (!done) {
                byte[] f = queue.poll(1000, TimeUnit.MILLISECONDS);
                if (f == POISON) break;
                if (f != null) {
                    out.write(f);
                    queuedBytes.addAndGet(-f.length);
                    if (queue.isEmpty()) out.flush();
                }
                long now = System.currentTimeMillis();
                if (pingEveryMs > 0 && now - lastPing >= pingEveryMs && !closeSent) {
                    lastPing = now;
                    out.write(frame(0x9, new byte[0], mask()));
                    out.flush();
                }
            }
        } catch (Exception e) {
            // the reader notices the dead socket and reports it
            Socket s = socket;
            if (s != null) {
                try {
                    s.close();
                } catch (IOException ignored) {
                }
            }
        }
    }

    private void deliver(byte[] payload) {
        try {
            listener.onText(new String(payload, StandardCharsets.UTF_8));
        } catch (RuntimeException ignored) {
        }
    }

    private void fail(int status, String message) {
        shutdown();
        try {
            listener.onFailure(status, message == null ? "" : message);
        } catch (RuntimeException ignored) {
        }
    }

    private static String describe(Exception e) {
        String m = e.getMessage();
        String name = e.getClass().getSimpleName();
        return m == null || m.isEmpty() ? name : name + ": " + m;
    }

    private static int parseInt(String s) {
        try {
            return Integer.parseInt(s.trim());
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    private static int readByte(InputStream in) throws IOException {
        int b = in.read();
        if (b < 0) throw new EOFException();
        return b;
    }

    private static void readFully(InputStream in, byte[] buf) throws IOException {
        int off = 0;
        while (off < buf.length) {
            int n = in.read(buf, off, buf.length - off);
            if (n < 0) throw new EOFException();
            off += n;
        }
    }

    /** The HTTP response head, up to and without the blank line. */
    private static String readHead(InputStream in) throws IOException {
        ByteArrayOutputStream head = new ByteArrayOutputStream(512);
        int state = 0;
        while (head.size() < 32 * 1024) {
            int b = readByte(in);
            head.write(b);
            if (b == 13) state = (state == 2) ? 3 : 1;
            else if (b == 10) state = (state == 1) ? 2 : (state == 3) ? 4 : 0;
            else state = 0;
            if (state == 4) return new String(head.toByteArray(), StandardCharsets.ISO_8859_1).trim();
        }
        throw new IOException("HTTP response head too long");
    }

    /** Up to 4 KB of an error response's body, for the message shown to the user. */
    private String readBody(InputStream in, int contentLength) {
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        try {
            socket.setSoTimeout(1500);
            int want = contentLength >= 0 ? Math.min(contentLength, 4096) : 4096;
            byte[] buf = new byte[1024];
            while (body.size() < want) {
                int n = in.read(buf, 0, Math.min(buf.length, want - body.size()));
                if (n < 0) break;
                body.write(buf, 0, n);
            }
        } catch (IOException ignored) {
        }
        return new String(body.toByteArray(), StandardCharsets.UTF_8).trim();
    }
}
