package com.dolphin.mplayer;

import android.graphics.Bitmap;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URLDecoder;
import java.security.SecureRandom;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 휴대폰으로 긴 값 입력 (0.99, DolphinControl PhoneInput 과 같은 방식): 차에서는 복사·붙여넣기가 안 되므로, 차가 같은 Wi-Fi(휴대폰 핫스팟)에 있을 때
 * 잠깐 작은 웹 페이지를 띄우고 QR 로 주소를 보여 준다. 휴대폰 카메라로 QR 을 찍어 페이지에서 붙여 넣고 [보내기].
 * 안전: Wi-Fi 주소에만 열고(모바일 데이터 쪽엔 안 열림), 주소에 1회용 비밀 코드가 있어야만 응답, 한 번 받으면 또는 5분 뒤 닫음.
 */
public final class PhoneInput {

    private static final String TAG = "PhoneInput";
    private static final long TIMEOUT_MS = 5 * 60_000;
    private static final int MAX_BYTES = 16 * 1024;

    public interface Listener {
        /** 메인 스레드에서 호출. fields = 페이지에서 보낸 값 (이름 → 값) */
        void received(Map<String, String> fields);
    }

    /** 페이지에 보여 줄 입력 칸 */
    public static final class Field {
        final String name, label, hint;
        final boolean multiline;

        public Field(String name, String label, String hint, boolean multiline) {
            this.name = name;
            this.label = label;
            this.hint = hint;
            this.multiline = multiline;
        }
    }

    private final Handler main = new Handler(Looper.getMainLooper());
    private final String title;
    private final Field[] fields;
    private ServerSocket server;
    private String key;
    private volatile boolean closed;

    public PhoneInput(String title, Field... fields) {
        this.title = title;
        this.fields = fields;
    }

