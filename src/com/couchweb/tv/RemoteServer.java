package com.couchweb.tv;

import android.content.Context;
import android.util.Base64;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArraySet;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class RemoteServer {
    public interface Listener {
        String getStateJson();
        void onCommand(String jsonPayload);
        void onClientCountChanged(int count);
    }

    private static final String WS_GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11";

    private final Context context;
    private final int port;
    private final Listener listener;
    private final ExecutorService pool = Executors.newCachedThreadPool();
    private final Set<WsClient> wsClients = new CopyOnWriteArraySet<>();

    private volatile boolean running = false;
    private ServerSocket serverSocket;

    public RemoteServer(Context context, int port, Listener listener) {
        this.context = context.getApplicationContext();
        this.port = port;
        this.listener = listener;
    }

    public void start() {
        if (running) return;
        running = true;
        pool.execute(() -> {
            try {
                serverSocket = new ServerSocket();
                serverSocket.setReuseAddress(true);
                serverSocket.bind(new InetSocketAddress("0.0.0.0", port));
                while (running) {
                    Socket sock = serverSocket.accept();
                    sock.setTcpNoDelay(true);
                    pool.execute(() -> handleConnection(sock));
                }
            } catch (Exception ignored) {
            }
        });
    }

    public void stop() {
        running = false;
        try {
            if (serverSocket != null) serverSocket.close();
        } catch (Exception ignored) {
        }
        for (WsClient c : wsClients) c.close();
        wsClients.clear();
        pool.shutdownNow();
    }

    public int getClientCount() {
        return wsClients.size();
    }

    public void broadcast(String text) {
        if (wsClients.isEmpty() || !running) return;
        byte[] frame = buildTextFrame(text);
        pool.execute(() -> {
            for (WsClient client : wsClients) {
                if (!client.sendRaw(frame)) {
                    wsClients.remove(client);
                    client.close();
                    listener.onClientCountChanged(wsClients.size());
                }
            }
        });
    }

    private void handleConnection(Socket socket) {
        try {
            BufferedInputStream in = new BufferedInputStream(socket.getInputStream(), 8192);
            OutputStream out = socket.getOutputStream();

            String requestLine = readLine(in);
            if (requestLine == null || requestLine.isEmpty()) {
                socket.close();
                return;
            }
            String[] parts = requestLine.split(" ");
            if (parts.length < 2) {
                socket.close();
                return;
            }
            String method = parts[0].toUpperCase(Locale.US);
            String path = parts[1];
            int q = path.indexOf('?');
            if (q >= 0) path = path.substring(0, q);

            Map<String, String> headers = new HashMap<>();
            String line;
            while ((line = readLine(in)) != null && !line.isEmpty()) {
                int colon = line.indexOf(':');
                if (colon > 0) {
                    headers.put(line.substring(0, colon).trim().toLowerCase(Locale.US),
                            line.substring(colon + 1).trim());
                }
            }

            if ("/ws".equals(path) && "websocket".equalsIgnoreCase(headers.get("upgrade"))) {
                handleWebSocket(socket, in, out, headers);
                return;
            }

            if ("OPTIONS".equals(method)) {
                writeHttp(out, 204, "No Content", "text/plain", new byte[0]);
                socket.close();
                return;
            }

            if ("GET".equals(method) && "/api/state".equals(path)) {
                byte[] body = listener.getStateJson().getBytes(StandardCharsets.UTF_8);
                writeHttp(out, 200, "OK", "application/json; charset=utf-8", body);
                socket.close();
                return;
            }

            if ("POST".equals(method) && "/api/cmd".equals(path)) {
                int len = 0;
                try {
                    len = Integer.parseInt(headers.getOrDefault("content-length", "0"));
                } catch (Exception ignored) {
                }
                if (len > 0 && len <= 65536) {
                    byte[] body = readExact(in, len);
                    String payload = new String(body, StandardCharsets.UTF_8);
                    listener.onCommand(payload);
                }
                byte[] resp = "{\"ok\":true}".getBytes(StandardCharsets.UTF_8);
                writeHttp(out, 200, "OK", "application/json; charset=utf-8", resp);
                socket.close();
                return;
            }

            if ("GET".equals(method)) {
                serveAsset(out, path);
                socket.close();
                return;
            }

            writeHttp(out, 404, "Not Found", "text/plain", "Not Found".getBytes(StandardCharsets.UTF_8));
            socket.close();
        } catch (Exception e) {
            try { socket.close(); } catch (Exception ignored) {}
        }
    }

    private void serveAsset(OutputStream out, String path) throws IOException {
        String assetName;
        String mime;
        if ("/".equals(path) || "/index.html".equals(path)) {
            assetName = "remote/index.html";
            mime = "text/html; charset=utf-8";
        } else if ("/manifest.json".equals(path)) {
            assetName = "remote/manifest.json";
            mime = "application/manifest+json; charset=utf-8";
        } else if ("/remote.css".equals(path)) {
            assetName = "remote/remote.css";
            mime = "text/css; charset=utf-8";
        } else if ("/remote.js".equals(path) || "/gestures.js".equals(path) || "/sw.js".equals(path)) {
            assetName = "remote" + path;
            mime = "text/javascript; charset=utf-8";
        } else if ("/manrope.woff2".equals(path)) {
            assetName = "remote/manrope.woff2";
            mime = "font/woff2";
        } else if ("/icon-192.png".equals(path) || "/icon-512.png".equals(path)) {
            assetName = "remote" + path;
            mime = "image/png";
        } else if ("/icon.png".equals(path) || "/apple-touch-icon.png".equals(path)) {
            assetName = "remote/icon.png";
            mime = "image/png";
        } else if ("/icon.svg".equals(path)) {
            assetName = "remote/icon.svg";
            mime = "image/svg+xml";
        } else {
            writeHttp(out, 404, "Not Found", "text/plain", "Not Found".getBytes(StandardCharsets.UTF_8));
            return;
        }
        try (InputStream is = context.getAssets().open(assetName)) {
            byte[] bytes = readAll(is);
            writeHttp(out, 200, "OK", mime, bytes);
        } catch (IOException e) {
            writeHttp(out, 404, "Not Found", "text/plain", "Asset missing".getBytes(StandardCharsets.UTF_8));
        }
    }

    private void writeHttp(OutputStream out, int code, String status, String contentType, byte[] body) throws IOException {
        String header = "HTTP/1.1 " + code + " " + status + "\r\n"
                + "Content-Type: " + contentType + "\r\n"
                + "Content-Length: " + body.length + "\r\n"
                + "Cache-Control: no-cache\r\n"
                + "Access-Control-Allow-Origin: *\r\n"
                + "Access-Control-Allow-Methods: GET, POST, OPTIONS\r\n"
                + "Access-Control-Allow-Headers: Content-Type\r\n"
                + "Connection: close\r\n\r\n";
        out.write(header.getBytes(StandardCharsets.US_ASCII));
        if (body.length > 0) out.write(body);
        out.flush();
    }

    private void handleWebSocket(Socket socket, InputStream in, OutputStream out, Map<String, String> headers) throws Exception {
        String key = headers.get("sec-websocket-key");
        if (key == null) {
            socket.close();
            return;
        }
        MessageDigest sha1 = MessageDigest.getInstance("SHA-1");
        byte[] digest = sha1.digest((key + WS_GUID).getBytes(StandardCharsets.US_ASCII));
        String accept = Base64.encodeToString(digest, Base64.NO_WRAP);

        String resp = "HTTP/1.1 101 Switching Protocols\r\n"
                + "Upgrade: websocket\r\n"
                + "Connection: Upgrade\r\n"
                + "Sec-WebSocket-Accept: " + accept + "\r\n\r\n";
        out.write(resp.getBytes(StandardCharsets.US_ASCII));
        out.flush();

        WsClient client = new WsClient(socket, out);
        wsClients.add(client);
        listener.onClientCountChanged(wsClients.size());

        // Send initial state immediately
        client.sendRaw(buildTextFrame(listener.getStateJson()));

        try {
            while (running && !socket.isClosed()) {
                int b0 = in.read();
                if (b0 < 0) break;
                int b1 = in.read();
                if (b1 < 0) break;

                int opcode = b0 & 0x0F;
                boolean masked = (b1 & 0x80) != 0;
                long payloadLen = b1 & 0x7F;
                if (payloadLen == 126) {
                    int h = in.read(), l = in.read();
                    if (h < 0 || l < 0) break;
                    payloadLen = ((h & 0xFF) << 8) | (l & 0xFF);
                } else if (payloadLen == 127) {
                    byte[] ext = readExact(in, 8);
                    payloadLen = 0;
                    for (int i = 0; i < 8; i++) payloadLen = (payloadLen << 8) | (ext[i] & 0xFF);
                }
                if (payloadLen > 131072) break;

                byte[] maskKey = masked ? readExact(in, 4) : null;
                byte[] payload = payloadLen > 0 ? readExact(in, (int) payloadLen) : new byte[0];
                if (masked && maskKey != null) {
                    for (int i = 0; i < payload.length; i++) {
                        payload[i] ^= maskKey[i & 3];
                    }
                }

                if (opcode == 0x8) { // Close
                    break;
                } else if (opcode == 0x9) { // Ping -> Pong
                    client.sendRaw(buildFrame(0xA, payload));
                } else if (opcode == 0x1) { // Text
                    String msg = new String(payload, StandardCharsets.UTF_8);
                    if ("state".equals(msg)) {
                        client.sendRaw(buildTextFrame(listener.getStateJson()));
                    } else {
                        listener.onCommand(msg);
                    }
                }
            }
        } finally {
            wsClients.remove(client);
            client.close();
            listener.onClientCountChanged(wsClients.size());
        }
    }

    private static byte[] buildTextFrame(String text) {
        return buildFrame(0x1, text.getBytes(StandardCharsets.UTF_8));
    }

    private static byte[] buildFrame(int opcode, byte[] payload) {
        int len = payload.length;
        ByteArrayOutputStream bos = new ByteArrayOutputStream(len + 10);
        bos.write(0x80 | (opcode & 0x0F));
        if (len < 126) {
            bos.write(len);
        } else if (len <= 65535) {
            bos.write(126);
            bos.write((len >>> 8) & 0xFF);
            bos.write(len & 0xFF);
        } else {
            bos.write(127);
            for (int i = 7; i >= 0; i--) bos.write((int) ((len >>> (8 * i)) & 0xFF));
        }
        bos.write(payload, 0, len);
        return bos.toByteArray();
    }

    private static String readLine(InputStream in) throws IOException {
        ByteArrayOutputStream bos = new ByteArrayOutputStream(128);
        int b;
        while ((b = in.read()) != -1) {
            if (b == '\n') break;
            if (b != '\r') bos.write(b);
            if (bos.size() > 8192) break;
        }
        if (b == -1 && bos.size() == 0) return null;
        return new String(bos.toByteArray(), StandardCharsets.US_ASCII);
    }

    private static byte[] readExact(InputStream in, int len) throws IOException {
        byte[] buf = new byte[len];
        int off = 0;
        while (off < len) {
            int r = in.read(buf, off, len - off);
            if (r < 0) throw new IOException("EOF");
            off += r;
        }
        return buf;
    }

    private static byte[] readAll(InputStream in) throws IOException {
        ByteArrayOutputStream bos = new ByteArrayOutputStream(4096);
        byte[] buf = new byte[4096];
        int r;
        while ((r = in.read(buf)) != -1) bos.write(buf, 0, r);
        return bos.toByteArray();
    }

    private static class WsClient {
        private final Socket socket;
        private final OutputStream out;

        WsClient(Socket socket, OutputStream out) {
            this.socket = socket;
            this.out = out;
        }

        synchronized boolean sendRaw(byte[] frame) {
            try {
                out.write(frame);
                out.flush();
                return true;
            } catch (IOException e) {
                return false;
            }
        }

        void close() {
            try { socket.close(); } catch (Exception ignored) {}
        }
    }
}
