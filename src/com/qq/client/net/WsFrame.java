package com.qq.client.net;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

/**
 * RFC 6455 的帧编解码。这里不碰 socket、不碰 MIDP,只做字节 -> 帧的翻译。
 *
 * 单独拎出来有两个理由:
 *   1) 这是整个客户端最容易出错、也最难在模拟器里定位的一段 —— 帧读错一个字节,
 *      后面所有 JSON 都变成垃圾,而报错会出现在离真正原因很远的地方;
 *   2) 它是纯 java.io 的代码,可以直接在桌面 JDK 上用 ByteArrayInputStream 自测,
 *      不需要 J2ME 环境也不需要协议端。
 *
 * 流式约定:Frame.payload 是绑定在底层流上的,读多少算多少;
 * 首帧 FIN=0 时会自动吃掉后续续帧的帧头接着读,所以上层完全看不到分片。
 * 这一点是为了 get_friend_list —— 几百 KB 的响应不能先读成 byte[]。
 */
public final class WsFrame {

    public static final int OP_CONTINUATION = 0x0;
    public static final int OP_TEXT = 0x1;
    public static final int OP_BINARY = 0x2;
    public static final int OP_CLOSE = 0x8;
    public static final int OP_PING = 0x9;
    public static final int OP_PONG = 0xA;

    private WsFrame() {
    }

    /**
     * 构造帧头(maskKey 为 null 表示不掩码)。FIN=1。
     * 长度按 7 / 16 / 64 位三档编码。
     */
    public static byte[] header(int opcode, int len, byte[] maskKey) {
        return header(true, opcode, (long) len, maskKey);
    }

    /** long 长度、FIN=1 版本 */
    public static byte[] header(int opcode, long len, byte[] maskKey) {
        return header(true, opcode, len, maskKey);
    }

    /** 完整版本:分片第一帧/续帧需要 FIN=0 */
    public static byte[] header(boolean fin, int opcode, long len, byte[] maskKey) {
        if (len < 0) {
            throw new IllegalArgumentException("negative frame length");
        }
        byte[] head = new byte[14];
        int hl = 0;
        head[hl++] = (byte) ((fin ? 0x80 : 0) | (opcode & 0x0F));
        int maskBit = maskKey != null ? 0x80 : 0;
        if (len < 126) {
            head[hl++] = (byte) (maskBit | (int) len);
        } else if (len <= 0xFFFF) {
            head[hl++] = (byte) (maskBit | 126);
            head[hl++] = (byte) ((len >> 8) & 0xFF);
            head[hl++] = (byte) (len & 0xFF);
        } else {
            head[hl++] = (byte) (maskBit | 127);
            for (int i = 7; i >= 0; i--) {
                head[hl++] = (byte) ((len >>> (8 * i)) & 0xFF);
            }
        }
        if (maskKey != null) {
            head[hl++] = maskKey[0];
            head[hl++] = maskKey[1];
            head[hl++] = maskKey[2];
            head[hl++] = maskKey[3];
        }
        if (hl == head.length) {
            return head;
        }
        byte[] r = new byte[hl];
        System.arraycopy(head, 0, r, 0, hl);
        return r;
    }

    /** 把一整帧编码成字节(诊断与自测用;生产发送路径是分块写的) */
    public static byte[] encode(int opcode, byte[] data, int off, int len, byte[] maskKey) {
        byte[] head = header(opcode, len, maskKey);
        byte[] frame = new byte[head.length + len];
        System.arraycopy(head, 0, frame, 0, head.length);
        for (int i = 0; i < len; i++) {
            byte v = data[off + i];
            if (maskKey != null) {
                v = (byte) (v ^ maskKey[i & 3]);
            }
            frame[head.length + i] = v;
        }
        return frame;
    }

    /**
     * 写一个 WebSocket 分片(或单帧):FIN/opcode 由调用方决定,载荷边掩码边写。
     * 调用方(OneBotWs)负责在分片之间释放锁,让 Ping/Pong 控制帧能穿插。
     */
    public static void writeFragment(OutputStream out, boolean fin, int opcode,
            byte[] data, int off, int len, byte[] maskKey) throws IOException {
        if (data == null || len < 0 || off < 0 || off + len > data.length) {
            throw new IllegalArgumentException("invalid fragment range");
        }
        byte[] head = header(fin, opcode, len, maskKey);
        out.write(head, 0, head.length);
        int chunkSize = len < 4096 ? (len == 0 ? 1 : len) : 4096;
        byte[] chunk = new byte[chunkSize];
        int pos = 0;
        while (pos < len) {
            int n = len - pos;
            if (n > chunk.length) {
                n = chunk.length;
            }
            for (int i = 0; i < n; i++) {
                byte v = data[off + pos + i];
                if (maskKey != null) {
                    v = (byte) (v ^ maskKey[(pos + i) & 3]);
                }
                chunk[i] = v;
            }
            out.write(chunk, 0, n);
            pos += n;
        }
        out.flush();
    }

    /** 一帧 */
    public static final class Frame {

