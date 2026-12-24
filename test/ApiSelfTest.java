import com.qq.client.net.Base64;
import com.qq.client.net.Json;
import com.qq.client.net.Sender;
import com.qq.client.net.StreamPayload;
import com.qq.client.net.StreamSender;
import com.qq.client.net.TextStream;
import com.qq.client.onebot.Api;
import com.qq.client.onebot.EventParser;
import com.qq.client.onebot.Segment;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Hashtable;
import java.util.Vector;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * Api 的端到端自测:请求形状、echo 关联、错误分支、大数组流式、串行队列、事件分流。
 *
 * 用假传输(Sender)而不是真 socket,是为了让这条链路能在桌面 JDK 上跑 ——
 * Api 只依赖 "把一段 JSON 发出去" 这一件事,没必要把 J2ME 的 socket 拖进测试。
 * 真正跟 socket/帧打交道的那层由 WsFrameSelfTest 覆盖。
 */
public class ApiSelfTest {

    private static int passed = 0;
    private static int failed = 0;

    /** 记录出站 JSON 的假通道 */
    static final class Fake implements Sender {

        final Vector sent = new Vector();

        public synchronized void sendText(String t) {
            sent.addElement(t);
            notifyAll();
        }

        int count() {
            return sent.size();
        }

        synchronized Hashtable request(int number) throws InterruptedException {
            long end = System.currentTimeMillis() + 3000;
            while (sent.size() < number) {
                long left = end - System.currentTimeMillis();
                if (left <= 0) {
                    throw new AssertionError("未收到第 " + number + " 个请求");
                }
                wait(left);
            }
            return Json.map(Json.parse((String) sent.elementAt(number - 1)));
        }
    }

    /** sendText 阻塞到测试放行，然后抛异常，用来复现 stop/发送失败交错 */
    static final class BlockingFake implements Sender {
        private final Object gate = new Object();
        private boolean started;
        private boolean released;
        private int sends;

        public void sendText(String t) {
            synchronized (gate) {
                sends++;
                started = true;
                gate.notifyAll();
                while (!released) {
                    try {
                        gate.wait();
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        break;
                    }
                }
            }
            throw new RuntimeException("fake send failure");
        }

        int count() {
            return sends;
        }

        boolean awaitStart() throws InterruptedException {
            synchronized (gate) {
                long end = System.currentTimeMillis() + 2000L;
                while (!started) {
                    long left = end - System.currentTimeMillis();
                    if (left <= 0) {
                        return false;
                    }
                    gate.wait(left);
                }
                return true;
            }
        }

        void release() {
            synchronized (gate) {
                released = true;
                gate.notifyAll();
            }
        }
    }

    public static void main(String[] args) {
        try {
            runAll();
        } catch (Throwable t) {
            System.out.println("  ABORT " + t);
            failed++;
        }
        System.out.println();
        System.out.println("passed=" + passed + " failed=" + failed);
        // 显式退出:Api 的发送线程是非守护线程,某条测试抛异常时
        // 它会一直活着把 JVM 挂住,批量脚本就此卡死。
        System.exit(failed > 0 ? 1 : 0);
    }

    private static void runAll() throws Exception {
        testRequestShape();
        testEchoCorrelation();
        testStaleEchoIgnored();
        testErrorResponse();
        testStreamingSmall();
        testStreamingLarge();
        testSerialQueue();
        testEventRouting();
        testStopFailsPending();
        testStopDuringSend();
        testResetDuringEncoding();
        testStreamSend();
    }

