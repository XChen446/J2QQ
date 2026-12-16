package com.qq.client.net;

import java.io.IOException;
import java.io.InputStream;

import javax.microedition.io.Connector;
import javax.microedition.io.HttpConnection;

/**
 * 可分步推进的普通 HTTP GET(平台 HttpConnection,头像等小图用)。
 * 连接/响应头在构造时完成;body 每次 step() 最多读 4KB。
 */
public final class HttpJob implements StepJob {

    private final int maxBytes;
    private HttpConnection conn;
    private InputStream in;
    private byte[] data;
    private int len;
    private int contentLength;
    private boolean done;
    private boolean truncated;
    private final byte[] readBuf = new byte[4096];

    public HttpJob(String url, int maxBytes) throws IOException {
        this.maxBytes = maxBytes <= 0 ? 1 : maxBytes;
        try {
            conn = (HttpConnection) Connector.open(url);
            conn.setRequestMethod(HttpConnection.GET);
            int code = conn.getResponseCode();
            if (code != HttpConnection.HTTP_OK) {
                throw new IOException("http " + code);
            }
            long cl = conn.getLength();
            if (cl > this.maxBytes) {
                truncated = true;
                contentLength = 0;
                data = new byte[0];
                done = true;
                return; // 已知超限:不下载残缺 body,result() 返回 null
            }
            if (cl >= 0) {
                contentLength = (int) cl;
            } else {
                contentLength = -1;
            }
            in = conn.openInputStream();
            if (contentLength == 0) {
                data = new byte[0];
                done = true;
            } else {
                int cap = contentLength > 0 ? Math.min(contentLength, 8192) : 8192;
                data = new byte[cap];
            }
        } catch (IOException e) {
            close();
            throw e;
        } catch (Throwable t) {
            close();
            throw new IOException(t.toString());
        }
    }

    public int step() throws IOException {
        if (done) {
            return 0;
        }
        int room = maxBytes - len;
        int limit = contentLength >= 0 ? Math.min(room, contentLength - len) : room;
        if (limit <= 0) {
            done = true;
            return 0;
        }
        int want = Math.min(4096, limit);
        int r = in.read(readBuf, 0, want);
        if (r < 0) {
            if (contentLength >= 0 && len < contentLength) {
                truncated = true; // 没读满 Content-Length 就断了
            }
            done = true;
            return 0;
        }
        append(readBuf, r);
        if (contentLength >= 0 && len >= contentLength) {
            done = true;
        } else if (contentLength < 0 && len >= maxBytes) {
            truncated = true; // 未知长度撞上限:无法确认读完整
            done = true;
        }
        return r;
    }

    private void append(byte[] src, int n) {
        if (len + n > data.length) {
            int cap = data.length == 0 ? 8192 : data.length;
            while (cap < len + n) {
                cap *= 2;
            }
            if (cap > maxBytes) {
                cap = maxBytes;
            }
            byte[] nb = new byte[cap];
            System.arraycopy(data, 0, nb, 0, len);
            data = nb;
        }
        System.arraycopy(src, 0, data, len, n);
        len += n;
    }

    public boolean isDone() {
        return done;
    }

    public byte[] result() {
        if (truncated) {
            return null;
        }
        byte[] out = new byte[len];
        System.arraycopy(data, 0, out, 0, len);
        return out;
    }

    public void close() {
        if (conn != null) {
            try {
                conn.close();
            } catch (Throwable ignored) {
            }
            conn = null;
        }
        in = null;
    }
}
