import com.qq.client.net.Base64;
import com.qq.client.net.StreamPayload;
import com.qq.client.net.TextStream;
import com.qq.client.net.WsFrame;
import com.qq.client.util.RandomBytes;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Random;

/**
 * WsFrame 的离线自测:不需要 J2ME 环境,也不需要真的协议端。
 *
 * 为什么值得单独给它写测试:帧层读错一个字节,报错会出现在离原因很远的地方
 * (JSON 解析失败、事件乱码),在模拟器里极难定位。这里用 ByteArrayInputStream
 * 把每种帧形状都过一遍。
 */
public class WsFrameSelfTest {

    private static int passed = 0;
    private static int failed = 0;

    public static void main(String[] args) throws Exception {
        testRandomBytes();
        testHeaderSmall();
        testHeaderExtended();
        testRoundTripText();
        testMasking();
        testTwoFramesBackToBack();
        testFragmented();
        testBigPayload();
        testEmptyPayload();
        testControlOpcodes();
        testStreamFrame();

        System.out.println();
        System.out.println("passed=" + passed + " failed=" + failed);
        if (failed > 0) {
            System.exit(1);
        }
    }

    private static void testRandomBytes() {
        Random reference = new Random(1234L);
        Random cldc = new Random(1234L);
        // Include empty and partial words, a WS mask, a handshake key and a TLS random.
        for (int size = 0; size <= 32; size++) {
            byte[] expected = new byte[size];
            byte[] actual = new byte[size];
            reference.nextBytes(expected);
            RandomBytes.fill(cldc, actual);
            if (!java.util.Arrays.equals(expected, actual)) {
                throw new AssertionError("CLDC random bytes, size=" + size);
            }
        }
        check("CLDC random bytes and generator state", reference.nextInt() == cldc.nextInt());
    }

    private static void check(String name, boolean cond) {
        if (cond) {
            passed++;
            System.out.println("  PASS  " + name);
        } else {
            failed++;
            System.out.println("  FAIL  " + name);
        }
    }

    // ---- 1. 短长度帧头 ----
    private static void testHeaderSmall() {
        System.out.println("[1] 帧头:7 位长度");
        byte[] h = WsFrame.header(WsFrame.OP_TEXT, 5, null);
        check("头长 2", h.length == 2);
        check("FIN+opcode = 0x81", (h[0] & 0xFF) == 0x81);
        check("无掩码位,长度 5", (h[1] & 0xFF) == 5);

        byte[] key = { 1, 2, 3, 4 };
        byte[] hm = WsFrame.header(WsFrame.OP_TEXT, 5, key);
        check("掩码头长 6", hm.length == 6);
        check("掩码位被置上", (hm[1] & 0x80) != 0);
        check("掩码键写在头里", hm[2] == 1 && hm[5] == 4);
    }

    // ---- 2. 126 / 127 两档长度 ----
    private static void testHeaderExtended() {
        System.out.println("[2] 帧头:16 位与 64 位长度");
        byte[] h126 = WsFrame.header(WsFrame.OP_BINARY, 126, null);
        check("126 -> 4 字节头", h126.length == 4);
        check("长度码 126", (h126[1] & 0x7F) == 126);
        check("扩展长度 = 126", ((h126[2] & 0xFF) << 8 | (h126[3] & 0xFF)) == 126);

        byte[] h65535 = WsFrame.header(WsFrame.OP_BINARY, 65535, null);
        check("65535 仍是 16 位档", h65535.length == 4);
        check("65535 编码正确",
                ((h65535[2] & 0xFF) << 8 | (h65535[3] & 0xFF)) == 65535);

        byte[] hbig = WsFrame.header(WsFrame.OP_BINARY, 70000, null);
        check("70000 -> 10 字节头", hbig.length == 10);
        check("长度码 127", (hbig[1] & 0x7F) == 127);
        long dec = 0;
        for (int i = 2; i < 10; i++) {
            dec = (dec << 8) | (long) (hbig[i] & 0xFF);
        }
        check("64 位长度解出 70000", dec == 70000L);
    }

    // ---- 3. 编码 -> 读取 往返 ----
    private static void testRoundTripText() throws Exception {
        System.out.println("[3] encode -> FrameReader 往返(服务器不掩码)");
        String text = "{\"post_type\":\"message\",\"raw_message\":\"你好\"}";
        byte[] data = text.getBytes("UTF-8");
        byte[] frame = WsFrame.encode(WsFrame.OP_TEXT, data, 0, data.length, null);

        WsFrame.FrameReader fr = new WsFrame.FrameReader(new ByteArrayInputStream(frame));
        WsFrame.Frame f = fr.next();
        check("不是 null", f != null);
        check("opcode = TEXT", f.opcode == WsFrame.OP_TEXT);
        check("FIN = true", f.fin);
        check("声明长度一致", f.length == data.length);
        byte[] back = readAll(f.payload);
        check("载荷逐字节一致", java.util.Arrays.equals(data, back));
        check("再读一帧得 null(EOF)", fr.next() == null);
    }

