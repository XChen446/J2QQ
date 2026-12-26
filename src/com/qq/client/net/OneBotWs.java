package com.qq.client.net;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Random;

import javax.microedition.io.Connector;
import javax.microedition.io.SocketConnection;

import com.qq.client.AppInfo;
import com.qq.client.tls.TlsConnection;
import com.qq.client.util.RandomBytes;

/**
 * OneBot 11 的 WebSocket 客户端:握手、心跳、重连,跑在 SocketConnection 上。
 *
 * 帧的编解码在 WsFrame 里(纯 java.io,可以在桌面 JDK 上自测);
 * 这个类只负责"连接"这件事 —— 开 socket、写握手、维持心跳、断了重连。
 *
 * 三条硬决定(见 HANDOVER §3):
 *   - 不校验 Sec-WebSocket-Accept。那个头是客户端用来验服务器的,忽略即可,
 *     代价是省掉一整个 SHA-1 实现。
 *   - 客户端掩码用 java.util.Random。RFC 只要求"随机",不要求密码学强度。
 *   - 暴露 InputStream 而不是 byte[]。get_friend_list 没有分页,几百好友就是
 *     几百 KB,整棵树进 CLDC 的几百 KB 堆会直接炸。所以 onMessage 拿到的是一个
 *     绑定在帧上的 Reader,调用方一边解析一边丢。
 */
public class OneBotWs implements Runnable, BoundSender {

    // 操作码的别名:调用方不必再引一层 WsFrame
    public static final int OP_TEXT = WsFrame.OP_TEXT;
    public static final int OP_BINARY = WsFrame.OP_BINARY;
    public static final int OP_CLOSE = WsFrame.OP_CLOSE;
    public static final int OP_PING = WsFrame.OP_PING;
    public static final int OP_PONG = WsFrame.OP_PONG;
    public static final int OP_CONTINUATION = WsFrame.OP_CONTINUATION;

    /** 收到一条完整的应用消息(文本帧,已跨分片拼接) */
    public interface Listener {

        /** 握手成功,可以发请求了 */
        void onOpen();

        /**
         * 一条完整的文本消息。Reader 直接读 socket,不回填内存 ——
         * 回调返回前必须读干净(没读完的残料会被丢弃)。
         */
        void onMessage(Json.Reader r);

        /** 连接断开(除非已经 stop(),随后会自动重连) */
        void onClose(String reason);
    }

    private final String host;
    private final int port;
    private final String path;
    private final String token;
    private final Listener listener;
    /** 是否走 TLS(wss://) */
    private final boolean tls;
    private final Random rnd = new Random();

    private volatile boolean wantOpen;
    private volatile boolean handshaked;
    private volatile SocketConnection conn;
    private InputStream in;
    private OutputStream out;
    private Thread thread;
    private Thread heartbeat;
    private volatile boolean hbAlive;
    /** 只在发布或摘除连接、取得流快照时使用，持锁期间不做 I/O。 */
    private final Object stateLock = new Object();
    /** 每条物理连接独立串行写帧，旧写线程不能锁住新连接。 */
    private static final class WriteState {
        boolean fragmented;
        volatile boolean closing;
    }
    private volatile WriteState connToken = new WriteState();

    /** 诊断:最后一次异常/断线原因 */
    public String lastError = "";
    /** 诊断:握手时服务器回的 Sec-WebSocket-Protocol(多数协议端不回) */
    public String negotiatedProtocol = "";
    /** 诊断:重连次数 */
    public int reconnectCount = 0;

    private static final int HEARTBEAT_MS = 25000;

    public OneBotWs(String host, int port, String path, String token, Listener l, boolean tls) {
        this.host = host;
        this.port = port;
        this.path = (path == null || path.length() == 0) ? "/" : path;
        this.token = token == null ? "" : token;
        this.listener = l;
        this.tls = tls;
    }

