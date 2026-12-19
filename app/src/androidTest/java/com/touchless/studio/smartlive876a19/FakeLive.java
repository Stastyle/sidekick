package com.touchless.studio.smartlive876a19;

import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * A stand-in for the Gemini Live API that runs on this phone: the same WebSocket handshake and messages,
 * with canned transcripts. Session n answers the 2nd audio chunk with the interim text "shalom", the 4th with
 * the final text "shalom olam n", and the end of the audio with the final text "tail n". With a script it
 * speaks the script instead: one line every 1.2 seconds of audio, word by word as interim text, then final.
 */
final class FakeLive implements Closeable {
    private static final String CRLF = "\r\n";
    private static final String GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11";

    final ServerSocket server;
    final List<String> setups = Collections.synchronizedList(new ArrayList<String>());
    final AtomicInteger connections = new AtomicInteger(), audio = new AtomicInteger(), streamEnds = new AtomicInteger();
    /** Close with code 1007 and this reason right after the setup message. */
    volatile String rejectReason;
    /** Answer the handshake with this HTTP status and an error body instead of accepting it. */
    volatile int httpStatus;
    /** Cut the first session, without a close frame, after this many audio chunks. */
    volatile int dropAfterAudio;
    /** Lines to say, over and over, one per 12 chunks; the place in the script carries over to the next session. */
    volatile String[] script;
    private final AtomicInteger scripted = new AtomicInteger();
    private volatile boolean closed;

    FakeLive() throws IOException {
        server = new ServerSocket(0, 20, InetAddress.getByName("127.0.0.1"));
        Thread t = new Thread(this::acceptLoop, "fake-live");
        t.setDaemon(true);
        t.start();
    }

    String url() {
        return "ws://127.0.0.1:" + server.getLocalPort() + "/ws/fake?key=test";
    }

    @Override
    public void close() {
        closed = true;
        try {
            server.close();
        } catch (IOException ignored) {
        }
    }

    private void acceptLoop() {
        while (!closed) {
            try {
                final Socket s = server.accept();
                final int number = connections.incrementAndGet();
                Thread t = new Thread(() -> serve(s, number), "fake-live-" + number);
                t.setDaemon(true);
                t.start();
            } catch (IOException e) {
                return;
            }
        }
    }

    private static byte[] content(String field, String text) throws Exception {
        return new JSONObject().put("serverContent", new JSONObject().put(field, new JSONObject().put("text", text))).toString()
                .getBytes(StandardCharsets.UTF_8);
    }