    // ---- 4. 客户端掩码 ----
    private static void testMasking() throws Exception {
        System.out.println("[4] 客户端掩码:写字 -> 读回解开");
        String text = "send_private_msg";
        byte[] data = text.getBytes("UTF-8");
        byte[] key = { 0x12, 0x34, 0x56, 0x78 };
        byte[] frame = WsFrame.encode(WsFrame.OP_TEXT, data, 0, data.length, key);

        check("线上字节被掩码过(不等于原文)",
                !java.util.Arrays.equals(data,
                        java.util.Arrays.copyOfRange(frame, frame.length - data.length,
                                frame.length)));
        WsFrame.FrameReader fr = new WsFrame.FrameReader(new ByteArrayInputStream(frame));
        WsFrame.Frame f = fr.next();
        byte[] back = readAll(f.payload);
        check("读回来的载荷等于原文", java.util.Arrays.equals(data, back));
    }

    // ---- 5. 连续两帧 ----
    private static void testTwoFramesBackToBack() throws Exception {
        System.out.println("[5] 一个流里连续两帧(不能串味)");
        byte[] a = "AAA".getBytes("UTF-8");
        byte[] b = "BBBBBB".getBytes("UTF-8");
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        bo.write(WsFrame.encode(WsFrame.OP_TEXT, a, 0, a.length, null));
        bo.write(WsFrame.encode(WsFrame.OP_TEXT, b, 0, b.length, null));

        WsFrame.FrameReader fr = new WsFrame.FrameReader(
                new ByteArrayInputStream(bo.toByteArray()));
        WsFrame.Frame f1 = fr.next();
        check("第 1 帧 = AAA", "AAA".equals(new String(readAll(f1.payload), "UTF-8")));
        WsFrame.Frame f2 = fr.next();
        check("第 2 帧 = BBBBBB", "BBBBBB".equals(new String(readAll(f2.payload), "UTF-8")));
        check("第 3 次读到 EOF", fr.next() == null);
    }

    // ---- 6. 分片 ----
    private static void testFragmented() throws Exception {
        System.out.println("[6] 分片消息:首帧 FIN=0 + 续帧 FIN=1");
        byte[] p1 = "前半段,".getBytes("UTF-8");
        byte[] p2 = "后半段".getBytes("UTF-8");
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        bo.write(raw(WsFrame.OP_TEXT, false, p1, null));
        bo.write(raw(WsFrame.OP_CONTINUATION, true, p2, null));

        WsFrame.FrameReader fr = new WsFrame.FrameReader(
                new ByteArrayInputStream(bo.toByteArray()));
        WsFrame.Frame f = fr.next();
        check("首帧 FIN=0", !f.fin);
        byte[] all = readAll(f.payload);
        String joined = new String(all, "UTF-8");
        check("跨分片拼出完整消息", "前半段,后半段".equals(joined));
        check("分片后紧随 EOF", fr.next() == null);
    }

    // ---- 7. 大载荷 ----
    private static void testBigPayload() throws Exception {
        System.out.println("[7] 256KB 单帧(好友列表体积)");
        int n = 256 * 1024;
        byte[] data = new byte[n];
        for (int i = 0; i < n; i++) {
            data[i] = (byte) ('a' + (i % 26));
        }
        byte[] frame = WsFrame.encode(WsFrame.OP_TEXT, data, 0, n, null);
        WsFrame.FrameReader fr = new WsFrame.FrameReader(new ByteArrayInputStream(frame));
        WsFrame.Frame f = fr.next();
        check("声明长度 = " + n, f.length == n);
        byte[] back = readAll(f.payload);
        check("读完长度一致", back.length == n);
        check("内容一致", java.util.Arrays.equals(data, back));
    }

    // ---- 8. 空载荷 ----
    private static void testEmptyPayload() throws Exception {
        System.out.println("[8] 空载荷帧");
        byte[] frame = WsFrame.encode(WsFrame.OP_PING, new byte[0], 0, 0, null);
        WsFrame.FrameReader fr = new WsFrame.FrameReader(new ByteArrayInputStream(frame));
        WsFrame.Frame f = fr.next();
        check("opcode = PING", f.opcode == WsFrame.OP_PING);
        check("载荷读出 -1(立即 EOF)", f.payload.read() == -1);
    }

