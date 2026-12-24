package com.qq.client.onebot;

import java.io.IOException;
import java.util.Hashtable;
import java.util.Vector;

import com.qq.client.net.BoundSender;
import com.qq.client.net.Json;
import com.qq.client.net.Sender;
import com.qq.client.net.StreamPayload;
import com.qq.client.net.StreamSender;
import com.qq.client.net.TextStream;

/**
 * OneBot 11 的 WS 动作通道:请求构造、echo 关联、响应分发。
 *
 * 登录信息、列表、资料、历史走 HttpApi。发送、撤回和空间扩展走 WS。
 *
 * 1) 请求串行。WS 是一条双向流,响应和事件混在一起回来;而 JSON 没有
 *    "先读类型再读内容"的便宜路 —— 我们必须在遇到 data 字段的当下就决定
 *    是就地流式消费还是物化,可那时 echo 还没读到。办法只有一个:
 *    同一时刻只允许一条请求在飞,这样"当前请求的 Sink"就是确定的。
 *    (读取类动作走 HTTP 后,大列表不再占住这条队列。)
 *
 * 2) 先校验 echo 再交付 data。拿到完整信封、确认 echo 属于当前请求之后,才把 data 交给 Sink。
 *    以前在读到 data 的当时就流式消费,错 echo 的载荷会先污染当前接收器。
 *
 * 3) 由单个后台线程发包，写完才开始计响应超时。入队及接收响应都不做网络写入。
 */
public final class Api {

    /** 响应数据的消费者 */
    public interface Sink {

        /** 从 Reader 读掉 data 字段的值。数组用 r.streamArray() 逐元素读。 */
        void consume(Json.Reader r) throws IOException;

        /** 一条响应读完。ok=false 表示 retcode 非 0 或 status 不是 ok。 */
        void done(boolean ok, String message);
    }

    /** 小响应的便捷回调 */
    public interface Result {

        /** data 为 Json 值(Hashtable/Vector/String/Long/Boolean/Json.NULL) */
        void onResult(Object data, boolean ok, String message);
    }

    private static final int TIMEOUT_MS = 20000;

    /**
     * 流式动作占位符:调用方在 params 的文件字段里放 streamRef(),
     * Api 在发送时把占位符替换成 payload 的 Base64 流,不生成整段 Base64 字符串。
     */
    public static final String STREAM_MARKER = "__J2QQ_STREAM_PAYLOAD__";

    public static String streamRef() {
        return "base64://" + STREAM_MARKER;
    }

    /** 出站通道。真实实现是 OneBotWs,自测里是记录字符串的假实现。 */
    private final Sender out;
    private final Object lock = new Object();
    /** 待发的请求(Vector<Pending>) */
    private final Vector queue = new Vector();
    /** 正在等响应的那一条 */
    private Pending current;
    private long currentSince;
    private int seq;
    private volatile boolean running = true;

    /** 诊断:最后一次异常 */
    public volatile String lastError = "";

    private static final class Pending {
        String action;
        Hashtable params;
        Sink sink;
        String echo;
        boolean settled;
        StreamPayload stream;
        byte[][] images;
        Object boundToken;
        boolean sending;
        boolean streamClosed;
    }

    public Api(Sender out) {
        this.out = out;
        startSender();
    }

    /** 同 describe:Api 不依赖 OneBotWs 也要能报出异常 */
    static String describe(Throwable t) {
        String m = t.getClass().getName();
        if (t.getMessage() != null) {
            m = m + ": " + t.getMessage();
        }
        return m;
    }

    // ---------------- 请求构造(纯函数,可离线自测) ----------------

    /**
     * {"action":..,"params":{..},"echo":..}
     * params 为 null 时补空对象:部分协议端对缺失 params 会回 1400。
     */
    public static Hashtable request(String action, Hashtable params, String echo) {
        Hashtable req = new Hashtable();
        req.put("action", action);
        req.put("params", params == null ? new Hashtable() : params);
        req.put("echo", echo == null ? "" : echo);
        return req;
    }

    public static Hashtable params() {
        return new Hashtable();
    }

    public static Hashtable put(Hashtable h, String k, String v) {
        h.put(k, v == null ? "" : v);
        return h;
    }

