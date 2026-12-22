package com.qq.client.net;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

import javax.microedition.io.Connector;
import javax.microedition.io.HttpConnection;
import javax.microedition.io.file.FileConnection;

/**
 * 把远程媒体流式写入本地文件:HTTP 用平台 HttpConnection,HTTPS 用自带 TLS。
 * body 按 4KB 搬运,不把整段文件读进内存。不设应用层大小上限。
 */
public final class MediaDownloader {

    private MediaDownloader() {
    }

    /** 下载 url 到 destUrl;失败抛 IOException(调用方负责删除半成品) */
    public static long downloadToFile(String url, String destUrl) throws IOException {
        if (url == null || destUrl == null) {
            throw new IOException("missing url");
        }
        FileConnection fc = null;
        OutputStream out = null;
        try {
            fc = (FileConnection) Connector.open(destUrl);
            out = fc.openOutputStream();
            long n;
            if (url.startsWith("https://")) {
                n = HttpFetch.httpsDownload(url, out);
            } else if (url.startsWith("http://")) {
                n = httpDownload(url, out);
            } else {
                throw new IOException("不支持的媒体链接");
            }
            out.flush();
            return n;
        } finally {
            if (out != null) {
                try { out.close(); } catch (Throwable ignored) {}
            }
            if (fc != null) {
                try { fc.close(); } catch (Throwable ignored) {}
            }
        }
    }

    private static long httpDownload(String url, OutputStream out) throws IOException {
        HttpConnection conn = null;
        InputStream in = null;
        try {
            conn = (HttpConnection) Connector.open(url);
            conn.setRequestMethod(HttpConnection.GET);
            int code = conn.getResponseCode();
            if (code != HttpConnection.HTTP_OK) {
                throw new IOException("http " + code);
            }
            in = conn.openInputStream();
            byte[] buf = new byte[4096];
            long total = 0;
            int r;
            while ((r = in.read(buf, 0, buf.length)) > 0) {
                out.write(buf, 0, r);
                total += r;
            }
            out.flush();
            return total;
        } finally {
            if (in != null) {
                try { in.close(); } catch (Throwable ignored) {}
            }
            if (conn != null) {
                try { conn.close(); } catch (Throwable ignored) {}
            }
        }
    }
}
