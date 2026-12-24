import com.qq.client.QQMidlet;
import com.qq.client.Session;
import com.qq.client.model.Message;
import com.qq.client.net.Base64;
import com.qq.client.net.Json;
import com.qq.client.net.OneBotWs;
import com.qq.client.net.StreamPayload;
import com.qq.client.net.TextStream;
import com.qq.client.net.WsFrame;
import com.qq.client.onebot.Api;
import com.qq.client.ui.Field;
import com.qq.client.ui.UIManager;
import com.qq.client.ui.screens.QzoneComposeScreen;
import com.qq.client.ui.screens.QzoneScreen;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.lang.reflect.Method;
import java.util.Hashtable;
import java.util.Vector;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import javax.microedition.lcdui.Display;

/** 用 MIDP 桩、可暂停的 UI 队列和内存流验证断线、并发写帧和空间页面。 */
public class ConnectionSelfTest {
    private static int passed;

    public static void main(String[] args) {
        try {
            chat(false);
            chat(true);
            blockedClose(false);
            blockedClose(true);
            fragments();
            details();
            upload(false);
            upload(true);
            System.out.println("passed=" + passed + " failed=0");
        } catch (Throwable t) {
            t.printStackTrace();
            System.exit(1);
        }
        System.exit(0); // 桩 UIManager 的光标线程会一直运行
    }

    private static void check(String name, boolean ok) {
        if (!ok) {
            throw new AssertionError(name);
        }
        System.out.println("  PASS  " + name);
        passed++;
    }

    private static java.lang.reflect.Field field(Object o, String key) throws Exception {
        java.lang.reflect.Field f = o.getClass().getDeclaredField(key);
        f.setAccessible(true);
        return f;
    }

    private static class PausedDisplay extends Display {
        final ConcurrentLinkedQueue<Runnable> queue = new ConcurrentLinkedQueue<Runnable>();
        public void callSerially(Runnable r) { queue.add(r); }
        void drain() {
            Runnable r;
            while ((r = queue.poll()) != null) {
                r.run();
            }
        }
    }

    private static class App extends QQMidlet {
        final PausedDisplay display = new PausedDisplay();
        final Session session = new Session(this);
        final UIManager ui = new UIManager(display, session);

        App(Api api) throws Exception {
            field(session, "api").set(session, api);
            field(session, "selfVerified").setBoolean(session, true);
            session.qq = 999;
        }

        public Display getDisplay() { return display; }
        public UIManager getUI() { return ui; }

        void reply(String echo, String data) throws IOException {
            session.onMessage(Json.reader("{\"status\":\"ok\",\"echo\":\"" + echo
                    + "\",\"data\":" + data + "}"));
        }
    }

    private static void chat(boolean logout) throws Exception {
        ApiSelfTest.Fake sender = new ApiSelfTest.Fake();
        Api api = new Api(sender);
        App app = new App(api);
        Session s = app.session;
        Message m = new Message("Hello", true);
        m.localId = "local";
        m.state = Message.ST_SENDING;
        s.getChat("u123").addMessage(m);
        s.sendMsg("u123", "Hello", m.localId);
        app.reply(Json.str(sender.request(1), "echo"), "{\"message_id\":111}");
        s.onMessage(Json.reader("{\"post_type\":\"message\",\"message_type\":\"private\","
                + "\"self_id\":999,\"user_id\":456,\"message_id\":222,\"time\":12345,"
                + "\"message\":[{\"type\":\"text\",\"data\":{\"text\":\"Hi\"}}]}"));
        if (logout) {
            s.disconnect();
        } else {
            s.onClose("test");
        }
        app.display.drain();
        if (logout) {
            check("主动断开后丢弃旧账号事件", m.id == null && s.totalUnread() == 0);
        } else {
            check("自动断线保留成功回执", m.state == Message.ST_NORMAL && "111".equals(m.id));
            check("自动断线保留入站消息", s.totalUnread() == 1);
            check("断线后必须重新验证账号", !s.isAccountVerified());
        }
        api.stop();
    }

    private static OneBotWs socket(OutputStream out) throws Exception {
        OneBotWs ws = new OneBotWs("test", 80, "/", "", null, false);
        field(ws, "out").set(ws, out);
        return ws;
    }

    /** 分别卡在关闭应答写入时、收到关闭帧前的普通写入时。 */
    private static void blockedClose(boolean busy) throws Exception {
        CountDownLatch writing = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        OneBotWs ws = socket(new OutputStream() {
            public void write(int b) throws IOException {
                writing.countDown();
                try {
                    if (!release.await(5, TimeUnit.SECONDS)) throw new IOException("test timeout");
                } catch (InterruptedException e) {
                    throw new IOException(e);
                }
            }
        });
        Object old = ws.connectionToken();
        Api api = new Api(ws);
        App app = new App(api);
        Method close = OneBotWs.class.getDeclaredMethod("sendCloseReply", byte[].class);
        close.setAccessible(true);
        try {
            if (busy) {
                Thread ui = new Thread(() -> app.ui.push(new QzoneScreen()));
                ui.start();
                check("已进入写帧", writing.await(2, TimeUnit.SECONDS));
                ui.join(1000);
                check("网络阻塞时空间页面仍能返回", !ui.isAlive() && api.inFlight() == 1);
            }
            Thread reader = new Thread(() -> {
                try {
                    close.invoke(ws, new byte[0]);
                } catch (Exception e) {
                    throw new AssertionError(e);
                }
            });
            reader.start();
            check("模拟阻塞写入", writing.await(2, TimeUnit.SECONDS));
            reader.join(1200);
            check("关闭超时不等写锁 busy=" + busy, !reader.isAlive() && ws.connectionToken() != old);
            ByteArrayOutputStream next = new ByteArrayOutputStream();
            field(ws, "out").set(ws, next);
            try {
                ws.sendTextAt("stale", old);
                throw new AssertionError("旧令牌仍可发送");
            } catch (IOException expected) {
                check("旧令牌不能写入新连接", next.size() == 0);
            }
        } finally {
            release.countDown();
            api.stop();
        }
    }

