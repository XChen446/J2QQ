import com.qq.client.net.Base64;
import com.qq.client.net.Json;

import java.io.ByteArrayInputStream;
import java.util.Hashtable;
import java.util.Vector;

/**
 * Json / Base64 的离线自测(直接跑在 JDK 上,不需要 J2ME 环境)。
 *
 * 这两个类只依赖 java.lang / java.util 的 CLDC 1.1 子集,
 * 所以可以在桌面上验证语法与语义,再去 WTK 打包。
 */
public class JsonSelfTest {

    private static int failed = 0;
    private static int passed = 0;

    public static void main(String[] args) throws Exception {
        testFriendList();
        testGroupMessageEvent();
        testStreamArray();
        testEscapesAndNull();
        testStringifyRoundTrip();
        testBase64();
        testBigStreamMemory();
        testLargeInteger();

        System.out.println();
        System.out.println("passed=" + passed + " failed=" + failed);
        if (failed > 0) {
            System.exit(1);
        }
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

    // ---- 1. get_friend_list 响应 ----
    private static void testFriendList() throws Exception {
        System.out.println("[1] get_friend_list 响应");
        String s = "{\"status\":\"ok\",\"retcode\":0,\"data\":["
                + "{\"user_id\":10001,\"nickname\":\"\\u5c0f\\u660e\",\"remark\":\"\"},"
                + "{\"user_id\":2147483648,\"nickname\":\"A \\\"quoted\\\" name\",\"remark\":\"\\u540c\\u4e8b\"}"
                + "]}";
        Hashtable root = Json.map(Json.parse(s));
        check("root 非空", root != null);
        check("status=ok", "ok".equals(Json.str(root, "status")));
        check("retcode=0", Json.lng(root, "retcode") == 0L);
        Vector data = Json.vec(root, "data");
        check("data 是数组且 2 项", data != null && data.size() == 2);
        Hashtable f0 = Json.map(data.elementAt(0));
        check("user_id=10001", Json.lng(f0, "user_id") == 10001L);
        check("nickname 中文解码", "小明".equals(Json.str(f0, "nickname")));
        check("remark 空串", "".equals(Json.str(f0, "remark")));
        Hashtable f1 = Json.map(data.elementAt(1));
        check("int64 边界 2147483648", Json.lng(f1, "user_id") == 2147483648L);
        check("引号转义", "A \"quoted\" name".equals(Json.str(f1, "nickname")));
        check("备注中文", "同事".equals(Json.str(f1, "remark")));
    }

    // ---- 2. 群消息事件(消息段数组) ----
    private static void testGroupMessageEvent() throws Exception {
        System.out.println("[2] 群消息事件 + 消息段数组");
        String s = "{\"post_type\":\"message\",\"message_type\":\"group\","
                + "\"time\":1735000000,\"self_id\":10001,\"message_id\":999,"
                + "\"group_id\":55501,"
                + "\"sender\":{\"user_id\":20002,\"nickname\":\"Tom\",\"card\":\"群名片\"},"
                + "\"message\":["
                + "{\"type\":\"at\",\"data\":{\"qq\":\"10001\"}},"
                + "{\"type\":\"text\",\"data\":{\"text\":\" 你好\"}},"
                + "{\"type\":\"face\",\"data\":{\"id\":\"178\"}},"
                + "{\"type\":\"image\",\"data\":{\"file\":\"a.jpg\",\"url\":\"http://x/a.jpg\"}}"
                + "],\"raw_message\":\"@我 你好[表情]\"}";
        Hashtable ev = Json.map(Json.parse(s));
        check("post_type=message", "message".equals(Json.str(ev, "post_type")));
        check("message_type=group", "group".equals(Json.str(ev, "message_type")));
        check("group_id", Json.lng(ev, "group_id") == 55501L);
        Hashtable sender = Json.map(ev, "sender");
        check("sender.card 优先", "群名片".equals(Json.str(sender, "card")));
        Vector segs = Json.vec(ev, "message");
        check("4 个消息段", segs != null && segs.size() == 4);
        Hashtable at = Json.map(segs.elementAt(0));
        check("段 type=at", "at".equals(Json.str(at, "type")));
        check("at.data.qq", "10001".equals(Json.str(Json.map(at, "data"), "qq")));
        Hashtable img = Json.map(segs.elementAt(3));
        check("图片段 url", "http://x/a.jpg".equals(Json.str(Json.map(img, "data"), "url")));
    }

    // ---- 3. 流式数组 ----
    private static void testStreamArray() throws Exception {
        System.out.println("[3] streamArray 逐元素消费");
        final int n = 5000;
        StringBuffer sb = new StringBuffer(n * 48);
        sb.append("{\"data\":[");
        for (int i = 0; i < n; i++) {
            if (i > 0) {
                sb.append(',');
            }
            sb.append("{\"user_id\":").append(10000 + i)
              .append(",\"nickname\":\"f").append(i).append("\",\"remark\":\"\"}");
        }
        sb.append("]}");
        Json.Reader r = Json.reader(new ByteArrayInputStream(sb.toString().getBytes("UTF-8")));
        final int[] count = new int[]{0};
        final long[] lastId = new long[]{0};
        r.expect('{');
        boolean sawData = "data".equals(r.parseString());
        r.expect(':');
        r.streamArray(new Json.ArrayVisitor() {
            public void onElement(Object v) {
                count[0]++;
                lastId[0] = Json.lng(Json.map(v), "user_id");
            }
        });
        check("键名解析为 data", sawData);
        check("流式计数 = " + n, count[0] == n);
        check("最后一个元素 user_id", lastId[0] == 10000L + n - 1);
    }

    // ---- 4. 转义与 null ----
    private static void testEscapesAndNull() throws Exception {
        System.out.println("[4] 转义 / 小数 / null");
        String s = "{\"a\":\"line1\\nline2\\ttab\",\"b\":null,\"c\":1.5e3,\"d\":-42,\"e\":true}";
        Hashtable m = Json.map(Json.parse(s));
        check("\\n\\t 解码", "line1\nline2\ttab".equals(Json.str(m, "a")));
        check("null 访问器返回空串", "".equals(Json.str(m, "b")));
        check("null 字段用 get 拿不到", Json.get(m, "b") == null);
        check("小数保留原文", "1.5e3".equals(Json.get(m, "c").toString()));
        check("负数 -42", Json.lng(m, "d") == -42L);
        check("boolean", Boolean.TRUE.equals(Json.get(m, "e")));
        check("不存在的键 -> 空串", "".equals(Json.str(m, "zzz")));
    }

    // ---- 5. 序列化往返 ----
    private static void testStringifyRoundTrip() throws Exception {
        System.out.println("[5] 动作请求序列化 -> 再解析");
        Hashtable params = new Hashtable();
        params.put("user_id", new Long(10001L));
        Vector segs = new Vector();
        Hashtable seg = new Hashtable();
        seg.put("type", "text");
        Hashtable data = new Hashtable();
        data.put("text", "你好 \"世界\"\n第二行");
        seg.put("data", data);
        segs.addElement(seg);
        params.put("message", segs);

        Hashtable req = new Hashtable();
        req.put("action", "send_private_msg");
        req.put("params", params);
        req.put("echo", "7");

        String json = Json.stringify(req);
        check("含 action", json.indexOf("\"send_private_msg\"") > 0);
        check("换行被转义", json.indexOf("\\n") > 0);
        check("引号被转义", json.indexOf("\\\"世界\\\"") > 0);

        Hashtable back = Json.map(Json.parse(json));
        Hashtable bp = Json.map(back, "params");
        check("往返 user_id", Json.lng(bp, "user_id") == 10001L);
        Vector bsegs = Json.vec(bp, "message");
        Hashtable bdata = Json.map(Json.map(bsegs.elementAt(0)), "data");
        check("往返文本一致", "你好 \"世界\"\n第二行".equals(Json.str(bdata, "text")));
    }

    // ---- 6. Base64 ----
    private static void testBase64() {
        System.out.println("[6] Base64(RFC 4648 测试向量)");
        String[][] vectors = {
            {"", ""},
            {"f", "Zg=="},
            {"fo", "Zm8="},
            {"foo", "Zm9v"},
            {"foob", "Zm9vYg=="},
            {"fooba", "Zm9vYmE="},
            {"foobar", "Zm9vYmFy"}
        };
        for (int i = 0; i < vectors.length; i++) {
            String got = Base64.encode(vectors[i][0].getBytes());
            check("\"" + vectors[i][0] + "\" -> " + vectors[i][1], vectors[i][1].equals(got));
        }
        byte[] key = new byte[16];
        for (int i = 0; i < 16; i++) {
            key[i] = (byte) (i * 17);
        }
        String k = Base64.encode(key);
        check("16 字节 -> 24 字符", k.length() == 24);
        check("Base64 decode foobar", "foobar".equals(new String(Base64.decode("Zm9vYmFy"))));
        byte[] back = Base64.decode(k);
        boolean same = back.length == key.length;
        for (int i = 0; same && i < key.length; i++) {
            same = back[i] == key[i];
        }
        check("Base64 16 字节编解码往返", same);
    }

    // ---- 7. 大数组不建整棵树 ----
    private static void testLargeInteger() throws Exception {
        System.out.println("[9] 超出 int64 的整数不回绕");
        Hashtable huge = Json.map(Json.parse("{\"id\":9223372036854775808}"));
        check("超过 Long.MAX 不变成负数", Json.lng(huge, "id", -1L) == -1L);
        Hashtable min = Json.map(Json.parse("{\"id\":-9223372036854775808}"));
        check("Long.MIN 仍可解析", Json.lng(min, "id", 0L) == Long.MIN_VALUE);
        Hashtable max = Json.map(Json.parse("{\"id\":9223372036854775807}"));
        check("Long.MAX 仍可解析", Json.lng(max, "id", 0L) == Long.MAX_VALUE);
    }

    private static void testBigStreamMemory() throws Exception {
        System.out.println("[7] 300KB 级数组流式消费");
        int n = 8000;
        StringBuffer sb = new StringBuffer(n * 60);
        sb.append("[");
        for (int i = 0; i < n; i++) {
            if (i > 0) {
                sb.append(',');
            }
            sb.append("{\"user_id\":").append(100000 + i)
              .append(",\"nickname\":\"用户").append(i)
              .append("\",\"remark\":\"备注").append(i).append("\"}");
        }
        sb.append("]");
        byte[] raw = sb.toString().getBytes("UTF-8");
        Json.Reader r = Json.reader(new ByteArrayInputStream(raw));
        final int[] count = new int[]{0};
        r.streamArray(new Json.ArrayVisitor() {
            public void onElement(Object v) {
                count[0]++;
            }
        });
        check("载荷 " + raw.length + " 字节 / " + n + " 元素", count[0] == n && raw.length > 250000);
    }
}