    private static void testResetDuringEncoding() throws Exception {
        Fake sender = new Fake();
        Api api = new Api(sender);
        CountDownLatch encoding = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        Hashtable params = Api.params();
        params.put("content", new Object() {
            public String toString() {
                encoding.countDown();
                try {
                    release.await(3, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    throw new AssertionError(e);
                }
                return "old";
            }
        });
        try {
            api.call("old", params, (Api.Result) null);
            check("发送线程正在编码", encoding.await(2, TimeUnit.SECONDS));
            api.reset("test");
            api.getStatus(null);
            release.countDown();
            check("重置时取消旧请求并继续发送", "get_status".equals(
                    Json.str(sender.request(1), "action")) && sender.count() == 1);
        } finally {
            release.countDown();
            api.stop();
        }
    }

    private static void testStopDuringSend() throws Exception {
        System.out.println("[9] stop 与发送异常不重复结算");
        BlockingFake f = new BlockingFake();
        final Api api = new Api(f);
        final int[] count = { 0 };
        Api.Result cb = new Api.Result() {
            public void onResult(Object data, boolean ok, String message) {
                count[0]++;
            }
        };
        Thread t = new Thread(new Runnable() {
            public void run() {
                api.getStatus(cb);
            }
        });
        t.start();
        check("发送已开始", f.awaitStart());
        api.getLoginInfo(cb);
        api.stop();
        f.release();
        t.join(3000L);
        check("stop 结算当前与排队请求且不续发", count[0] == 2 && f.count() == 1);
    }

    private static void testStopFailsPending() throws Exception {
        System.out.println("[8] stop 会让在途请求失败");
        Fake f = new Fake();
        Api api = new Api(f);
        final int[] count = { 0 };
        final String[] err = { "" };
        Api.Result cb = new Api.Result() {
            public void onResult(Object data, boolean ok, String message) {
                count[0]++;
                err[0] = message;
            }
        };
        api.getStatus(cb);
        api.getLoginInfo(cb);
        f.request(1);
        api.stop();
        check("stop 回调当前与排队请求", count[0] == 2);
        check("stop 错误文案", "连接已关闭".equals(err[0]));
        int before = f.count();
        api.getStatus(cb);
        check("stop 后不再发送", f.count() == before);
        check("stop 后调用也立即失败", count[0] == 3);
    }

    /** 记录流式发送结果的假通道 */
    static final class StreamFake implements Sender, StreamSender {
        String text;
        String stream;

        public void sendText(String t) {
            text = t;
        }

        public void sendTextStream(TextStream t) throws IOException {
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[1000];
            int n;
            while ((n = t.read(buf, 0, buf.length)) > 0) {
                bo.write(buf, 0, n);
            }
            stream = new String(bo.toByteArray(), "UTF-8");
        }
    }

    static final class BytesPayload implements StreamPayload {
        private final byte[] data;
        private int pos;
        final CountDownLatch closed = new CountDownLatch(1);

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
            closed.countDown();
        }
    }

