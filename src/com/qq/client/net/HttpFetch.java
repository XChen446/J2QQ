package com.qq.client.net;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Hashtable;

import javax.microedition.io.Connector;
import javax.microedition.io.SocketConnection;

import com.qq.client.tls.TlsConnection;

/**
 * 极简 HTTPS 客户端:TLS 用自带的 TlsConnection,HTTP 只实现 GET。
 *
 * 只给媒体下载(头像/聊天图片)用,所以够用就行:
 *   - 只处理 https://,http 由 ImageLoader 继续走平台 HttpConnection
 *   - 支持 Content-Length / chunked / 读到 EOF 三种收尾
 *   - 不跟随重定向,不处理 100-continue
 *
 * 核心方法 doGet 接 InputStream/OutputStream,不碰 javax.microedition.io ——
 * 这样它在桌面 JDK 上也能自测(test 里用 java.net.Socket 喂进来)。
 */
public final class HttpFetch {

    private HttpFetch() {
    }

    /** 失败返回 null,不抛异常(调用方是图片加载线程) */
    public static byte[] httpsGet(String url, int maxBytes) {
        if (url == null || !url.startsWith("https://")) {
            return null;
        }
        String u = url.substring(8);
        String host;
        int port = 443;
        String path = "/";
        int slash = u.indexOf('/');
        if (slash >= 0) {
            path = u.substring(slash);
            u = u.substring(0, slash);
        }
        int colon = u.indexOf(':');
        if (colon >= 0) {
            host = u.substring(0, colon);
            try {
                port = Integer.parseInt(u.substring(colon + 1));
            } catch (NumberFormatException e) {
                return null;
            }
        } else {
            host = u;
        }
        SocketConnection sc = null;
        try {
            sc = (SocketConnection) Connector.open("socket://" + host + ":" + port);
            return doGet(sc.openInputStream(), sc.openOutputStream(), host, port, path, maxBytes);
        } catch (Throwable t) {
            return null;
        } finally {
            if (sc != null) {
                try {
                    sc.close();
                } catch (Throwable ignored) {
                }
            }
        }
    }

    /** 流式 HTTPS GET:body 直接写入 dst,不整段进内存;返回字节数 */
    public static long httpsDownload(String url, OutputStream dst) throws IOException {
        if (url == null || !url.startsWith("https://")) {
            throw new IOException("not https url");
        }
        String u = url.substring(8);
        String host;
        int port = 443;
        String path = "/";
        int slash = u.indexOf('/');
        if (slash >= 0) {
            path = u.substring(slash);
            u = u.substring(0, slash);
        }
        int colon = u.indexOf(':');
        if (colon >= 0) {
            host = u.substring(0, colon);
            try {
                port = Integer.parseInt(u.substring(colon + 1));
            } catch (NumberFormatException e) {
                throw new IOException("bad https port");
            }
        } else {
            host = u;
        }
        if (host.length() == 0) {
            throw new IOException("bad https host");
        }
        SocketConnection sc = null;
        try {
            sc = (SocketConnection) Connector.open("socket://" + host + ":" + port);
            return doDownload(sc.openInputStream(), sc.openOutputStream(), host, port, path, dst);
        } finally {
            if (sc != null) {
                try { sc.close(); } catch (Throwable ignored) {}
            }
        }
    }