    public static Hashtable putLong(Hashtable h, String k, long v) {
        h.put(k, new Long(v));
        return h;
    }

    public static Hashtable putBool(Hashtable h, String k, boolean v) {
        h.put(k, v ? Boolean.TRUE : Boolean.FALSE);
        return h;
    }

    /** 把 data 整体物化的小 Sink */
    public static Sink collect(final Result cb) {
        return new Sink() {
            private Object data = Json.NULL;

            public void consume(Json.Reader r) throws IOException {
                data = r.parseValue();
            }

            public void done(boolean ok, String message) {
                if (cb != null) {
                    cb.onResult(data, ok, message);
                }
            }
        };
    }

    // ---------------- 调用 ----------------

    public String call(String action, Hashtable params, Result cb) {
        return call(action, params, cb == null ? null : collect(cb));
    }

    /**
     * 发一个动作。data 是否会物化,由传进来的 Sink 自己决定 ——
     * collect 会整体物化,列表类 Sink 会 streamArray 逐元素消费。
     * Api 不替 Sink 做这个决定,否则就会出现"物化了却没人接"的空洞。
     */
    public String call(String action, Hashtable params, Sink sink) {
        return enqueue(action, params, sink, null);
    }

    /**
     * 发一个流式动作:params 里的文件字段必须是 Api.streamRef()(或手工放入
     * STREAM_MARKER);发送时由 StreamSender 直接把 payload 编成 Base64 写进帧,
     * 不构造整段 Base64 字符串。其余队列/echo/超时规则与 call 完全一致。
     */
    public String callStream(String action, Hashtable params, Sink sink, StreamPayload stream) {
        if (stream == null) {
            return call(action, params, sink);
        }
        return enqueue(action, params, sink, stream);
    }

    public String callStream(String action, Hashtable params, Result cb, StreamPayload stream) {
        return callStream(action, params, cb == null ? null : collect(cb), stream);
    }

    public Object connectionToken() {
        return out instanceof BoundSender ? ((BoundSender) out).connectionToken() : null;
    }

    /** 使用调用方在点击时绑定的物理连接令牌入队。 */
    public String callBound(String action, Hashtable params, Result cb, Object token) {
        return enqueue(action, params, cb == null ? null : collect(cb), null, token);
    }

    public String callBound(String action, Hashtable params, Sink sink, Object token) {
        return enqueue(action, params, sink, null, token);
    }

    /** images 是点击时的只读快照，后台逐张编码，按同一条请求结算。 */
    public String callWithImages(String action, Hashtable params, byte[][] images,
            Result cb, Object token) {
        return enqueue(action, params, cb == null ? null : collect(cb), null, token, images);
    }

    private String enqueue(String action, Hashtable params, Sink sink, StreamPayload stream) {
        return enqueue(action, params, sink, stream, null);
    }

    private String enqueue(String action, Hashtable params, Sink sink, StreamPayload stream,
            Object explicitToken) {
        return enqueue(action, params, sink, stream, explicitToken, null);
    }

    private String enqueue(String action, Hashtable params, Sink sink, StreamPayload stream,
            Object explicitToken, byte[][] images) {
        Pending p = new Pending();
        p.action = action;
        p.params = params == null ? new Hashtable() : params;
        p.sink = sink;
        p.stream = stream;
        p.images = images;
        p.boundToken = explicitToken != null ? explicitToken
                : (out instanceof BoundSender ? ((BoundSender) out).connectionToken() : null);
        boolean accepted = false;
        synchronized (lock) {
            if (running) {
                seq++;
                if (seq < 0) {
                    seq = 1;
                }
                p.echo = Integer.toString(seq);
                queue.addElement(p);
                lock.notifyAll();
                accepted = true;
            }
        }
        if (!accepted) {
            closeStream(p);
            settle(p, false, "连接已关闭");
            return "";
        }
        return p.echo;
    }

    /** 只有第一个取得结算权的线程能回调；回调在锁外执行。 */
    private void settle(Pending p, boolean ok, String why) {
        if (p == null) {
            return;
        }
        synchronized (lock) {
            if (p.settled) {
                return;
            }
            p.settled = true;
        }
        if (p.sink != null) {
            try {
                p.sink.done(ok, why);
            } catch (Throwable t) {
                // 单条回调失败不能终止发送线程或中断 reset 清理。
                lastError = describe(t);
            }
        }
    }