    /**
     * 从 ws:// 或 wss:// 地址建一个客户端。
     * wss 走自带的 TLS 1.2(tls/TlsConnection),所以 Cloudflare 隧道这类
     * 只暴露 https/wss 的入口也能连。
     */
    public static OneBotWs fromUrl(String url, String token, Listener l) throws IOException {
        if (url == null) {
            throw new IOException("上游地址为空");
        }
        String u = url.trim();
        if (u.length() == 0) {
            throw new IOException("上游地址为空");
        }
        String lower = u.toLowerCase();
        boolean secure = false;
        if (lower.startsWith("wss://")) {
            secure = true;
            u = u.substring(6);
        } else if (lower.startsWith("https://")) {
            secure = true;
            u = u.substring(8);
        } else if (lower.startsWith("ws://")) {
            u = u.substring(5);
        } else if (lower.startsWith("http://")) {
            u = u.substring(7);
        } else if (u.indexOf("://") > 0) {
            throw new IOException("只支持 ws:// 或 wss:// 地址");
        }
        String pathPart = "/";
        int slash = u.indexOf('/');
        if (slash >= 0) {
            pathPart = u.substring(slash);
            u = u.substring(0, slash);
        }
        String hostPart = u;
        int portPart = secure ? 443 : 80;
        int colon = u.indexOf(':');
        if (colon >= 0) {
            hostPart = u.substring(0, colon);
            String p = u.substring(colon + 1);
            try {
                portPart = Integer.parseInt(p);
            } catch (NumberFormatException e) {
                throw new IOException("端口不是数字: " + p);
            }
        }
        if (hostPart.length() == 0) {
            throw new IOException("地址里没有主机名");
        }
        if (portPart <= 0 || portPart > 65535) {
            throw new IOException("端口越界: " + portPart);
        }
        return new OneBotWs(hostPart, portPart, pathPart, token, l, secure);
    }

    // ---------------- 生命周期 ----------------

    public void start() {
        if (thread != null) {
            return;
        }
        wantOpen = true;
        thread = new Thread(this);
        thread.start();
    }

    /** 主动断开,不再重连 */
    public void stop() {
        wantOpen = false;
        hbAlive = false;
        abortConnection();
        Thread t = heartbeat;
        if (t != null) {
            t.interrupt();
        }
        heartbeat = null;
    }

    /** 握手完成且 socket 还活着 */
    public boolean ready() {
        return wantOpen && handshaked && conn != null;
    }

    /** 主动断网不能等正在阻塞的写锁；先摘连接并关闭旧 socket。 */
    private void abortConnection() {
        abortConnectionFor(null);
    }

    private void abortConnectionFor(Object token) {
        SocketConnection c;
        synchronized (stateLock) {
            if (token != null && token != connToken) {
                return;
            }
            handshaked = false;
            connToken = new WriteState();
            c = conn;
            conn = null;
            in = null;
            out = null;
        }
        if (c != null) {
            try {
                c.close();
            } catch (Throwable ignored) {
            }
        }
    }

    // ---------------- 主循环(含重连) ----------------

    public void run() {
        int backoff = 1000;
        while (wantOpen) {
            try {
                connectOnce();
                backoff = 1000;
                startHeartbeat();
                try {
                    listener.onOpen();
                } catch (Throwable t) {
                    lastError = "onOpen: " + describe(t);
                }
                readLoop();
                if (!wantOpen) {
                    break;
                }
                lastError = "连接被对端关闭";
                safeOnClose("连接被对端关闭");
            } catch (Throwable t) {
                if (!wantOpen) {
                    break;
                }
                lastError = describe(t);
                safeOnClose(lastError);
            } finally {
                hbAlive = false;
                Thread hb = heartbeat;
                if (hb != null) {
                    hb.interrupt();
                }
                heartbeat = null;
                abortConnection();
            }
            if (!wantOpen) {
                break;
            }
            try {
                Thread.sleep(backoff);
            } catch (InterruptedException e) {
                // 被 stop() 打断
            }
            if (backoff < 30000) {
                backoff = backoff * 2 > 30000 ? 30000 : backoff * 2;
            }
            reconnectCount++;
        }
        handshaked = false;
    }

    private void safeOnClose(String reason) {
        try {
            listener.onClose(reason);
        } catch (Throwable ignored) {
        }
    }