    /** 차의 Wi-Fi 주소 (없으면 null = Wi-Fi 에 연결 안 됨) */
    public static InetAddress wifiAddress() {
        try {
            InetAddress other = null;
            for (NetworkInterface ni : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!ni.isUp() || ni.isLoopback()) continue;
                String n = ni.getName();
                if (n.startsWith("rmnet") || n.startsWith("ccmni") || n.startsWith("dummy") || n.startsWith("tun")) continue; // 모바일·VPN
                for (InetAddress a : Collections.list(ni.getInetAddresses())) {
                    if (!(a instanceof Inet4Address) || !a.isSiteLocalAddress()) continue;
                    if (n.startsWith("wlan")) return a;
                    if (other == null) other = a;
                }
            }
            return other;
        } catch (Throwable t) {
            return null;
        }
    }

    /** 서버 시작. @return 휴대폰이 열 주소, Wi-Fi 가 없으면 null */
    public String start(Listener listener) {
        InetAddress addr = wifiAddress();
        if (addr == null) return null;
        try {
            server = new ServerSocket();
            server.bind(new InetSocketAddress(addr, 0));
            server.setSoTimeout(1000);
        } catch (Throwable t) {
            Log.w(TAG, "서버 시작 실패", t);
            return null;
        }
        byte[] r = new byte[12];
        new SecureRandom().nextBytes(r);
        StringBuilder k = new StringBuilder();
        for (byte b : r) k.append("abcdefghijkmnpqrstuvwxyz23456789".charAt((b & 0xff) % 32));
        key = k.toString();
        long until = System.currentTimeMillis() + TIMEOUT_MS;
        Thread t = new Thread(() -> {
            while (!closed && System.currentTimeMillis() < until) {
                try (Socket s = server.accept()) {
                    s.setSoTimeout(5000);
                    handle(s, listener);
                } catch (java.net.SocketTimeoutException ignored) {
                } catch (Throwable e) {
                    if (!closed) Log.w(TAG, "요청 처리 실패", e);
                }
            }
            stop();
        }, "phone-input");
        t.setDaemon(true);
        t.start();
        return "http://" + addr.getHostAddress() + ":" + server.getLocalPort() + "/" + key;
    }

    public void stop() {
        closed = true;
        try {
            if (server != null) server.close();
        } catch (Throwable ignored) {
        }
    }

    public boolean isClosed() {
        return closed;
    }

    // ---------- HTTP (아주 작은 것만) ----------

    private void handle(Socket s, Listener listener) throws Exception {
        InputStream in = s.getInputStream();
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        int headerEnd = -1;
        byte[] chunk = new byte[2048];
        while (headerEnd < 0) {
            int n = in.read(chunk);
            if (n < 0) return;
            buf.write(chunk, 0, n);
            if (buf.size() > MAX_BYTES) return;
            headerEnd = indexOf(buf.toByteArray(), "\r\n\r\n".getBytes("US-ASCII"));
        }
        byte[] all = buf.toByteArray();
        String head = new String(all, 0, headerEnd, "UTF-8");
        String[] lines = head.split("\r\n");
        String[] req = lines[0].split(" ");
        if (req.length < 2) return;
        String method = req[0], path = req[1];
        int len = 0;
        for (String l : lines) if (l.toLowerCase(java.util.Locale.US).startsWith("content-length:")) len = Integer.parseInt(l.substring(15).trim());
        OutputStream out = s.getOutputStream();
        if (!path.equals("/" + key)) { // 비밀 코드가 없으면 아무것도 알려 주지 않음
            respond(out, "404 Not Found", "<p>없는 페이지입니다.</p>");
            return;
        }
        if (method.equals("GET")) {
            respond(out, "200 OK", form());
            return;
        }
        if (!method.equals("POST") || len <= 0 || len > MAX_BYTES) {
            respond(out, "400 Bad Request", "<p>잘못된 요청입니다.</p>");
            return;
        }
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        body.write(all, headerEnd + 4, all.length - headerEnd - 4);
        while (body.size() < len) {
            int n = in.read(chunk);
            if (n < 0) break;
            body.write(chunk, 0, n);
        }
        Map<String, String> got = new LinkedHashMap<>();
        for (String kv : body.toString("UTF-8").split("&")) {
            int e = kv.indexOf('=');
            if (e <= 0) continue;
            String name = URLDecoder.decode(kv.substring(0, e), "UTF-8");
            String value = URLDecoder.decode(kv.substring(e + 1), "UTF-8").trim();
            for (Field f : fields) if (f.name.equals(name)) got.put(name, value);
        }
        respond(out, "200 OK", "<h2>✅ 차로 보냈습니다</h2><p>차 화면을 확인하세요. 이 페이지는 닫아도 됩니다.</p>");
        closed = true; // 한 번만 받음
        main.post(() -> listener.received(got));
    }

    private String form() {
        StringBuilder f = new StringBuilder("<h2>").append(esc(title)).append("</h2><form method='post'>");
        for (Field x : fields) {
            f.append("<label>").append(esc(x.label)).append("</label>");
            if (x.multiline)
                f.append("<textarea name='").append(x.name).append("' rows='3' placeholder='").append(esc(x.hint)).append("'></textarea>");
            else
                f.append("<input name='").append(x.name).append("' placeholder='").append(esc(x.hint)).append("'>");
        }
        return f.append("<button type='submit'>차로 보내기</button></form>").toString();
    }

    private static void respond(OutputStream out, String status, String body) throws Exception {
        String html = "<!doctype html><html><head><meta charset='utf-8'><meta name='viewport' content='width=device-width,initial-scale=1'>"
                + "<title>D-Player</title><style>body{font-family:sans-serif;background:#0E1116;color:#EEF3F8;padding:20px;font-size:18px}"
                + "label{display:block;margin:18px 0 6px;color:#8EC4FF}textarea,input{width:100%;box-sizing:border-box;font-size:18px;padding:12px;"
                + "border-radius:10px;border:1px solid #2C4466;background:#16233A;color:#EEF3F8}button{margin-top:24px;width:100%;padding:16px;"
                + "font-size:20px;border:0;border-radius:12px;background:#4C9AED;color:#fff}</style></head><body>" + body + "</body></html>";
        byte[] b = html.getBytes("UTF-8");
        out.write(("HTTP/1.1 " + status + "\r\nContent-Type: text/html; charset=utf-8\r\nContent-Length: " + b.length
                + "\r\nCache-Control: no-store\r\nConnection: close\r\n\r\n").getBytes("UTF-8"));
        out.write(b);
        out.flush();
    }

    private static String esc(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("'", "&#39;");
    }

    private static int indexOf(byte[] a, byte[] p) {
        outer:
        for (int i = 0; i + p.length <= a.length; i++) {
            for (int j = 0; j < p.length; j++) if (a[i + j] != p[j]) continue outer;
            return i;
        }
        return -1;
    }

    /** QR 코드 그림 */
    public static Bitmap qr(String text, int size) {
        try {
            Map<com.google.zxing.EncodeHintType, Object> hints = new java.util.EnumMap<>(com.google.zxing.EncodeHintType.class);
            hints.put(com.google.zxing.EncodeHintType.MARGIN, 2);
            com.google.zxing.common.BitMatrix m = new com.google.zxing.qrcode.QRCodeWriter()
                    .encode(text, com.google.zxing.BarcodeFormat.QR_CODE, size, size, hints);
            int[] px = new int[size * size];
            for (int y = 0; y < size; y++)
                for (int x = 0; x < size; x++) px[y * size + x] = m.get(x, y) ? 0xFF000000 : 0xFFFFFFFF;
            Bitmap b = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
            b.setPixels(px, 0, size, 0, 0, size, size);
            return b;
        } catch (Throwable t) {
            return null;
        }
    }
}
