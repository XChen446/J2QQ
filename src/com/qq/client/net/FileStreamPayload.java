package com.qq.client.net;

import java.io.IOException;
import java.io.InputStream;

import javax.microedition.io.Connector;
import javax.microedition.io.file.FileConnection;

/**
 * 文件型 StreamPayload:按块读本地文件,不在堆里放整段视频。
 * 可选 deleteOnClose 用于发送完成后自动删除临时录像。
 */
public final class FileStreamPayload implements StreamPayload {

    private final String url;
    private final boolean deleteOnClose;
    private final long length;
    private FileConnection fc;
    private InputStream in;
    private boolean closed;

    public FileStreamPayload(String url, boolean deleteOnClose) throws IOException {
        if (url == null || url.length() == 0) {
            throw new IOException("empty file url");
        }
        this.url = url;
        this.deleteOnClose = deleteOnClose;
        FileConnection c = null;
        InputStream s = null;
        try {
            c = (FileConnection) Connector.open(url);
            if (!c.exists() || c.isDirectory()) {
                throw new IOException("file not found");
            }
            long n = c.fileSize();
            if (n <= 0) {
                throw new IOException("empty file");
            }
            s = c.openInputStream();
            this.fc = c;
            this.in = s;
            this.length = n;
        } catch (IOException e) {
            closeQuietly(s, c);
            throw e;
        } catch (Throwable t) {
            closeQuietly(s, c);
            throw new IOException("open file failed");
        }
    }

    public long length() {
        return length;
    }

    public int read(byte[] b, int off, int len) throws IOException {
        if (closed) {
            throw new IOException("stream closed");
        }
        return in.read(b, off, len);
    }

    public void close() throws IOException {
        if (closed) {
            return;
        }
        closed = true;
        IOException err = null;
        if (in != null) {
            try {
                in.close();
            } catch (IOException e) {
                err = e;
            }
        }
        if (fc != null) {
            try {
                fc.close();
            } catch (IOException e) {
                if (err == null) {
                    err = e;
                }
            }
        }
        in = null;
        fc = null;
        if (deleteOnClose) {
            try {
                FileUtil.deleteQuietly(url);
            } catch (Throwable ignored) {
            }
        }
        if (err != null) {
            throw err;
        }
    }

    private static void closeQuietly(InputStream s, FileConnection c) {
        if (s != null) {
            try {
                s.close();
            } catch (Throwable ignored) {
            }
        }
        if (c != null) {
            try {
                c.close();
            } catch (Throwable ignored) {
            }
        }
    }
}