        public int opcode;
        /** 首帧的 FIN 位;分片由 Payload 内部消化 */
        public boolean fin;
        /** 本帧(=跨分片的一条完整消息)的载荷 */
        public InputStream payload;
        /** 首帧声明的长度 */
        public int length;
    }

    /** 从流里逐帧读取 */
    public static final class FrameReader {

        private final InputStream in;

        public FrameReader(InputStream in) {
            this.in = in;
        }

        /** 返回 null 表示对端正常关闭(读到了 EOF) */
        public Frame next() throws IOException {
            int b0 = in.read();
            if (b0 == -1) {
                return null;
            }
            int b1 = in.read();
            if (b1 == -1) {
                throw new IOException("帧头被截断");
            }
            Frame f = new Frame();
            f.fin = (b0 & 0x80) != 0;
            f.opcode = b0 & 0x0F;
            boolean masked = (b1 & 0x80) != 0;
            int len = readLength(b1 & 0x7F);
            byte[] key = null;
            if (masked) {
                key = readMaskKey();
            }
            f.length = len;
            f.payload = new Payload(in, len, f.fin, key);
            return f;
        }

        int readLength(int first) throws IOException {
            if (first < 126) {
                return first;
            }
            if (first == 126) {
                int h = in.read();
                int l = in.read();
                if (h == -1 || l == -1) {
                    throw new IOException("帧长度被截断");
                }
                return (h << 8) | l;
            }
            long v = 0;
            for (int i = 0; i < 8; i++) {
                int b = in.read();
                if (b == -1) {
                    throw new IOException("帧长度被截断");
                }
                v = (v << 8) | (long) (b & 0xFF);
            }
            if (v < 0 || v > Integer.MAX_VALUE) {
                throw new IOException("帧长度不支持: " + v);
            }
            return (int) v;
        }

        private byte[] readMaskKey() throws IOException {
            byte[] k = new byte[4];
            for (int i = 0; i < 4; i++) {
                int b = in.read();
                if (b == -1) {
                    throw new IOException("掩码键被截断");
                }
                k[i] = (byte) b;
            }
            return k;
        }
    }

    /**
     * 绑定在一帧上的输入流。长度读满即 EOF;首帧 FIN=0 时会自动读续帧的帧头
     * 接着读 —— 上层因此看不到分片。
     */
    private static final class Payload extends InputStream {

        private final InputStream in;
        private final FrameReader headerSource;
        /** 当前帧的掩码键;续帧会换成自己的键(RFC 要求服务器不发掩码,但别赌) */
        private byte[] key;
        private int remaining;
        /** 当前帧内已读的明文字节数,用于计算掩码偏移(不能拿 remaining 反推) */
        private int consumed;
        private boolean fin;
        private boolean finished;

        Payload(InputStream in, int remaining, boolean fin, byte[] key) {
            this.in = in;
            this.remaining = remaining;
            this.fin = fin;
            this.key = key;
            this.headerSource = null;
            this.finished = (remaining == 0 && fin);
        }

        public int read() throws IOException {
            byte[] one = new byte[1];
            int n = read(one, 0, 1);
            return n <= 0 ? -1 : (one[0] & 0xFF);
        }

        public int read(byte[] b, int off, int len) throws IOException {
            if (len == 0) {
                return 0;
            }
            if (remaining <= 0) {
                if (fin || finished) {
                    return -1;
                }
                advance();
                if (remaining <= 0) {
                    return -1;
                }
            }
            int n = len < remaining ? len : remaining;
            int got = in.read(b, off, n);
            if (got <= 0) {
                finished = true;
                return -1;
            }
            if (key != null) {
                for (int i = 0; i < got; i++) {
                    b[off + i] = (byte) (b[off + i] ^ key[(consumed + i) & 3]);
                }
            }
            consumed += got;
            remaining -= got;
            if (remaining == 0 && fin) {
                finished = true;
            }
            return got;
        }

        /** 读下一帧的帧头,把它当成同一消息的续段 */
        private void advance() throws IOException {
            int b0 = in.read();
            if (b0 == -1) {
                finished = true;
                remaining = 0;
                return;
            }
            int b1 = in.read();
            if (b1 == -1) {
                throw new IOException("续帧被截断");
            }
            int op = b0 & 0x0F;
            if (op != OP_CONTINUATION) {
                throw new IOException("期望续帧,却是操作码 " + op);
            }
            fin = (b0 & 0x80) != 0;
            FrameReader r = new FrameReader(in);
            remaining = r.readLength(b1 & 0x7F);
            consumed = 0;
            if ((b1 & 0x80) != 0) {
                byte[] k = new byte[4];
                for (int i = 0; i < 4; i++) {
                    int bb = in.read();
                    if (bb == -1) {
                        throw new IOException("续帧掩码键被截断");
                    }
                    k[i] = (byte) bb;
                }
                key = k;
            } else {
                key = null;
            }
            if (remaining == 0 && fin) {
                finished = true;
            }
        }

        public int available() throws IOException {
            return remaining;
        }

        public void close() {
            finished = true;
        }
    }
}
