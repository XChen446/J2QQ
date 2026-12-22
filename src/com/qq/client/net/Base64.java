package com.qq.client.net;

import java.io.ByteArrayOutputStream;

/**
 * CLDC 1.1 没有 java.util.Base64(那是 Java 8 的东西),
 * WebSocket 握手需要 Base64 编码,协议端 get_record 返回的语音也以 Base64 下发,
 * 所以自带编解码。只做 RFC 4648 标准字母表,不依赖反射/第三方库。
 */
public final class Base64 {

    private static final char[] ALPHABET =
            "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/".toCharArray();

    private Base64() {
    }

    /** 原始字节数对应的 Base64 输出字节数 */
    public static int encodedLength(int rawLen) {
        return ((rawLen + 2) / 3) * 4;
    }

    /**
     * 把 src[off..off+len) 直接编码到 dst[dstOff..] 的 ASCII 字节里。
     * 不创建 String/StringBuffer,供大字段流式发送复用固定输出缓冲。
     */
    public static void encode(byte[] src, int off, int len, byte[] dst, int dstOff) {
        int i = off;
        int end = off + len;
        int o = dstOff;
        while (i + 2 < end) {
            int n = ((src[i] & 0xFF) << 16) | ((src[i + 1] & 0xFF) << 8) | (src[i + 2] & 0xFF);
            dst[o++] = (byte) ALPHABET[(n >> 18) & 0x3F];
            dst[o++] = (byte) ALPHABET[(n >> 12) & 0x3F];
            dst[o++] = (byte) ALPHABET[(n >> 6) & 0x3F];
            dst[o++] = (byte) ALPHABET[n & 0x3F];
            i += 3;
        }
        int left = end - i;
        if (left == 1) {
            int n = (src[i] & 0xFF) << 16;
            dst[o++] = (byte) ALPHABET[(n >> 18) & 0x3F];
            dst[o++] = (byte) ALPHABET[(n >> 12) & 0x3F];
            dst[o++] = (byte) '=';
            dst[o++] = (byte) '=';
        } else if (left == 2) {
            int n = ((src[i] & 0xFF) << 16) | ((src[i + 1] & 0xFF) << 8);
            dst[o++] = (byte) ALPHABET[(n >> 18) & 0x3F];
            dst[o++] = (byte) ALPHABET[(n >> 12) & 0x3F];
            dst[o++] = (byte) ALPHABET[(n >> 6) & 0x3F];
            dst[o++] = (byte) '=';
        }
    }

    public static String encode(byte[] src) {
        if (src == null || src.length == 0) {
            return "";
        }
        StringBuffer sb = new StringBuffer(((src.length + 2) / 3) * 4);
        int i = 0;
        while (i + 2 < src.length) {
            int n = ((src[i] & 0xFF) << 16) | ((src[i + 1] & 0xFF) << 8) | (src[i + 2] & 0xFF);
            sb.append(ALPHABET[(n >> 18) & 0x3F]);
            sb.append(ALPHABET[(n >> 12) & 0x3F]);
            sb.append(ALPHABET[(n >> 6) & 0x3F]);
            sb.append(ALPHABET[n & 0x3F]);
            i += 3;
        }
        int left = src.length - i;
        if (left == 1) {
            int n = (src[i] & 0xFF) << 16;
            sb.append(ALPHABET[(n >> 18) & 0x3F]);
            sb.append(ALPHABET[(n >> 12) & 0x3F]);
            sb.append("==");
        } else if (left == 2) {
            int n = ((src[i] & 0xFF) << 16) | ((src[i + 1] & 0xFF) << 8);
            sb.append(ALPHABET[(n >> 18) & 0x3F]);
            sb.append(ALPHABET[(n >> 12) & 0x3F]);
            sb.append(ALPHABET[(n >> 6) & 0x3F]);
            sb.append('=');
        }
        return sb.toString();
    }

    /**
     * 解码标准 Base64(允许 CR/LF/空格和尾部 padding)。非法字符或长度模 4 为 1
     * 时抛 IllegalArgumentException;空串返回空数组。
     */
    public static byte[] decode(String s) {
        if (s == null) {
            throw new IllegalArgumentException("null base64");
        }
        StringBuffer clean = new StringBuffer(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '=') {
                break;
            }
            if (c == '\r' || c == '\n' || c == ' ' || c == '\t') {
                continue;
            }
            if (decodeChar(c) < 0) {
                throw new IllegalArgumentException("invalid base64 char");
            }
            clean.append(c);
        }
        int n = clean.length();
        if ((n & 3) == 1) {
            throw new IllegalArgumentException("invalid base64 length");
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream((n * 3) / 4 + 2);
        int i = 0;
        while (i < n) {
            int c0 = decodeChar(clean.charAt(i++));
            int c1 = decodeChar(clean.charAt(i++));
            out.write((c0 << 2) | (c1 >> 4));
            if (i < n) {
                int c2 = decodeChar(clean.charAt(i++));
                out.write(((c1 & 0x0F) << 4) | (c2 >> 2));
                if (i < n) {
                    int c3 = decodeChar(clean.charAt(i++));
                    out.write(((c2 & 0x03) << 6) | c3);
                }
            }
        }
        return out.toByteArray();
    }

    private static int decodeChar(char c) {
        if (c >= 'A' && c <= 'Z') {
            return c - 'A';
        }
        if (c >= 'a' && c <= 'z') {
            return c - 'a' + 26;
        }
        if (c >= '0' && c <= '9') {
            return c - '0' + 52;
        }
        if (c == '+') {
            return 62;
        }
        if (c == '/') {
            return 63;
        }
        return -1;
    }
}