    private static void fragments() throws Exception {
        ByteArrayOutputStream wire = new ByteArrayOutputStream();
        OneBotWs ws = socket(wire);
        StreamPayload payload = new StreamPayload() {
            int pos;
            public long length() { return 49152; }
            public int read(byte[] data, int off, int len) throws IOException {
                // 24576 字节恰好编码为 32768 字节，首个分片已经写完。
                if (pos == 24576) {
                    try {
                        ws.sendTextAt("interleave", ws.connectionToken());
                        throw new AssertionError("分片期间插入了数据帧");
                    } catch (IOException expected) {
                        check("拒绝分片中的普通文本", wire.size() == 32776);
                    }
                    ws.writeFrame(OneBotWs.OP_PING, new byte[0], 0, 0, true);
                }
                if (pos == length()) return -1;
                pos += len;
                return len;
            }
            public void close() {}
        };
        ws.sendTextStream(new TextStream("", payload, ""));
        ws.sendText("next");
        byte[] bytes = wire.toByteArray();
        check("允许 Ping 和后续文本", bytes[0] == 1 && (bytes[32776] & 255) == 0x89
                && (bytes[32782] & 255) == 0x80 && (bytes[65558] & 255) == 0x81);
    }

    private static void tap(QzoneScreen screen, int x, int y) {
        screen.pointerPressed(x, y);
        screen.pointerReleased(x, y);
    }

    private static void details() throws Exception {
        ApiSelfTest.Fake sender = new ApiSelfTest.Fake();
        Api api = new Api(sender);
        App app = new App(api);
        QzoneScreen screen = new QzoneScreen();
        app.ui.push(screen);
        app.reply(Json.str(sender.request(1), "echo"), "{\"feeds\":["
                + "{\"uin\":123,\"tid\":\"one\",\"content\":\"A\"},"
                + "{\"uin\":456,\"tid\":null,\"content\":\"B\"}]}");
        app.display.drain();
        tap(screen, 80, 60);
        String echo = Json.str(sender.request(2), "echo");
        screen.onBack();
        tap(screen, 80, 150);
        app.reply(echo, "{\"tid\":\"one\",\"comments\":[],\"comment_num\":0}");
        app.display.drain();
        check("切到无编号动态后结束加载", !field(screen, "detailLoading").getBoolean(screen)
                && !"".equals(field(screen, "detailError").get(screen)));
        tap(screen, 218, 10);
        check("刷新不发空 tid", sender.count() == 2 && api.inFlight() == 0);
        api.stop();
    }

    /** 大包只记字节数和 FIN，避免测试代码在低堆配置下保留整段网络数据。 */
    private static class Wire extends OutputStream {
        final CountDownLatch finished = new CountDownLatch(1);
        final ByteArrayOutputStream copy;
        boolean header = true;
        boolean last;
        int frames;
        int length;
        Wire(boolean keep) { copy = keep ? new ByteArrayOutputStream() : null; }
        public void write(int b) { throw new AssertionError("预期分块写入"); }
        public void write(byte[] data, int off, int len) {
            if (header) {
                last = (data[off] & 128) != 0;
                header = false;
                frames++;
            } else {
                length += len;
            }
            if (copy != null) copy.write(data, off, len);
        }
        public void flush() {
            header = true;
            if (last) finished.countDown();
        }
    }

    private static void upload(boolean large) throws Exception {
        Wire wire = new Wire(!large);
        Api api = new Api(socket(wire));
        App app = new App(api);
        QzoneComposeScreen screen = new QzoneComposeScreen(null);
        app.ui.push(screen);
        String text = "正文\n\"\\ " + Api.STREAM_MARKER;
        ((Field) screen.getFocused()).setValue(text);
        Vector images = (Vector) field(screen, "images").get(screen);
        int[] sizes = large ? new int[] {524288, 524288, 524288, 524288}
                : new int[] {1, 2, 3, 3071, 3072, 3073, 32768, 8, 9};
        int encoded = 0;
        for (int size : sizes) {
            byte[] data = new byte[size];
            for (int i = 0; i < size; i++) data[i] = (byte) (i * 13 + size);
            images.addElement(data);
            encoded += Base64.encodedLength(size);
        }
        screen.pointerPressed(200, 290);
        check("发布全部分片 " + encoded, wire.finished.await(6, TimeUnit.SECONDS)
                && wire.frames > 1 && wire.length > encoded && wire.length < encoded + 512);
        if (!large) {
            WsFrame.FrameReader reader = new WsFrame.FrameReader(
                    new ByteArrayInputStream(wire.copy.toByteArray()));
            Hashtable req = Json.map(Json.reader(reader.next().payload).parseValue());
            Hashtable params = Json.map(req, "params");
            Vector list = Json.vec(params, "images");
            check("保留正文、可见范围和图片数", text.equals(Json.str(params, "content"))
                    && Json.integer(params, "ugc_right", -1) == 64 && list.size() == sizes.length
                    && "send_qzone_msg".equals(Json.str(req, "action")));
            for (int i = 0; i < sizes.length; i++) {
                String expected = "base64://" + Base64.encode((byte[]) images.elementAt(i));
                check("图片独立编码 " + sizes[i], expected.equals(list.elementAt(i)));
            }
            app.reply(Json.str(req, "echo"), "{}");
            app.display.drain();
            check("发布成功后解除忙状态", !field(screen, "publishing").getBoolean(screen));
        }
        api.stop();
    }
}