    private void connectOnce() throws IOException {
        String url = "socket://" + host + ":" + port;
        SocketConnection c = (SocketConnection) Connector.open(url);
        synchronized (stateLock) {
            conn = c;
            if (!wantOpen) {
                throw new IOException("连接已关闭");
            }
        }
        try {
            // 关 Nagle:聊天消息都是小块,攒包只会加延迟
            c.setSocketOption(SocketConnection.DELAY, 0);
        } catch (Throwable ignored) {
            // 个别设备不支持这个选项,不影响功能
        }
        InputStream input = c.openInputStream();
        OutputStream output = c.openOutputStream();
        if (tls) {
            // 先做 TLS 双向流,再在它上面跑 WebSocket 的 HTTP Upgrade
            TlsConnection t = new TlsConnection(input, output, host);
            t.handshake();
            input = t.inputStream();
            output = t.outputStream();
        }
        handshake(input, output);
        synchronized (stateLock) {
            if (!wantOpen || c != conn) {
                throw new IOException("连接已关闭");
            }
            in = input;
            out = output;
            connToken = new WriteState();
            handshaked = true;
        }
    }

    public Object connectionToken() {
        return connToken;
    }

    // ---------------- 握手 ----------------

    private void handshake(InputStream in, OutputStream out) throws IOException {
        byte[] keyBytes = new byte[16];
        RandomBytes.fill(rnd, keyBytes);
        String key = Base64.encode(keyBytes);

        StringBuffer req = new StringBuffer(256);
        req.append("GET ").append(path).append(" HTTP/1.1\r\n");
        req.append("Host: ").append(host).append(':').append(port).append("\r\n");
        req.append("Upgrade: websocket\r\n");
        req.append("Connection: Upgrade\r\n");
        req.append("Sec-WebSocket-Key: ").append(key).append("\r\n");
        req.append("Sec-WebSocket-Version: 13\r\n");
        req.append("User-Agent: ").append(AppInfo.USER_AGENT).append("\r\n");
        if (token.length() > 0) {
            // OneBot 的 access_token 走标准 Bearer
            req.append("Authorization: Bearer ").append(token).append("\r\n");
        }
        req.append("\r\n");

        out.write(req.toString().getBytes("UTF-8"));
        out.flush();

        String statusLine = readLine(in);
        if (statusLine == null || statusLine.length() == 0) {
            throw new IOException("握手无响应");
        }
        int code = parseStatusCode(statusLine);
        if (code != 101) {
            // 把响应头也捞出来:401 基本就是 token 错了,403 是不许访问
            StringBuffer extra = new StringBuffer();
            for (int i = 0; i < 8; i++) {
                String h = readLine(in);
                if (h == null || h.length() == 0) {
                    break;
                }
                extra.append(' ').append(h.trim());
            }
            String hint = "";
            if (code == 401 || code == 403) {
                hint = "(token 不对或未授权)";
            }
            throw new IOException("握手失败 HTTP " + code + hint + ":" + extra);
        }

        negotiatedProtocol = "";
        for (int i = 0; i < 40; i++) {
            String h = readLine(in);
            if (h == null) {
                throw new IOException("握手头被截断");
            }
            if (h.length() == 0) {
                return; // 空行 = 头结束
            }
            int c = h.indexOf(':');
            if (c > 0) {
                String name = h.substring(0, c).trim().toLowerCase();
                String value = h.substring(c + 1).trim();
                if ("sec-websocket-protocol".equals(name)) {
                    negotiatedProtocol = value;
                }
                // Sec-WebSocket-Accept 故意不校验(见类注释)
            }
        }
        throw new IOException("握手头过长");
    }

    private static int parseStatusCode(String statusLine) {
        // "HTTP/1.1 101 Switching Protocols"
        int sp = statusLine.indexOf(' ');
        if (sp < 0) {
            return -1;
        }
        int p = sp + 1;
        int e = p;
        while (e < statusLine.length() && statusLine.charAt(e) >= '0' && statusLine.charAt(e) <= '9') {
            e++;
        }
        if (e == p) {
            return -1;
        }
        try {
            return Integer.parseInt(statusLine.substring(p, e));
        } catch (NumberFormatException ex) {
            return -1;
        }
    }