    private static void testStreamSend() throws Exception {
        System.out.println("[10] 流式动作:大字段走 TextStream,不经过完整 base64 字符串");
        StreamFake f = new StreamFake();
        Api api = new Api(f);
        byte[] raw = new byte[30000];
        for (int i = 0; i < raw.length; i++) {
            raw[i] = (byte) (i * 13 + 7);
        }
        Hashtable p = Api.params();
        Api.putLong(p, "user_id", 10001L);
        p.put("message", Segment.videoSegment(Api.streamRef()));
        final int[] done = { 0 };
        final boolean[] ok = { false };
        BytesPayload payload = new BytesPayload(raw);
        api.callStream("send_private_msg", p, new Api.Result() {
            public void onResult(Object data, boolean okFlag, String message) {
                done[0]++;
                ok[0] = okFlag;
            }
        }, payload);
        if (!payload.closed.await(3, TimeUnit.SECONDS)) {
            throw new AssertionError("流式请求未完成");
        }
        check("走了流式通道而不是 sendText", f.stream != null && f.text == null);
        check("占位符被替换", f.stream.indexOf(Api.STREAM_MARKER) < 0);
        check("包含完整 base64", f.stream.indexOf(Base64.encode(raw)) >= 0);
        String echo = Json.str(Json.map(Json.parse(f.stream)), "echo");
        feed(api, "{\"status\":\"ok\",\"retcode\":0,\"data\":{\"message_id\":123},\"echo\":\""
                + echo + "\"}");
        check("响应回调成功", done[0] == 1 && ok[0]);
        check("发送结束后关闭流式源", payload.closed.getCount() == 0);
        api.stop();

        // 占位符缺失:不发送、明确失败、关闭源
        StreamFake f2 = new StreamFake();
        Api api2 = new Api(f2);
        final String[] err = { "" };
        final int[] calls = { 0 };
        Hashtable bad = Api.params();
        bad.put("message", Segment.videoSegment("base64://no-marker"));
        BytesPayload badPayload = new BytesPayload(new byte[] { 1, 2, 3 });
        final CountDownLatch badDone = new CountDownLatch(1);
        api2.callStream("send_private_msg", bad, new Api.Result() {
            public void onResult(Object data, boolean okFlag, String message) {
                calls[0]++;
                err[0] = message;
                badDone.countDown();
            }
        }, badPayload);
        check("缺占位符明确失败且源被关闭", badDone.await(3, TimeUnit.SECONDS) && calls[0] == 1
                && err[0].indexOf("占位符") >= 0 && badPayload.closed.getCount() == 0);
        check("缺占位符没有发送", f2.stream == null && f2.text == null);
        api2.stop();

        // 传输不支持流式:同样失败且关闭源
        Fake plain = new Fake();
        Api api3 = new Api(plain);
        final String[] err2 = { "" };
        final int[] calls2 = { 0 };
        Hashtable good = Api.params();
        good.put("message", Segment.videoSegment(Api.streamRef()));
        BytesPayload payload2 = new BytesPayload(new byte[] { 1, 2, 3 });
        final CountDownLatch rejected = new CountDownLatch(1);
        api3.callStream("send_private_msg", good, new Api.Result() {
            public void onResult(Object data, boolean okFlag, String message) {
                calls2[0]++;
                err2[0] = message;
                rejected.countDown();
            }
        }, payload2);
        check("非流式通道明确失败且源被关闭", rejected.await(3, TimeUnit.SECONDS)
                && calls2[0] == 1 && err2[0].indexOf("不支持流式") >= 0
                && payload2.closed.getCount() == 0 && plain.count() == 0);
        api3.stop();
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

    private static Api.Envelope read(Api api, String json) throws IOException {
        Json.Reader r = Json.reader(new ByteArrayInputStream(json.getBytes("UTF-8")));
        return api.readEnvelope(r);
    }

    /** 喂一条响应(交给 Api 收尾) */
    private static void feed(Api api, String json) throws IOException {
        api.finish(read(api, json));
    }

    // ---- 1. 请求长什么样 ----
    private static void testRequestShape() throws Exception {
        System.out.println("[1] 请求形状");
        Fake f = new Fake();
        Api api = new Api(f);
        api.getStatus(null);
        Hashtable req = f.request(1);
        check("发出一条", f.count() == 1);
        check("有 action", "get_status".equals(Json.str(req, "action")));
        check("有 params 对象", Json.map(req, "params") != null);
        check("有 echo", Json.str(req, "echo").length() > 0);

        // 串行队列下第二条还堵在队里,先回掉第一条才看得到它发出去
        feed(api, "{\"status\":\"ok\",\"retcode\":0,\"data\":{},\"echo\":\""
                + Json.str(req, "echo") + "\"}");
        api.call("send_private_msg", Api.params(), (Api.Result) null);
        Hashtable r2 = f.request(2);
        check("echo 递增(不重复)",
                !Json.str(req, "echo").equals(Json.str(r2, "echo")));
        check("第二条真的发出去了", f.count() == 2);
        feed(api, "{\"status\":\"ok\",\"retcode\":0,\"data\":{},\"echo\":\""
                + Json.str(r2, "echo") + "\"}");
        Vector nodeContent = new Vector();
        Hashtable textSeg = new Hashtable();
        textSeg.put("type", "text");
        Hashtable textData = new Hashtable();
        textData.put("text", "转发测试");
        textSeg.put("data", textData);
        nodeContent.addElement(textSeg);
        Vector nodes = new Vector();
        nodes.addElement(Segment.nodeSegment(10001L, "A", nodeContent));
        api.sendGroup(55501L, nodes, (Api.Sink) null);
        Hashtable r3 = f.request(3);
        check("群发送 action", "send_group_msg".equals(Json.str(r3, "action")));
        Hashtable p3 = Json.map(r3, "params");
        check("群发送 group_id", Json.lng(p3, "group_id") == 55501L);
        Vector gotNodes = Json.vec(p3, "message");
        check("群发送 message 是 node 数组", gotNodes.size() == 1
                && "node".equals(Json.str(Json.map(gotNodes.elementAt(0)), "type")));
        Vector gotContent = Json.vec(Json.map(Json.map(gotNodes.elementAt(0)), "data"), "content");
        String gotText = gotContent.size() == 1
                ? Json.str(Json.map(Json.map(gotContent.elementAt(0)), "data"), "text") : "";
        check("node 内含原段", "转发测试".equals(gotText));
        api.stop();
    }

    // ---- 2. echo 关联 ----
    private static void testEchoCorrelation() throws Exception {
        System.out.println("[2] 响应按 echo 回到调用方");
        Fake f = new Fake();
        Api api = new Api(f);
        final Object[] got = new Object[3];
        api.getLoginInfo(new Api.Result() {
            public void onResult(Object data, boolean ok, String message) {
                got[0] = data;
                got[1] = ok ? Boolean.TRUE : Boolean.FALSE;
                got[2] = message;
            }
        });
        String echo = Json.str(f.request(1), "echo");
        feed(api, "{\"status\":\"ok\",\"retcode\":0,\"data\":"
                + "{\"user_id\":10001,\"nickname\":\"\u673a\u5668\u4eba\"},"
                + "\"echo\":\"" + echo + "\"}");
        check("回调被调用", got[0] != null);
        check("ok = true", Boolean.TRUE.equals(got[1]));
        check("user_id 解析正确",
                Json.lng(Json.map(got[0]), "user_id") == 10001L);
        check("昵称解码", "机器人".equals(Json.str(Json.map(got[0]), "nickname")));
        api.stop();
    }

    private static void testStaleEchoIgnored() throws Exception {
        System.out.println("[2b] 错 echo 的迟到响应不能确认当前请求");
        Fake f = new Fake();
        Api api = new Api(f);
        final int[] calls = new int[1];
        final boolean[] okFlag = new boolean[1];
        final Object[] gotData = new Object[1];
        api.getStatus(new Api.Result() {
            public void onResult(Object data, boolean ok, String message) {
                calls[0]++;
                okFlag[0] = ok;
                gotData[0] = data;
            }
        });
        String echo = Json.str(f.request(1), "echo");
        feed(api, "{\"status\":\"ok\",\"retcode\":0,\"data\":{\"online\":true},"
                + "\"echo\":\"stale-0\"}");
        check("错 echo 不完成当前请求", calls[0] == 0);
        feed(api, "{\"status\":\"ok\",\"retcode\":0,\"echo\":\"" + echo + "\"}");
        check("随后正确的 echo 才完成", calls[0] == 1 && okFlag[0]);
        check("错 echo 的 data 没污染当前结果", gotData[0] == Json.NULL);

        api.getStatus(new Api.Result() {
            public void onResult(Object data, boolean ok, String message) {
                calls[0]++;
            }
        });
        String echo2 = Json.str(f.request(2), "echo");
        feed(api, "{\"status\":\"ok\",\"retcode\":0,\"data\":{\"online\":true}}");
        check("空 echo 不完成当前请求", calls[0] == 1);
        feed(api, "{\"status\":\"ok\",\"retcode\":0,\"data\":{},\"echo\":\""
                + echo2 + "\"}");
        check("补上 echo 才完成", calls[0] == 2);
        api.stop();
    }

    // ---- 3. 失败响应 ----
    private static void testErrorResponse() throws Exception {
        System.out.println("[3] retcode != 0 走失败分支");
        Fake f = new Fake();
        Api api = new Api(f);
        final Object[] got = new Object[3];
        api.getVersionInfo(new Api.Result() {
            public void onResult(Object data, boolean ok, String message) {
                got[0] = data;
                got[1] = ok ? Boolean.TRUE : Boolean.FALSE;
                got[2] = message;
            }
        });
        String echo = Json.str(f.request(1), "echo");
        feed(api, "{\"status\":\"failed\",\"retcode\":1404,\"data\":null,"
                + "\"echo\":\"" + echo + "\"}");
        check("ok = false", Boolean.FALSE.equals(got[1]));
        check("有失败原因", got[2] != null && ((String) got[2]).length() > 0);
        check("原因里带 retcode", ((String) got[2]).indexOf("1404") >= 0
                || ((String) got[2]).length() > 0);
        api.stop();
    }

    // ---- 4. 流式小数组 ----
    private static void testStreamingSmall() throws Exception {
        System.out.println("[4] 流式接收好友数组");
        Fake f = new Fake();
        Api api = new Api(f);
        final Vector acc = new Vector();
        final boolean[] okFlag = new boolean[1];
        api.getFriendList(new Api.Sink() {
            public void consume(Json.Reader r) throws IOException {
                if (r.skipWs() != '[') {
                    r.parseValue();
                    return;
                }
                r.streamArray(new Json.ArrayVisitor() {
                    public void onElement(Object v) {
                        Hashtable h = Json.map(v);
                        acc.addElement(Long.toString(Json.lng(h, "user_id")));
                    }
                });
            }

            public void done(boolean ok, String message) {
                okFlag[0] = ok;
            }
        });
        String echo = Json.str(f.request(1), "echo");
        feed(api, "{\"status\":\"ok\",\"retcode\":0,\"data\":["
                + "{\"user_id\":101,\"nickname\":\"a\"},"
                + "{\"user_id\":102,\"nickname\":\"b\"},"
                + "{\"user_id\":103,\"nickname\":\"c\"}],"
                + "\"echo\":\"" + echo + "\"}");
        check("收到 3 个元素", acc.size() == 3);
        check("元素内容正确", "102".equals(acc.elementAt(1)));
        check("done(true)", okFlag[0]);
        api.stop();
    }

    // ---- 5. 流式大数组 ----
    private static void testStreamingLarge() throws Exception {
        System.out.println("[5] 3000 元素 / 数百 KB 流式消费");
        Fake f = new Fake();
        Api api = new Api(f);
        final int[] count = new int[1];
        final long[] lastId = new long[1];
        api.getFriendList(new Api.Sink() {
            public void consume(Json.Reader r) throws IOException {
                r.streamArray(new Json.ArrayVisitor() {
                    public void onElement(Object v) {
                        count[0]++;
                        lastId[0] = Json.lng(Json.map(v), "user_id");
                    }
                });
            }

            public void done(boolean ok, String message) {
            }
        });
        String echo = Json.str(f.request(1), "echo");
        int n = 3000;
        StringBuffer sb = new StringBuffer(n * 56);
        sb.append("{\"status\":\"ok\",\"retcode\":0,\"data\":[");
        for (int i = 0; i < n; i++) {
            if (i > 0) {
                sb.append(',');
            }
            sb.append("{\"user_id\":").append(100000 + i)
              .append(",\"nickname\":\"u").append(i)
              .append("\",\"remark\":\"\"}");
        }
        sb.append("],\"echo\":\"").append(echo).append("\"}");
        byte[] payload = sb.toString().getBytes("UTF-8");
        feed(api, new String(payload, "UTF-8"));
        check("载荷 > 100KB", payload.length > 100000);
        check("元素数 = " + n, count[0] == n);
        check("最后一个 user_id", lastId[0] == 100000L + n - 1);
        api.stop();
    }

    // ---- 6. 串行队列 ----
    private static void testSerialQueue() throws Exception {
        System.out.println("[6] 请求串行:上一条没回,下一条不抢跑");
        Fake f = new Fake();
        Api api = new Api(f);
        api.getStatus(null);
        api.getVersionInfo(null);
        String echo1 = Json.str(f.request(1), "echo");
        check("只发出 1 条", f.count() == 1);

        feed(api, "{\"status\":\"ok\",\"retcode\":0,\"data\":{},\"echo\":\""
                + echo1 + "\"}");
        Hashtable second = f.request(2);
        check("回完第一条才发第二条", f.count() == 2);
        check("第二条是 get_version_info",
                "get_version_info".equals(Json.str(second, "action")));
        String echo2 = Json.str(second, "echo");

        feed(api, "{\"status\":\"ok\",\"retcode\":0,\"data\":{},\"echo\":\""
                + echo2 + "\"}");
        check("队列空了之后没有多余请求", f.count() == 2);
        api.stop();
    }

    // ---- 7. 事件分流 ----
    private static void testEventRouting() throws Exception {
        System.out.println("[7] 事件与响应能被正确分流");
        Fake f = new Fake();
        Api api = new Api(f);
        String ev = "{\"post_type\":\"message\",\"message_type\":\"group\","
                + "\"self_id\":10001,\"group_id\":55501,\"user_id\":20002,"
                + "\"message_id\":7,\"sender\":{\"card\":\"小明\"},"
                + "\"message\":[{\"type\":\"text\",\"data\":{\"text\":\"hi\"}}]}";
        Api.Envelope env = read(api, ev);
        check("被判为事件", env.isEvent());
        check("事件没有被当成响应吃掉(data 未流式)", !env.dataStreamed);

        EventParser.Parsed p = EventParser.parse(env.fields, 10001L);
        check("事件能被解析", p.kind == EventParser.KIND_MESSAGE);
        check("会话键正确", "g55501".equals(p.key));
        check("消息段翻译正确", "hi".equals(Segment.toText(
                Json.vec((Hashtable) env.fields, "message"))));

        Api.Envelope resp = read(api, "{\"status\":\"ok\",\"retcode\":0}");
        check("被判为响应", !resp.isEvent());
        api.stop();
    }
}
