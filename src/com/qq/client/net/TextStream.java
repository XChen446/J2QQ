package com.qq.client.net;

import java.io.IOException;

/**
 * 一段 UTF-8 文本帧载荷的流式视图: prefix + Base64(payload) + suffix。
 *
 * 典型用途是 OneBot 的 base64:// 字段: JSON 的前后文很小,大字段由 payload
 * 从文件/内存源按块读出并现场编码成 Base64。TextStream 自身只保留一个
 * 3KB 原始块和对应的 4KB Base64 块,不保存整段数据。
 *
 * 只在单线程里顺序 read;不依赖 MIDP,可在桌面 JDK 上自测。
 */
public final class TextStream {

    private static final int RAW_CHUNK = 3072; // 3 的倍数,非末尾块不会产生 padding

    private final byte[] prefix;
    private final byte[] suffix;
    private final StreamPayload payload;
    private final long totalLength;

    private int prefixPos;
    private int suffixPos;
    private boolean prefixDone;

    private final byte[] raw = new byte[RAW_CHUNK];
    private byte[] encoded = new byte[0];
    private int encodedPos;
    private boolean payloadEof;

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
     * 按顺序读出字节。一次调用只返回当前阶段可给的字节,可能少于 len;
     * 调用方循环读到 -1 为止。
     */
    public int read(byte[] b, int off, int len) throws IOException {
        if (len == 0) {
            return 0;
        }
        while (true) {
            if (!prefixDone) {
                int left = prefix.length - prefixPos;
                if (left > 0) {
                    return copy(prefix, prefixPos, b, off, len, left);
                }
                prefixDone = true;
            }

            if (encodedPos < encoded.length) {
                int left = encoded.length - encodedPos;
                return copy(encoded, encodedPos, b, off, len, left);
            }

            if (!payloadEof) {
                refillEncoded();
                if (encoded.length > 0) {
                    continue;
                }
            }

            int left = suffix.length - suffixPos;
            if (left > 0) {
                return copy(suffix, suffixPos, b, off, len, left);
            }
            return -1;
        }
    }

    private int copy(byte[] src, int pos, byte[] dst, int off, int len, int left) {
        int n = len < left ? len : left;
        System.arraycopy(src, pos, dst, off, n);
        if (src == prefix) {
            prefixPos += n;
        } else if (src == suffix) {
            suffixPos += n;
        } else {
            encodedPos += n;
        }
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
            encoded = new byte[0];
            encodedPos = 0;
            return;
        }
        byte[] chunk = new byte[n];
        System.arraycopy(raw, 0, chunk, 0, n);
        encoded = Base64.encode(chunk).getBytes("US-ASCII");
        encodedPos = 0;
    }
}