    /** 逐字节读到 CRLF。握手头只有几百字节,不能为它引入缓冲(会越过帧边界) */
    private static String readLine(InputStream in) throws IOException {
        StringBuffer sb = new StringBuffer(64);
        int c;
        while ((c = in.read()) != -1) {
            if (c == '\n') {
                int n = sb.length();
                if (n > 0 && sb.charAt(n - 1) == '\r') {
                    sb.setLength(n - 1);
                }
                return sb.toString();
            }
            sb.append((char) c);
            if (sb.length() > 1024) {
                throw new IOException("响应行过长");
            }
        }
        return sb.length() == 0 ? null : sb.toString();
    }

    // ---------------- 读循环 ----------------

    private void readLoop() throws IOException {
        WsFrame.FrameReader fr = new WsFrame.FrameReader(in);
        while (wantOpen) {
            WsFrame.Frame f = fr.next();
            if (f == null) {
                return; // 对端正常关闭
            }
            if (f.opcode == OP_PING) {
                byte[] p = readAll(f.payload, 125);
                writeFrame(OP_PONG, p, 0, p.length, true);
                continue;
            }
            if (f.opcode == OP_PONG) {
                drain(f.payload);
                continue;
            }
            if (f.opcode == OP_CLOSE) {
                byte[] p = readAll(f.payload, 125);
                sendCloseReply(p);
                return;
            }
            if (f.opcode == OP_TEXT) {
                Json.Reader r = Json.reader(f.payload);
                try {
                    listener.onMessage(r);
                } catch (Throwable t) {
                    lastError = "onMessage: " + describe(t);
                }
                drain(f.payload);
                continue;
            }
            // 二进制 / 孤立续帧 / 未知操作码:读干净后继续,
            // 不要因为一个怪帧断开整条连接
            drain(f.payload);
        }
    }

    /** 关闭应答最多等 200ms；写入阻塞时直接关闭原连接，避免拖住读线程。 */
    private void sendCloseReply(final byte[] p) {
        final Object lock = new Object();
        final boolean[] done = new boolean[] { false };
        final WriteState token = connToken;
        token.closing = true;
        Thread t = new Thread(new Runnable() {
            public void run() {
                try {
                    writeFrameAt(token, OP_CLOSE, p, 0, p.length, true);
                } catch (Throwable ignored) {
                } finally {
                    synchronized (lock) {
                        done[0] = true;
                        lock.notifyAll();
                    }
                }
            }
        });
        t.start();
        synchronized (lock) {
            long deadline = System.currentTimeMillis() + 200L;
            while (!done[0]) {
                long remain = deadline - System.currentTimeMillis();
                if (remain <= 0) {
                    break;
                }
                try {
                    lock.wait(remain);
                } catch (InterruptedException e) {
                    break;
                }
            }
            if (done[0]) {
                return;
            }
        }
        abortConnectionFor(token);
    }

    private static byte[] readAll(InputStream in, int limit) throws IOException {
        byte[] buf = new byte[limit];
        int off = 0;
        while (off < limit) {
            int n = in.read(buf, off, limit - off);
            if (n <= 0) {
                break;
            }
            off += n;
        }
        if (off == limit) {
            return buf;
        }
        byte[] r = new byte[off];
        System.arraycopy(buf, 0, r, 0, off);
        return r;
    }

    private static void drain(InputStream in) {
        try {
            byte[] buf = new byte[512];
            while (in.read(buf, 0, buf.length) > 0) {
                // 读到 EOF 为止
            }
        } catch (Throwable ignored) {
        }
    }

    // ---------------- 心跳 ----------------

    private void startHeartbeat() {
        hbAlive = true;
        final OneBotWs self = this;
        final WriteState token = connToken;
        Thread t = new Thread(new Runnable() {
            public void run() {
                while (hbAlive) {
                    try {
                        Thread.sleep(HEARTBEAT_MS);
                    } catch (InterruptedException e) {
                        return;
                    }
                    if (!hbAlive) {
                        return;
                    }
                    try {
                        self.writeFrameAt(token, OP_PING, new byte[0], 0, 0, true);
                    } catch (Throwable t2) {
                        // 写失败说明连接已经断了,交给读循环去发现
                        return;
                    }
                }
            }
        });
        t.start();
        heartbeat = t;
    }

    // ---------------- 写 ----------------

    /** 发送一条文本消息 */
    public void sendText(String text) throws IOException {
        sendTextAt(text, connToken);
    }