    /** 关闭尚未交付给传输层/已放弃的流式源;重复调用只关一次 */
    private void closeStream(Pending p) {
        if (p == null || p.stream == null) {
            return;
        }
        synchronized (lock) {
            if (p.streamClosed) {
                return;
            }
            p.streamClosed = true;
        }
        try {
            p.stream.close();
        } catch (Throwable ignored) {
        }
    }

    /** 序列化期间可能已经 reset 或 stop，写入前再次检查归属。 */
    private boolean canSend(Pending p) {
        synchronized (lock) {
            return running && current == p;
        }
    }

    /** 仅发送线程调用。锁只保护队列，编码、I/O、关闭源和回调均在锁外。 */
    private void send(Pending p) {
        try {
            if (p.stream != null || (p.images != null && p.images.length > 0)) {
                if (!(out instanceof StreamSender)) {
                    throw new IOException("传输通道不支持流式发送");
                }
                TextStream text = streamRequest(p);
                if (!canSend(p)) {
                    closeStream(p);
                    return;
                }
                if (p.boundToken != null && out instanceof BoundSender) {
                    ((BoundSender) out).sendTextStreamAt(text, p.boundToken);
                } else {
                    ((StreamSender) out).sendTextStream(text);
                }
            } else {
                String json = Json.stringify(request(p.action, p.params, p.echo));
                if (!canSend(p)) {
                    return;
                }
                if (p.boundToken != null && out instanceof BoundSender) {
                    ((BoundSender) out).sendTextAt(json, p.boundToken);
                } else {
                    out.sendText(json);
                }
            }
        } catch (Throwable t) {
            lastError = describe(t);
            synchronized (lock) {
                if (current == p) {
                    current = null;
                }
            }
            closeStream(p);
            settle(p, false, "发送失败: " + lastError);
            return;
        }
        closeStream(p);
        synchronized (lock) {
            p.images = null;
            p.params = null;
            if (current == p) {
                p.sending = false;
                currentSince = System.currentTimeMillis();
            }
        }
    }

    private static TextStream streamRequest(Pending p) throws IOException {
        if (p.images != null && p.images.length > 0) {
            if (p.params.containsKey("images")) {
                throw new IOException("图片字段重复");
            }
            // 把 images 作为 params 的最后一个成员，正文即使含有流式占位符也无需替换。
            String fields = Json.stringify(p.params);
            String prefix = "{\"action\":" + Json.stringify(p.action)
                    + ",\"echo\":" + Json.stringify(p.echo) + ",\"params\":"
                    + fields.substring(0, fields.length() - 1)
                    + (p.params.size() == 0 ? "" : ",") + "\"images\":[\"base64://";
            return TextStream.forImages(prefix, p.images, "\"]}}");
        }
        String json = Json.stringify(request(p.action, p.params, p.echo));
        int at = json.indexOf(STREAM_MARKER);
        if (at < 0 || json.indexOf(STREAM_MARKER, at + STREAM_MARKER.length()) >= 0) {
            throw new IOException("流式请求占位符缺失或重复");
        }
        return new TextStream(json.substring(0, at), p.stream,
                json.substring(at + STREAM_MARKER.length()));
    }

    /** 调用的兼容入口;WS 响应现在统一物化后在 finish 里交给 Sink。 */
    public String stream(String action, Hashtable params, Sink sink) {
        return call(action, params, sink);
    }

    /** 还在排队的请求数(界面上的"忙"提示用) */
    public int inFlight() {
        synchronized (lock) {
            return (current != null ? 1 : 0) + queue.size();
        }
    }

    // ---------------- 信封 ----------------

    /** 一条 WS 消息的顶层信封:字段表 + 已物化的 data。
     *  必须先核对 echo 才能把 data 交给 Sink;
     *  因此不再在读到 data 的当场流式消费(那时 echo 可能还在后面)。 */
    public static final class Envelope {

        public final Hashtable fields = new Hashtable();
        public Object data = Json.NULL;
        public boolean hasData;
        /** 兼容旧调用;现在恒为 false */
        public boolean dataStreamed;

