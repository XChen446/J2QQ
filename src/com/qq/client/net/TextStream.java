package com.qq.client.net;

import java.io.IOException;

/**
 * 一段 UTF-8 文本帧载荷的流式视图: prefix + Base64(payload) + suffix。
 *
 * 典型用途是 OneBot 的 base64:// 字段: JSON 的前后文很小,大字段由 payload
 * 从文件/内存源按块读出并现场编码成 Base64。TextStream 自身只保留固定的
 * 3KB 原始块和 4KB Base64 块,不在堆里保存整段载荷;Base64 直接编码进字节
 * 缓冲,不经过 String/StringBuffer。
 *
 * 只在单线程里顺序 read;不依赖 MIDP,可在桌面 JDK 上自测。
 * close() 负责释放 payload;Api 在发送完成/失败/放弃时调用。
 */
public final class TextStream {

    private static final int RAW_CHUNK = 3072; // 3 的倍数,非末尾块不会产生 padding
    private static final int ENCODED_CHUNK = 4096;

    private final byte[] prefix;
    private final byte[] suffix;
    private final StreamPayload payload;
    private final long totalLength;

    private int prefixPos;
    private int suffixPos;

    private final byte[] raw = new byte[RAW_CHUNK];
    private final byte[] encoded = new byte[ENCODED_CHUNK];
    private int encodedPos;
    private int encodedLen;
    private boolean payloadEof;
    private boolean closed;

    public TextStream(String prefix, StreamPayload payload, String suffix) throws IOException {
        if (payload == null) {
            throw new IOException("payload is null");
        }
        this.prefix = prefix == null ? new byte[0] : prefix.getBytes("UTF-8");
        this.suffix = suffix == null ? new byte[0] : suffix.getBytes("UTF-8");
        this.payload = payload;
        long rawLen = payload.length();
        if (rawLen < 0) {
            throw new IOException("payload length < 0");
        }
        long encodedLen = ((rawLen + 2) / 3) * 4;
        this.totalLength = (long) this.prefix.length + encodedLen + (long) this.suffix.length;
    }

    /** 帧载荷总字节数 */
    public long length() {
        return totalLength;
    }

    /**
     * 顺序读出字节;会尽量填满 len,直到当前可用内容耗尽或读到 -1。
     */
    public int read(byte[] b, int off, int len) throws IOException {
        if (len == 0) {
            return 0;
        }
        int total = 0;
        while (total < len) {
            if (prefixPos < prefix.length) {
                int n = copy(prefix, prefixPos, b, off + total, len - total);
                prefixPos += n;
                total += n;
                continue;
            }
            if (encodedPos >= encodedLen && !payloadEof) {
                refillEncoded();
            }
            if (encodedPos < encodedLen) {
                int avail = encodedLen - encodedPos;
                int max = len - total;
                int n = max < avail ? max : avail;
                System.arraycopy(encoded, encodedPos, b, off + total, n);
                encodedPos += n;
                total += n;
                continue;
            }
            if (suffixPos < suffix.length) {
                int n = copy(suffix, suffixPos, b, off + total, len - total);
                suffixPos += n;
                total += n;
                continue;
            }
            break;
        }
        return total == 0 ? -1 : total;
    }

    private static int copy(byte[] src, int srcPos, byte[] dst, int dstOff, int max) {
        int left = src.length - srcPos;
        int n = max < left ? max : left;
        System.arraycopy(src, srcPos, dst, dstOff, n);
        return n;
    }

    private void refillEncoded() throws IOException {
        int n = 0;
        while (n < raw.length) {
            int got = payload.read(raw, n, raw.length - n);
            if (got < 0) {
                payloadEof = true;
                break;
            }
            if (got == 0) {
                // 不把 0 当 EOF;源若一直返回 0 由上层/设备读超时兜底
                continue;
            }
            n += got;
        }
        if (n == 0) {
            encodedLen = 0;
            encodedPos = 0;
            return;
        }
        encodedLen = Base64.encodedLength(n);
        Base64.encode(raw, 0, n, encoded, 0);
        encodedPos = 0;
    }

    /** 释放 payload;可重复调用 */
    public void close() throws IOException {
        if (closed) {
            return;
        }
        closed = true;
        payload.close();
    }
}