    public void sendTextAt(String text, Object token) throws IOException {
        if (text == null) {
            return;
        }
        byte[] data = text.getBytes("UTF-8");
        writeFrameAt(token, OP_TEXT, data, 0, data.length, true);
    }

    private static final int STREAM_FRAGMENT_BYTES = 32768;

    /**
     * 发送一条流式文本消息(大 base64 字段):切成 WebSocket 分片,每个分片单独
     * 掩码;分片之间释放锁,让心跳/Pong 控制帧能插入。整个过程中只保留一个
     * 32KB 分片缓冲,不把整段 JSON/Base64 放进堆。
     */
    public void sendTextStream(TextStream text) throws IOException {
        sendTextStreamAt(text, connToken);
    }

    public void sendTextStreamAt(TextStream text, Object token) throws IOException {
        if (text == null) {
            return;
        }
        WriteState state = connToken;
        if (token != state) {
            throw new IOException("连接已变更");
        }
        synchronized (state) {
            outputFor(state, OP_TEXT);
            if (state.fragmented) {
                throw new IOException("已有流式消息在发送");
            }
            state.fragmented = true;
        }
        try {
            long total = text.length();
            long pos = 0;
            boolean first = true;
            byte[] buf = new byte[STREAM_FRAGMENT_BYTES];
            while (true) {
                int n = text.read(buf, 0, buf.length);
                if (n < 0) {
                    break;
                }
                if (n == 0) {
                    continue;
                }
                boolean last = pos + n >= total;
                int opcode = first ? OP_TEXT : OP_CONTINUATION;
                synchronized (state) {
                    writeFrameLocked(state, opcode, last, buf, 0, n, true);
                }
                pos += n;
                first = false;
                if (last) {
                    break;
                }
            }
            if (first) {
                if (total != 0) {
                    throw new IOException("流式帧长度不符: 0/" + total);
                }
                synchronized (state) {
                    writeFrameLocked(state, OP_TEXT, true, buf, 0, 0, true);
                }
            } else if (pos != total) {
                throw new IOException("流式帧长度不符: " + pos + "/" + total);
            }
        } catch (Throwable t) {
            // 可能已经写出半条分片消息，只能终止原连接。
            abortConnectionFor(state);
            if (t instanceof IOException) {
                throw (IOException) t;
            }
            throw new IOException("流式帧写入失败: " + describe(t));
        } finally {
            synchronized (state) {
                state.fragmented = false;
            }
        }
    }

    /**
     * 写一帧。控制帧(心跳/Pong/Close)可以在分片消息发送期间插入;数据帧不允许。
     */
    public void writeFrame(int opcode, byte[] data, int off, int len, boolean mask)
            throws IOException {
        writeFrameAt(connToken, opcode, data, off, len, mask);
    }

    private void writeFrameAt(Object token, int opcode, byte[] data, int off, int len,
            boolean mask) throws IOException {
        WriteState state = connToken;
        if (token != state) {
            throw new IOException("连接已变更");
        }
        synchronized (state) {
            if (state.fragmented
                    && (opcode == OP_TEXT || opcode == OP_BINARY || opcode == OP_CONTINUATION)) {
                throw new IOException("分片消息发送中，不能插入数据帧");
            }
            writeFrameLocked(state, opcode, true, data, off, len, mask);
        }
    }

    private OutputStream outputFor(WriteState state, int opcode) throws IOException {
        synchronized (stateLock) {
            if (state != connToken || out == null || (state.closing && opcode != OP_CLOSE)) {
                throw new IOException("连接已变更");
            }
            return out;
        }
    }

    private void writeFrameLocked(WriteState state, int opcode, boolean fin, byte[] data,
            int off, int len, boolean mask) throws IOException {
        OutputStream o = outputFor(state, opcode);
        byte[] key = null;
        if (mask) {
            key = new byte[4];
            RandomBytes.fill(rnd, key);
        }
        WsFrame.writeFragment(o, fin, opcode, data, off, len, key);
    }

    /** 统一的异常描述(诊断用;跨包调用,所以是 public) */
    public static String describe(Throwable t) {
        String m = t.getClass().getName();
        if (t.getMessage() != null) {
            m = m + ": " + t.getMessage();
        }
        return m;
    }
}
