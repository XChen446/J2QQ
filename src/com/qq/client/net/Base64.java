package com.qq.client.net;

/**
 * CLDC 1.1 没有 java.util.Base64(那是 Java 8 的东西),
 * WebSocket 握手的 Sec-WebSocket-Key 需要 16 字节随机数的 Base64 编码,所以自带一个。
 *
 * 只实现编码(客户端不需要解 Base64)。
 */
public final class Base64 {

    private static final char[] ALPHABET =
            "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/".toCharArray();

    private Base64() {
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
}