    private static long doDownload(InputStream rawIn, OutputStream rawOut,
            String host, int port, String path, OutputStream dst) throws IOException {
        TlsConnection tls = new TlsConnection(rawIn, rawOut, host);
        String req = "GET " + path + " HTTP/1.1\r\n"
                + "Host: " + host + "\r\n"
                + "Connection: close\r\n"
                + "User-Agent: J2QQ\r\n"
                + "Accept: */*\r\n\r\n";
        byte[] reqBytes = req.getBytes("UTF-8");
        tls.setEarlyData(reqBytes);
        tls.handshake();
        if (!tls.isEarlyDataAccepted()) {
            OutputStream out = tls.outputStream();
            out.write(reqBytes);
            out.flush();
        }
        InputStream in = tls.inputStream();
        String status = readLine(in);
        if (status == null) {
            throw new IOException("no status");
        }
        String[] sp = splitSpace(status);
        if (sp.length < 2 || !"200".equals(sp[1])) {
            throw new IOException("http status " + (sp.length > 1 ? sp[1] : "?"));
        }
        Hashtable headers = new Hashtable();
        String line;
        while ((line = readLine(in)) != null && line.length() > 0) {
            int c = line.indexOf(':');
            if (c > 0) {
                headers.put(line.substring(0, c).trim().toLowerCase(),
                        line.substring(c + 1).trim());
            }
        }
        String te = (String) headers.get("transfer-encoding");
        if (te != null && te.toLowerCase().indexOf("chunked") >= 0) {
            return copyChunked(in, dst);
        }
        String cl = (String) headers.get("content-length");
        if (cl != null) {
            try {
                long n = Long.parseLong(cl.trim());
                if (n >= 0) {
                    return copyFixed(in, dst, n);
                }
            } catch (NumberFormatException ignored) {
            }
        }
        return copyAll(in, dst);
    }

    private static long copyFixed(InputStream in, OutputStream out, long n) throws IOException {
        byte[] buf = new byte[4096];
        long left = n;
        long total = 0;
        while (left > 0) {
            int want = left < buf.length ? (int) left : buf.length;
            int r = in.read(buf, 0, want);
            if (r <= 0) {
                break;
            }
            out.write(buf, 0, r);
            left -= r;
            total += r;
        }
        out.flush();
        return total;
    }

    private static long copyAll(InputStream in, OutputStream out) throws IOException {
        byte[] buf = new byte[4096];
        long total = 0;
        int r;
        while ((r = in.read(buf, 0, buf.length)) > 0) {
            out.write(buf, 0, r);
            total += r;
        }
        out.flush();
        return total;
    }

    private static long copyChunked(InputStream in, OutputStream out) throws IOException {
        byte[] buf = new byte[4096];
        long total = 0;
        while (true) {
            String line = readLine(in);
            if (line == null) {
                break;
            }
            int semi = line.indexOf(';');
            if (semi >= 0) {
                line = line.substring(0, semi);
            }
            line = line.trim();
            if (line.length() == 0) {
                continue;
            }
            long size;
            try {
                size = Long.parseLong(line, 16);
            } catch (NumberFormatException e) {
                throw new IOException("bad chunk size");
            }
            if (size == 0) {
                // 消费 trailer 到空行
                while (true) {
                    String trailer = readLine(in);
                    if (trailer == null || trailer.length() == 0) {
                        break;
                    }
                }
                break;
            }
            long left = size;
            while (left > 0) {
                int want = left < buf.length ? (int) left : buf.length;
                int r = in.read(buf, 0, want);
                if (r <= 0) {
                    throw new IOException("chunk truncated");
                }
                out.write(buf, 0, r);
                left -= r;
                total += r;
            }
            readLine(in); // 块尾 CRLF
        }
        out.flush();
        return total;
    }