        public boolean isEvent() {
            return fields.get("post_type") != null;
        }
    }

    /**
     * 读一条消息的顶层对象。data 也先物化:此时 echo 可能还没读到,
     * 不能提前交给当前 Sink;等 finish() 校验 echo 后再消费。
     */
    public Envelope readEnvelope(Json.Reader r) throws IOException {
        // 必须真的消费掉 '{'。之前只 skipWs() 探了一下就往下读键,
        // 结果 parseString 撞上 '{' 直接报错 —— 每条响应都会解析失败。
        r.expect('{');
        Envelope env = new Envelope();
        if (!r.consume('}')) {
            do {
                String k = r.parseString();
                r.expect(':');
                if ("data".equals(k)) {
                    env.data = r.parseValue();
                    env.hasData = true;
                } else {
                    env.fields.put(k, r.parseValue());
                }
            } while (r.consume(','));
            r.expect('}');
        }
        return env;
    }

    /** 旧入口:读信封并当作响应处理(自测用) */
    public void dispatch(Json.Reader r) throws IOException {
        finish(readEnvelope(r));
    }

    /** 收尾:判成败、通知 Sink、放行队列 */
    public void finish(Envelope env) {
        Hashtable fields = env.fields;
        String status = Json.str(fields, "status");
        int retcode = Json.integer(fields, "retcode", 0);
        String msg = Json.str(fields, "msg");
        if (msg.length() == 0) {
            msg = Json.str(fields, "wording");
        }

        Pending p;
        synchronized (lock) {
            p = current;
            if (p == null) {
                return; // 没有在等响应的请求:迟到回执直接丢弃
            }
            String echo = Json.str(fields, "echo");
            // 请求一定带 echo,响应必须原样回传;拿不到的不能当成当前请求的响应。
            // 这里在交付 data 之前校验,所以错 echo 的载荷不会污染当前 Sink。
            if (!p.echo.equals(echo)) {
                return;
            }
            current = null;
            lock.notifyAll();
        }

        boolean ok = "ok".equals(status) || retcode == 0;
        if ("failed".equals(status)) {
            ok = false;
        }
        String why = msg;
        if (!ok) {
            if (why.length() == 0) {
                why = "retcode=" + retcode;
            }
        }
        if (p != null && p.sink != null) {
            if (env.hasData) {
                try {
                    p.sink.consume(Json.reader(Json.stringify(env.data)));
                } catch (Throwable t) {
                    ok = false;
                    why = "响应数据解析失败: " + describe(t);
                }
            }
            settle(p, ok, why);
        }
    }

    /**
     * 连接断了:把排队的和正在等的都判失败,别让它们挂着等到超时。
     * 发送线程继续等待重连后的新请求。
     */
    public void reset(String why) {
        Pending cur;
        Vector rest = new Vector();
        Vector toClose = new Vector();
        synchronized (lock) {
            cur = current;
            current = null;
            if (cur != null && !cur.sending) {
                toClose.addElement(cur);
            }
            for (int i = 0; i < queue.size(); i++) {
                Pending q = (Pending) queue.elementAt(i);
                rest.addElement(q);
                toClose.addElement(q);
            }
            queue.removeAllElements();
            lock.notifyAll();
        }
        for (int i = 0; i < toClose.size(); i++) {
            closeStream((Pending) toClose.elementAt(i));
        }
        settle(cur, false, why);
        for (int i = 0; i < rest.size(); i++) {
            settle((Pending) rest.elementAt(i), false, why);
        }
    }

    /** 停止发送线程与队列,并把在途请求明确判失败 */
    public void stop() {
        synchronized (lock) {
            if (!running) {
                return;
            }
            running = false;
        }
        reset("连接已关闭");
    }

    // ---------------- 串行发送与响应超时 ----------------

    private void startSender() {
        Thread t = new Thread(new Runnable() {
            public void run() {
                while (running) {
                    sendNext();
                }
            }
        });
        t.start();
    }