    private void serve(Socket s, int number) {
        try {
            InputStream in = new BufferedInputStream(s.getInputStream());
            OutputStream out = s.getOutputStream();
            String head = readHead(in);
            if (httpStatus != 0) {
                byte[] body = new JSONObject().put("error", new JSONObject().put("message", "Permission denied")).toString()
                        .getBytes(StandardCharsets.UTF_8);
                out.write(("HTTP/1.1 " + httpStatus + " Refused" + CRLF + "Content-Type: application/json" + CRLF
                        + "Content-Length: " + body.length + CRLF + CRLF).getBytes(StandardCharsets.ISO_8859_1));
                out.write(body);
                out.flush();
                return;
            }
            String key = "";
            for (String line : head.split(CRLF)) {
                if (line.toLowerCase(Locale.US).startsWith("sec-websocket-key:")) key = line.substring(line.indexOf(':') + 1).trim();
            }
            String accept = Base64.getEncoder().encodeToString(
                    MessageDigest.getInstance("SHA-1").digest((key + GUID).getBytes(StandardCharsets.ISO_8859_1)));
            out.write(("HTTP/1.1 101 Switching Protocols" + CRLF + "Upgrade: websocket" + CRLF + "Connection: Upgrade" + CRLF
                    + "Sec-WebSocket-Accept: " + accept + CRLF + CRLF).getBytes(StandardCharsets.ISO_8859_1));
            out.flush();

            int heard = 0;
            while (true) {
                int b0 = in.read();
                if (b0 < 0) return;
                int b1 = one(in);
                int opcode = b0 & 0x0F;
                long len = b1 & 0x7F;
                if (len == 126) {
                    len = (one(in) << 8) | one(in);
                } else if (len == 127) {
                    len = 0;
                    for (int i = 0; i < 8; i++) len = (len << 8) | one(in);
                }
                byte[] mask = new byte[4];
                if ((b1 & 0x80) != 0) fully(in, mask);
                byte[] p = new byte[(int) len];
                fully(in, p);
                for (int i = 0; i < p.length; i++) p[i] ^= mask[i & 3];

                if (opcode == 0x8) {
                    send(out, 0x8, p);
                    return;
                }
                if (opcode == 0x9) {
                    send(out, 0xA, p);
                    continue;
                }
                if (opcode != 0x1) continue;
                JSONObject message = new JSONObject(new String(p, StandardCharsets.UTF_8));
                if (message.has("setup")) {
                    setups.add(message.toString());
                    String reject = rejectReason;
                    if (reject != null) {
                        byte[] reason = reject.getBytes(StandardCharsets.UTF_8);
                        byte[] payload = new byte[2 + reason.length];
                        payload[0] = (byte) (1007 >>> 8);
                        payload[1] = (byte) 1007;
                        System.arraycopy(reason, 0, payload, 2, reason.length);
                        send(out, 0x8, payload);
                        Thread.sleep(200);
                        return;
                    }
                    // like Gemini, the answers come in binary frames
                    send(out, 0x2, new JSONObject().put("setupComplete", new JSONObject()).toString().getBytes(StandardCharsets.UTF_8));
                    continue;
                }
                JSONObject input = message.optJSONObject("realtimeInput");
                if (input == null) continue;
                String[] lines = script;
                if (input.has("audio")) {
                    audio.incrementAndGet();
                    heard++;
                    if (lines != null) {
                        int k = scripted.getAndIncrement();
                        String line = lines[(k / 12) % lines.length];
                        int step = k % 12;
                        if (step >= 2 && step <= 9) {
                            String[] words = line.split(" ");
                            int count = Math.max(1, words.length * (step - 1) / 8);
                            StringBuilder said = new StringBuilder();
                            for (int i = 0; i < count && i < words.length; i++) said.append(i == 0 ? "" : " ").append(words[i]);
                            send(out, 0x2, content("interimInputTranscription", said.toString()));
                        } else if (step == 10) {
                            send(out, 0x2, content("inputTranscription", line));
                        }
                        continue;
                    }
                    if (number == 1 && dropAfterAudio > 0 && heard >= dropAfterAudio) return;
                    if (heard == 2) send(out, 0x2, content("interimInputTranscription", "shalom"));
                    if (heard == 4) send(out, 0x1, content("inputTranscription", "shalom olam " + number));
                } else if (input.optBoolean("audioStreamEnd")) {
                    streamEnds.incrementAndGet();
                    if (lines == null) send(out, 0x2, content("inputTranscription", "tail " + number));
                }
            }
        } catch (Exception ignored) {
        } finally {
            try {
                s.close();
            } catch (IOException ignored) {
            }
        }
    }

    private static void send(OutputStream out, int opcode, byte[] p) throws IOException {
        ByteArrayOutputStream f = new ByteArrayOutputStream();
        f.write(0x80 | opcode);
        if (p.length < 126) {
            f.write(p.length);
        } else if (p.length <= 0xFFFF) {
            f.write(126);
            f.write(p.length >>> 8);
            f.write(p.length);
        } else {
            f.write(127);
            for (int s = 56; s >= 0; s -= 8) f.write((int) (((long) p.length) >>> s));
        }
        f.write(p, 0, p.length);
        synchronized (out) {
            out.write(f.toByteArray());
            out.flush();
        }
    }

    private static int one(InputStream in) throws IOException {
        int b = in.read();
        if (b < 0) throw new EOFException();
        return b;
    }

    private static void fully(InputStream in, byte[] buf) throws IOException {
        int off = 0;
        while (off < buf.length) {
            int n = in.read(buf, off, buf.length - off);
            if (n < 0) throw new EOFException();
            off += n;
        }
    }

    private static String readHead(InputStream in) throws IOException {
        ByteArrayOutputStream head = new ByteArrayOutputStream();
        int state = 0;
        while (head.size() < 16384) {
            int b = one(in);
            head.write(b);
            if (b == 13) state = (state == 2) ? 3 : 1;
            else if (b == 10) state = (state == 1) ? 2 : (state == 3) ? 4 : 0;
            else state = 0;
            if (state == 4) return new String(head.toByteArray(), StandardCharsets.ISO_8859_1);
        }
        throw new IOException("head too long");
    }
}