    // ---- 9. 控制帧操作码 ----
    private static void testControlOpcodes() throws Exception {
        System.out.println("[9] 控制帧操作码");
        byte[] payload = { 1, 2, 3 };
        int[] ops = { WsFrame.OP_CLOSE, WsFrame.OP_PING, WsFrame.OP_PONG };
        String[] names = { "CLOSE", "PING", "PONG" };
        for (int i = 0; i < ops.length; i++) {
            byte[] frame = WsFrame.encode(ops[i], payload, 0, payload.length, null);
            WsFrame.Frame f = new WsFrame.FrameReader(
                    new ByteArrayInputStream(frame)).next();
            check(names[i] + " 操作码 = " + ops[i], f.opcode == ops[i]);
            check(names[i] + " 载荷 = 3 字节", readAll(f.payload).length == 3);
        }
    }

    // ---- 10. 流式文本帧 ----
    private static void testStreamFrame() throws Exception {
        System.out.println("[10] TextStream 流式帧:长度/掩码/64 位长度");
        byte[] raw = new byte[50000];
        for (int i = 0; i < raw.length; i++) {
            raw[i] = (byte) ((i * 37 + 11) & 0xFF);
        }
        String prefix = "{\"action\":\"send_group_msg\",\"params\":{\"message\":[{\"type\":\"video\",\"data\":{\"file\":\"base64://";
        String suffix = "\"}}]}],\"echo\":\"1\"}";
        String expected = prefix + Base64.encode(raw) + suffix;
        byte[] expectedBytes = expected.getBytes("UTF-8");
        TextStream ts = new TextStream(prefix, new BytesPayload(raw), suffix);
        check("TextStream 长度 = 前缀+Base64+后缀",
                ts.length() == (long) expectedBytes.length);

        byte[] key = { 0x11, 0x22, 0x33, 0x44 };
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        byte[] buf = new byte[10000];
        long pos = 0;
        boolean first = true;
        while (true) {
            int n = ts.read(buf, 0, buf.length);
            if (n < 0) {
                break;
            }
            if (n == 0) {
                continue;
            }
            boolean last = pos + n >= ts.length();
            WsFrame.writeFragment(bo, last, first ? WsFrame.OP_TEXT : WsFrame.OP_CONTINUATION,
                    buf, 0, n, key);
            pos += n;
            first = false;
            if (last) {
                break;
            }
        }
        WsFrame.FrameReader fr = new WsFrame.FrameReader(
                new ByteArrayInputStream(bo.toByteArray()));
        WsFrame.Frame f = fr.next();
        check("分片首帧 FIN=0 / opcode=TEXT",
                !f.fin && f.opcode == WsFrame.OP_TEXT);
        byte[] back = readAll(f.payload);
        check("多分片重组的载荷逐字节等于 prefix+Base64+suffix",
                java.util.Arrays.equals(expectedBytes, back));
        check("分片消息后无多余帧", fr.next() == null);
    }

    private static final class BytesPayload implements StreamPayload {
        private final byte[] data;
        private int pos;

        BytesPayload(byte[] data) {
            this.data = data;
        }

        public long length() {
            return data.length;
        }

        public int read(byte[] b, int off, int len) {
            if (pos >= data.length) {
                return -1;
            }
            int n = len < data.length - pos ? len : data.length - pos;
            System.arraycopy(data, pos, b, off, n);
            pos += n;
            return n;
        }

        public void close() {
        }
    }

    // ---------------- 工具 ----------------

    private static byte[] readAll(InputStream in) throws IOException {
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        byte[] b = new byte[777]; // 刻意用非对称尺寸,顺带测边界
        int n;
        while ((n = in.read(b, 0, b.length)) > 0) {
            bo.write(b, 0, n);
        }
        return bo.toByteArray();
    }

    /** 手工构造任意 FIN/opcode 的帧(encode 总是发 FIN=1,测分片得自己拼) */
    private static byte[] raw(int opcode, boolean fin, byte[] data, byte[] maskKey) {
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        int len = data.length;
        bo.write((fin ? 0x80 : 0) | (opcode & 0x0F));
        int maskBit = maskKey != null ? 0x80 : 0;
        if (len < 126) {
            bo.write(maskBit | len);
        } else if (len <= 0xFFFF) {
            bo.write(maskBit | 126);
            bo.write((len >> 8) & 0xFF);
            bo.write(len & 0xFF);
        } else {
            bo.write(maskBit | 127);
            for (int i = 0; i < 4; i++) {
                bo.write(0);
            }
            bo.write((len >>> 24) & 0xFF);
            bo.write((len >> 16) & 0xFF);
            bo.write((len >> 8) & 0xFF);
            bo.write(len & 0xFF);
        }
        if (maskKey != null) {
            for (int i = 0; i < 4; i++) {
                bo.write(maskKey[i]);
            }
        }
        for (int i = 0; i < len; i++) {
            int v = data[i] & 0xFF;
            if (maskKey != null) {
                v ^= maskKey[i & 3] & 0xFF;
            }
            bo.write(v);
        }
        return bo.toByteArray();
    }
}