    private void sendNext() {
        Pending p;
        boolean expired;
        synchronized (lock) {
            while (true) {
                if (!running) {
                    return;
                }
                long waitMs = 0;
                if (current != null) {
                    // 只有 send() 返回后才会走到这里，分片写入时间不计入超时。
                    waitMs = TIMEOUT_MS - (System.currentTimeMillis() - currentSince);
                    if (waitMs <= 0) {
                        p = current;
                        current = null;
                        expired = true;
                        break;
                    }
                } else if (queue.size() > 0) {
                    p = (Pending) queue.elementAt(0);
                    queue.removeElementAt(0);
                    current = p;
                    p.sending = true;
                    expired = false;
                    break;
                }
                try {
                    lock.wait(waitMs);
                } catch (InterruptedException ignored) {
                    // 重新检查 running、当前请求和队列。
                }
            }
        }
        if (expired) {
            lastError = "响应超时: " + p.action;
            settle(p, false, "响应超时");
        } else {
            send(p);
        }
    }

    // ---------------- 常用动作 ----------------

    public String sendPrivate(long userId, Vector message, Sink sink) {
        Hashtable p = params();
        putLong(p, "user_id", userId);
        p.put("message", message);
        return call("send_private_msg", p, sink);
    }

    public String sendPrivateBound(long userId, Vector message, Sink sink, Object token) {
        Hashtable p = params();
        putLong(p, "user_id", userId);
        p.put("message", message);
        return callBound("send_private_msg", p, sink, token);
    }

    public String sendGroup(long groupId, Vector message, Sink sink) {
        Hashtable p = params();
        putLong(p, "group_id", groupId);
        p.put("message", message);
        return call("send_group_msg", p, sink);
    }

    public String sendGroupBound(long groupId, Vector message, Sink sink, Object token) {
        Hashtable p = params();
        putLong(p, "group_id", groupId);
        p.put("message", message);
        return callBound("send_group_msg", p, sink, token);
    }

    public String sendPrivateStream(long userId, Vector message, Sink sink,
            StreamPayload payload) {
        Hashtable p = params();
        putLong(p, "user_id", userId);
        p.put("message", message);
        return callStream("send_private_msg", p, sink, payload);
    }

    public String sendGroupStream(long groupId, Vector message, Sink sink,
            StreamPayload payload) {
        Hashtable p = params();
        putLong(p, "group_id", groupId);
        p.put("message", message);
        return callStream("send_group_msg", p, sink, payload);
    }

    public String deleteMsg(long messageId, Result cb) {
        Hashtable p = params();
        putLong(p, "message_id", messageId);
        return call("delete_msg", p, cb);
    }

    public String getLoginInfo(Result cb) {
        return call("get_login_info", params(), cb);
    }

    public String getStatus(Result cb) {
        return call("get_status", params(), cb);
    }

    public String getVersionInfo(Result cb) {
        return call("get_version_info", params(), cb);
    }

    /** 全量好友:流式,别用 Result */
    public String getFriendList(Sink sink) {
        return stream("get_friend_list", params(), sink);
    }

    public String getGroupList(Sink sink) {
        return stream("get_group_list", params(), sink);
    }

    /** 带分组的好友(非标准接口,需能力探测) */
    public String getFriendsWithCategory(Sink sink) {
        return stream("get_friends_with_category", params(), sink);
    }

    public String getStrangerInfo(long userId, Result cb) {
        Hashtable p = params();
        putLong(p, "user_id", userId);
        putBool(p, "no_cache", true);
        return call("get_stranger_info", p, cb);
    }

    public String getGroupInfo(long groupId, Result cb) {
        Hashtable p = params();
        putLong(p, "group_id", groupId);
        return call("get_group_info", p, cb);
    }

    public String getGroupMemberList(long groupId, Sink sink) {
        Hashtable p = params();
        putLong(p, "group_id", groupId);
        return stream("get_group_member_list", p, sink);
    }

    /** 非标准:群历史消息 */
    public String getGroupMsgHistory(long groupId, long count, Sink sink) {
        Hashtable p = params();
        putLong(p, "group_id", groupId);
        putLong(p, "count", count);
        return stream("get_group_msg_history", p, sink);
    }

    /** 非标准:私聊历史消息 */
    public String getFriendMsgHistory(long userId, long count, Sink sink) {
        Hashtable p = params();
        putLong(p, "user_id", userId);
        putLong(p, "count", count);
        return stream("get_friend_msg_history", p, sink);
    }
}