    /** 纯逻辑:在给定的裸连接上做 TLS + HTTP GET */
    public static byte[] doGet(InputStream rawIn, OutputStream rawOut,
                               String host, int port, String path, int maxBytes) throws IOException {
        TlsConnection tls = new TlsConnection(rawIn, rawOut, host);
        String req = "GET " + path + " HTTP/1.1\r\n"
                + "Host: " + host + "\r\n"
                + "Connection: close\r\n"
                + "User-Agent: J2QQ\r\n"
                + "Accept: */*\r\n\r\n";
        byte[] reqBytes = req.getBytes("UTF-8");
        // 有可恢复票据且服务端允许时,GET 请求作为 0-RTT early data 提前发出;
        // 没被接受(首次连接/不支持)就在握手完成后再发一遍。GET 幂等,重放无害。
        tls.setEarlyData(reqBytes);
        tls.handshake();
        if (!tls.isEarlyDataAccepted()) {
            OutputStream out = tls.outputStream();
            out.write(reqBytes);
            out.flush();
        }

        InputStream in = tls.inputStream();
        String status = readLine(in);
        if (status == null) {
            return null;
        }
        String[] sp = splitSpace(status);
        if (sp.length < 2 || !"200".equals(sp[1])) {
            return null;
        }
        Hashtable headers = new Hashtable();
        String line;
        while ((line = readLine(in)) != null && line.length() > 0) {
            int c = line.indexOf(':');
            if (c > 0) {
                headers.put(line.substring(0, c).trim().toLowerCase(),
                        line.substring(c + 1).trim());
            }
        }
        String te = (String) headers.get("transfer-encoding");
        if (te != null && te.toLowerCase().indexOf("chunked") >= 0) {
            return readChunked(in, maxBytes);
        }
        String cl = (String) headers.get("content-length");
        if (cl != null) {
            try {
                int n = Integer.parseInt(cl.trim());
                if (n < 0 || n > maxBytes) {
                    n = maxBytes;
                }
                return readFixed(in, n);
            } catch (NumberFormatException ignored) {
            }
        }
        return readToEof(in, maxBytes);
    }

    static String readLine(InputStream in) throws IOException {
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
            if (sb.length() > 2048) {
                throw new IOException("HTTP 行过长");
            }
        }
        return sb.length() == 0 ? null : sb.toString();
    }

    private static String[] splitSpace(String s) {
        java.util.Vector v = new java.util.Vector();
        int start = 0;
        for (int i = 0; i <= s.length(); i++) {
            if (i == s.length() || s.charAt(i) == ' ') {
                if (i > start) {
                    v.addElement(s.substring(start, i));
                }
                start = i + 1;
            }
        }
        String[] r = new String[v.size()];
        for (int i = 0; i < r.length; i++) {
            r[i] = (String) v.elementAt(i);
        }
        return r;
    }

    private static byte[] readFixed(InputStream in, int n) throws IOException {
        byte[] b = new byte[n];
        int off = 0;
        while (off < n) {
            int r = in.read(b, off, n - off);
            if (r <= 0) {
                break;
            }
            off += r;
        }
        if (off == n) {
            return b;
        }
        byte[] t = new byte[off];
        System.arraycopy(b, 0, t, 0, off);
        return t;
    }

    private static byte[] readToEof(InputStream in, int maxBytes) throws IOException {
        byte[] b = new byte[maxBytes];
        int off = 0;
        while (off < maxBytes) {
            int r = in.read(b, off, maxBytes - off);
            if (r <= 0) {
                break;
            }
            off += r;
        }
        if (off == maxBytes) {
            return b;
        }
        byte[] t = new byte[off];
        System.arraycopy(b, 0, t, 0, off);
        return t;
    }

    private static byte[] readChunked(InputStream in, int maxBytes) throws IOException {
        byte[] out = new byte[maxBytes];
        int off = 0;
        while (true) {
            String sizeLine = readLine(in);
            if (sizeLine == null) {
                break;
            }
            int semi = sizeLine.indexOf(';');
            if (semi >= 0) {
                sizeLine = sizeLine.substring(0, semi);
            }
            sizeLine = sizeLine.trim();
            if (sizeLine.length() == 0) {
                continue;
            }
            int size;
            try {
                size = Integer.parseInt(sizeLine, 16);
            } catch (NumberFormatException e) {
                break;
            }
            if (size == 0) {
                break;
            }
            int want = Math.min(size, maxBytes - off);
            int got = 0;
            while (got < want) {
                int r = in.read(out, off + got, want - got);
                if (r <= 0) {
                    break;
                }
                got += r;
            }
            off += got;
            readLine(in);
            if (off >= maxBytes) {
                break;
            }
        }
        byte[] t = new byte[off];
        System.arraycopy(out, 0, t, 0, off);
        return t;
    }
}
