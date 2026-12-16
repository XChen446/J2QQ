package com.qq.client.onebot;

import java.io.IOException;
import java.util.Hashtable;
import java.util.Vector;

import com.qq.client.net.Json;
import com.qq.client.net.Sender;

/**
 * OneBot 11 的 WS 动作通道:请求构造、echo 关联、响应分发。
 *
 * 读取类动作(登录信息/列表/资料/历史)已改走 HttpApi;这里只负责 WS 上的
 * 发送/撤回等动作。下面三条设计决定只针对 WS:
 *
 * 1) 请求串行。WS 是一条双向流,响应和事件混在一起回来;而 JSON 没有
 *    "先读类型再读内容"的便宜路 —— 我们必须在遇到 data 字段的当下就决定
 *    是就地流式消费还是物化,可那时 echo 还没读到。办法只有一个:
 *    同一时刻只允许一条请求在飞,这样"当前请求的 Sink"就是确定的。
 *    (读取类动作走 HTTP 后,大列表不再占住这条队列。)
 *
 * 2) 大响应不进堆。get_friend_list 没有分页,几百好友就是几百 KB。
 *    data 字段把还在 socket 上的 Json.Reader 直接交给 Sink ——
 *    解析一个元素、转成 Friend、丢掉 Hashtable,内存跟"好友数量"成正比,
 *    不跟"响应字节数"成正比。
 *
 * 3) 有超时。串行队列最怕某条响应永远不来(协议端卡死),那样后面所有调用
 *    都会堵住。看门狗到点就把这条判失败并放行下一条。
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
    public String lastError = "";

    private static final class Pending {
        String action;
        Hashtable params;
        Sink sink;
        String echo;
    }

    public Api(Sender out) {
        this.out = out;
        startWatchdog();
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
        Pending p = new Pending();
        p.action = action;
        p.params = params;
        p.sink = sink;
        synchronized (lock) {
            seq++;
            if (seq < 0) {
                seq = 1;
            }
            p.echo = Integer.toString(seq);
        }
        synchronized (queue) {
            queue.addElement(p);
        }
        pump();
        return p.echo;
    }

    /** 发下一条(如果有空位) */
    private void pump() {
        Pending p;
        Hashtable req;
        synchronized (lock) {
            if (current != null) {
                return;
            }
            synchronized (queue) {
                if (queue.size() == 0) {
                    return;
                }
                p = (Pending) queue.elementAt(0);
                queue.removeElementAt(0);
            }
            current = p;
            currentSince = System.currentTimeMillis();
            req = request(p.action, p.params, p.echo);
        }
        try {
            out.sendText(Json.stringify(req));
        } catch (Throwable t) {
            lastError = describe(t);
            synchronized (lock) {
                if (current == p) {
                    current = null;
                }
            }
            if (p.sink != null) {
                p.sink.done(false, "发送失败: " + lastError);
            }
            pump();
        }
    }

    /**
     * 流式调用。名字上的区分只是为了读代码时看清意图(全量列表 / 历史消息);
     * 真正的差别在 Sink 里,不在这里。
     */
    public String stream(String action, Hashtable params, Sink sink) {
        return call(action, params, sink);
    }

    /** 还在排队的请求数(界面上的"忙"提示用) */
    public int inFlight() {
        synchronized (lock) {
            int n = current != null ? 1 : 0;
            synchronized (queue) {
                return n + queue.size();
            }
        }
    }

    // ---------------- 信封 ----------------

    /** 一条 WS 消息的顶层信封:字段表 + 是否已把 data 流式消费掉 */
    public static final class Envelope {

        public final Hashtable fields = new Hashtable();
        public boolean dataStreamed;

        public boolean isEvent() {
            return fields.get("post_type") != null;
        }
    }

    /**
     * 读一条消息的顶层对象。
     *
     * 遇到 data 时,如果当前请求是流式的,就地把它交给那个 Sink;
     * 否则物化。其余字段一律物化(事件载荷都很小)。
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
                    Sink s = null;
                    synchronized (lock) {
                        if (current != null) {
                            s = current.sink;
                        }
                    }
                    if (s != null) {
                        s.consume(r);
                        env.dataStreamed = true;
                    } else {
                        env.fields.put(k, r.parseValue());
                    }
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
            if (p != null) {
                String echo = Json.str(fields, "echo");
                if (echo.length() > 0 && !echo.equals(p.echo)) {
                    // 超时后迟到的旧回执:不能确认到当前请求上,保持 current 等真正响应。
                    return;
                }
            }
            current = null;
        }

        boolean ok = "ok".equals(status) || retcode == 0;
        if ("failed".equals(status)) {
            ok = false;
        }
        if (p != null && p.sink != null) {
            if (ok) {
                p.sink.done(true, "");
            } else {
                String why = msg;
                if (why.length() == 0) {
                    why = "retcode=" + retcode;
                }
                p.sink.done(false, why);
            }
        }
        pump();
    }

    /**
     * 连接断了:把排队的和正在等的都判失败,别让它们挂着等到超时。
     * 看门狗继续跑 —— 这条连接之后还会重连。
     */
    public void reset(String why) {
        Pending cur;
        Vector rest = new Vector();
        synchronized (lock) {
            cur = current;
            current = null;
        }
        synchronized (queue) {
            for (int i = 0; i < queue.size(); i++) {
                rest.addElement(queue.elementAt(i));
            }
            queue.removeAllElements();
        }
        if (cur != null && cur.sink != null) {
            cur.sink.done(false, why);
        }
        for (int i = 0; i < rest.size(); i++) {
            Pending p = (Pending) rest.elementAt(i);
            if (p.sink != null) {
                p.sink.done(false, why);
            }
        }
    }

    /** 停止看门狗与队列 */
    public void stop() {
        running = false;
        synchronized (lock) {
            current = null;
        }
        synchronized (queue) {
            queue.removeAllElements();
        }
    }

    // ---------------- 看门狗 ----------------

    private void startWatchdog() {
        Thread t = new Thread(new Runnable() {
            public void run() {
                while (running) {
                    try {
                        Thread.sleep(2000);
                    } catch (InterruptedException e) {
                        return;
                    }
                    Pending timedOut = null;
                    synchronized (lock) {
                        if (current != null
                                && System.currentTimeMillis() - currentSince > TIMEOUT_MS) {
                            timedOut = current;
                            current = null;
                        }
                    }
                    if (timedOut != null) {
                        lastError = "响应超时: " + timedOut.action;
                        if (timedOut.sink != null) {
                            timedOut.sink.done(false, "响应超时");
                        }
                        pump();
                    }
                }
            }
        });
        t.start();
    }

    // ---------------- 常用动作 ----------------

    public String sendPrivate(long userId, Vector message, Sink sink) {
        Hashtable p = params();
        putLong(p, "user_id", userId);
        p.put("message", message);
        return call("send_private_msg", p, sink);
    }

    public String sendGroup(long groupId, Vector message, Sink sink) {
        Hashtable p = params();
        putLong(p, "group_id", groupId);
        p.put("message", message);
        return call("send_group_msg", p, sink);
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
