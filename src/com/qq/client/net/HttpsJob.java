package com.qq.client.net;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Hashtable;

import javax.microedition.io.Connector;
import javax.microedition.io.SocketConnection;

import com.qq.client.tls.TlsConnection;

/**
 * 可暂停的 HTTPS GET(只用于 512KB 以内的媒体图)。
 *
 * 连接 / TLS 握手 / 请求 / 响应头在构造时一次性做完(可能阻塞,交给网络层);
 * 之后 body 可以 step() 一块 4KB,把状态留在对象里,worker 去干别的,过会儿
 * 再 step()。socket 始终开着,内核接收缓冲会继续收数据。
 *
 * CLDC 没有 read 超时,step() 仍可能阻塞;这是已接受的“尽力而为”。
 */
public final class HttpsJob implements StepJob {

    public static final int MAX_CHUNK = 4096;

    private static final int MODE_FIXED = 0;
    private static final int MODE_CHUNKED = 1;
    private static final int MODE_EOF = 2;

    private final int maxBytes;
    private SocketConnection sc;
    private TlsConnection tls;
    private InputStream in;

    private byte[] data;
    private int len;
    private int mode;
    private int remaining;
    private boolean done;
    private boolean truncated;

    // chunked 状态
    private int chunkState;     // 0=读 size 行, 1=读数据, 2=消费块尾 CRLF, 3=trailer
    private int chunkRemain;

    private final byte[] readBuf = new byte[MAX_CHUNK];

    public HttpsJob(String url, int maxBytes) throws IOException {
        this.maxBytes = maxBytes <= 0 ? 1 : maxBytes;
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
        try {
            sc = (SocketConnection) Connector.open("socket://" + host + ":" + port);
            tls = new TlsConnection(sc.openInputStream(), sc.openOutputStream(), host);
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
            in = tls.inputStream();
            readHeaders();
        } catch (IOException e) {
            close();
            throw e;
        } catch (Throwable t) {
            close();
            throw new IOException(t.toString());
        }
    }

    private void readHeaders() throws IOException {
        String status = HttpFetch.readLine(in);
        if (status == null) {
            throw new IOException("no status");
        }
        int sp = status.indexOf(' ');
        if (sp < 0 || !"200".equals(status.substring(sp + 1, Math.min(status.length(), sp + 4)))) {
            throw new IOException("http status");
        }
        Hashtable headers = new Hashtable();
        String line;
        while ((line = HttpFetch.readLine(in)) != null && line.length() > 0) {
            int c = line.indexOf(':');
            if (c > 0) {
                headers.put(line.substring(0, c).trim().toLowerCase(),
                        line.substring(c + 1).trim());
            }
        }
        String te = (String) headers.get("transfer-encoding");
        if (te != null && te.toLowerCase().indexOf("chunked") >= 0) {
            mode = MODE_CHUNKED;
            chunkState = 0;
            data = new byte[Math.min(8192, maxBytes)];
            return;
        }
        String cl = (String) headers.get("content-length");
        if (cl != null) {
            long n;
            try {
                n = Long.parseLong(cl.trim());
            } catch (NumberFormatException e) {
                mode = MODE_EOF;
                data = new byte[Math.min(8192, maxBytes)];
                return;
            }
            if (n < 0) {
                mode = MODE_EOF;
                data = new byte[Math.min(8192, maxBytes)];
                return;
            }
            if (n > maxBytes) {
                truncated = true;
                done = true;
                mode = MODE_FIXED;
                remaining = 0;
                data = new byte[0];
                return;
            }
            mode = MODE_FIXED;
            remaining = (int) n;
            data = new byte[remaining];
            if (remaining == 0) {
                done = true;
            }
            return;
        }
        mode = MODE_EOF;
        data = new byte[Math.min(8192, maxBytes)];
    }

    /** 读一块(最多 4KB),返回本次新增字节数;结束返回 0。 */
    public int step() throws IOException {
        if (done) {
            return 0;
        }
        if (mode == MODE_FIXED) {
            if (remaining <= 0) {
                done = true;
                return 0;
            }
            int want = Math.min(MAX_CHUNK, remaining);
            int r = in.read(readBuf, 0, want);
            if (r < 0) {
                if (remaining > 0) {
                    truncated = true; // 提前 EOF
                }
                done = true;
                return 0;
            }
            append(readBuf, r);
            remaining -= r;
            if (remaining <= 0) {
                done = true;
            }
            return r;
        }
        if (mode == MODE_EOF) {
            int room = maxBytes - len;
            if (room <= 0) {
                done = true;
                return 0;
            }
            int want = Math.min(MAX_CHUNK, room);
            int r = in.read(readBuf, 0, want);
            if (r < 0) {
                done = true;
                return 0;
            }
            append(readBuf, r);
            if (len >= maxBytes) {
                truncated = true; // 未知长度撞上限
                done = true;
            }
            return r;
        }
        // chunked
        int produced = 0;
        while (produced == 0 && !done) {
            if (chunkState == 0) {
                String sizeLine = HttpFetch.readLine(in);
                if (sizeLine == null) {
                    truncated = true; // 读不到下一个块头
                    done = true;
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
                    throw new IOException("bad chunk size");
                }
                if (size < 0) {
                    throw new IOException("bad chunk size");
                }
                if (size == 0) {
                    chunkState = 3; // 正常终止块;还要读 trailer 到空行
                    continue;
                }
                chunkRemain = size;
                chunkState = 1;
                continue;
            }
            if (chunkState == 1) {
                int room = maxBytes - len;
                int want = Math.min(MAX_CHUNK, Math.min(chunkRemain, room));
                if (want <= 0) {
                    truncated = true; // 块还没完但已经到上限
                    done = true;
                    break;
                }
                int r = in.read(readBuf, 0, want);
                if (r < 0) {
                    truncated = true; // 块数据中途 EOF
                    done = true;
                    break;
                }
                append(readBuf, r);
                produced += r;
                chunkRemain -= r;
                if (chunkRemain == 0) {
                    chunkState = 2;
                }
                break;
            }
            if (chunkState == 2) {
                String crlf = HttpFetch.readLine(in);
                if (crlf == null) {
                    truncated = true; // 块尾 CRLF 中途 EOF
                    done = true;
                    break;
                }
                if (crlf.length() != 0) {
                    throw new IOException("chunked 缺少 CRLF");
                }
                chunkState = 0;
                continue;
            }
            // chunkState == 3:读 trailer,空行表示整个响应正常结束
            String trailer = HttpFetch.readLine(in);
            if (trailer == null) {
                truncated = true;
                done = true;
                break;
            }
            if (trailer.length() == 0) {
                done = true;
                break;
            }
        }
        return produced;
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
        if (sc != null) {
            try {
                sc.close();
            } catch (Throwable ignored) {
            }
            sc = null;
        }
        in = null;
        tls = null;
    }
}
