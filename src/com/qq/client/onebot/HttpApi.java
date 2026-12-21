package com.qq.client.onebot;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Hashtable;
import java.util.Vector;

import javax.microedition.io.Connector;
import javax.microedition.io.SocketConnection;

import com.qq.client.net.Json;
import com.qq.client.tls.TlsConnection;

/**
 * OneBot 11 的 HTTP API 传输:只负责"低频、一问一答"的读取类动作
 * (get_login_info / 列表 / 资料 / 历史),WS 继续负责事件和发送。
 *
 * 为什么单独一条连接:
 *   - WS 的一条流里响应和事件混在一起,所有请求只能串行(见 Api 的注释);
 *     列表类请求一旦很大,后面的发送就得排队。HTTP 一问一答,响应天然对应请求,
 *     大列表也不再占用 WS。
 *   - HTTP/1.1 keep-alive + 自带 TLS,低频调用不需要每次重开 TLS 握手。
 *
 * 地址从 ws:// 或 wss:// 推导:
 *   ws://host:3001/onebot  ->  http://host:3001/onebot/<action>
 *   wss://host/            ->  https://host/<action>
 * 请求体是动作参数对象,响应按 OneBot 11 的 {status,retcode,data} 解析;
 * data 仍然交给 Sink 流式消费,不整棵进堆。
 */
public final class HttpApi {

    private static final int TIMEOUT_MS = 20000;

    /** 403/429/5xx 的退避:3s、5s、10s,三次重试用完就失败 */
    private static final int[] RETRY_DELAYS = { 3000, 5000, 10000 };

    private static final String USER_AGENT = "J2QQ/2.0 (J2ME; CLDC-1.1)";

    /** 单个 HTTP 响应体的硬上限，避免异常大的 data 把 J2ME 堆打穿 */
    private static final int MAX_RESPONSE_BYTES = 1024 * 1024;

    /** 第 retry 次重试前要等多久;-1 表示不再重试 */
    public static int retryDelayMs(int retry) {
        if (retry < 0 || retry >= RETRY_DELAYS.length) {
            return -1;
        }
        return RETRY_DELAYS[retry];
    }

    /**
     * 限流/网关错误值得重试;403 也重试 —— Cloudflare 边缘偶发 1034/挑战,
     * 换一个边缘节点可能就过了。鉴权/参数/不支持等 4xx 重试没有意义。
     */
    public static boolean isRetryableStatus(int code) {
        return code == 403 || code == 408 || code == 425 || code == 429
                || (code >= 500 && code <= 599);
    }

    /** 连接(明文或 TLS 包装后的流) */
    private static final class Conn {

        final SocketConnection sc;
        final InputStream in;
        final OutputStream out;

        Conn(SocketConnection sc, InputStream in, OutputStream out) {
            this.sc = sc;
            this.in = in;
            this.out = out;
        }

        void close() {
            try {
                sc.close();
            } catch (Throwable ignored) {
            }
        }
    }

    private static final class Job {

        String action;
        Hashtable params;
        Api.Sink sink;
        boolean delivered;
    }

    private static final class HttpException extends IOException {

        final int status;
        final boolean retryable;

        HttpException(int status, String message, boolean retryable) {
            super(message);
            this.status = status;
            this.retryable = retryable;
        }
    }

    /** 保证 done 只回调一次(HTTP 失败重试时尤其重要);连接停止后不再回调到 Session。 */
    private final class JobSink implements Api.Sink {

        private final Job job;
        private boolean consumed;

        JobSink(Job job) {
            this.job = job;
        }

        public void consume(Json.Reader r) throws IOException {
            if (!running) {
                throw new IOException("HTTP 已停止");
            }
            consumed = true;
            if (job.sink != null) {
                job.sink.consume(r);
            }
        }

        public void done(boolean ok, String message) {
            if (!running) {
                return;
            }
            HttpApi.done(job, ok, message);
        }
    }

    private final String host;
    private final int port;
    private final boolean tls;
    private final String basePath;
    private final String token;

    private final Vector queue = new Vector();
    private volatile boolean running = true;
    private Thread worker;
    private Thread watchdog;
    private volatile Conn conn;
    private volatile SocketConnection rawConn;
    private Job current;
    private long currentSince;
    private volatile boolean timedOut;

    /** 诊断:最后一次异常 */
    public String lastError = "";

    private HttpApi(String host, int port, boolean tls, String basePath, String token) {
        this.host = host;
        this.port = port;
        this.tls = tls;
        this.basePath = basePath == null ? "" : basePath;
        this.token = token == null ? "" : token;
        start();
    }

    /**
     * 从协议端的 ws/wss 地址推导 HTTP 端点。
     * 路径前缀沿用 WS 地址里的路径(反向代理常把两者挂同一个前缀下)。
     */
    public static HttpApi fromUpstream(String url, String token) throws IOException {
        if (url == null) {
            throw new IOException("上游地址为空");
        }
        String u = url.trim();
        if (u.length() == 0) {
            throw new IOException("上游地址为空");
        }
        String lower = u.toLowerCase();
        boolean secure = false;
        if (lower.startsWith("wss://")) {
            secure = true;
            u = u.substring(6);
        } else if (lower.startsWith("https://")) {
            secure = true;
            u = u.substring(8);
        } else if (lower.startsWith("ws://")) {
            u = u.substring(5);
        } else if (lower.startsWith("http://")) {
            u = u.substring(7);
        } else if (u.indexOf("://") > 0) {
            throw new IOException("只支持 ws:// / wss:// / http:// / https:// 地址");
        }
        String path = "";
        int slash = u.indexOf('/');
        if (slash >= 0) {
            path = u.substring(slash);
            u = u.substring(0, slash);
        }
        if (path.endsWith("/")) {
            path = path.substring(0, path.length() - 1);
        }
        String hostPart = u;
        int portPart = secure ? 443 : 80;
        int colon = u.indexOf(':');
        if (colon >= 0) {
            hostPart = u.substring(0, colon);
            try {
                portPart = Integer.parseInt(u.substring(colon + 1));
            } catch (NumberFormatException e) {
                throw new IOException("端口不是数字");
            }
        }
        if (hostPart.length() == 0) {
            throw new IOException("上游地址没有 host");
        }
        return new HttpApi(hostPart, portPart, secure, path, token);
    }

    // ---------------- 生命周期 ----------------

    private void start() {
        worker = new Thread(new Runnable() {
            public void run() {
                loop();
            }
        });
        worker.start();
        watchdog = new Thread(new Runnable() {
            public void run() {
                watch();
            }
        });
        watchdog.start();
    }

    public void stop() {
        running = false;
        Job inFlight;
        synchronized (this) {
            inFlight = current;
            current = null;
        }
        synchronized (queue) {
            queue.notifyAll();
        }
        closeConn();
        Vector rest = new Vector();
        synchronized (queue) {
            for (int i = 0; i < queue.size(); i++) {
                rest.addElement(queue.elementAt(i));
            }
            queue.removeAllElements();
        }
        // 在途任务也要结算:旧实现只回队列任务,暂停/重连后页面上的
        // loadingOlder / favoritesLoading 可能永远为真。
        if (inFlight != null) {
            done(inFlight, false, "HTTP 已停止");
        }
        for (int i = 0; i < rest.size(); i++) {
            Job j = (Job) rest.elementAt(i);
            done(j, false, "HTTP 已停止");
        }
    }

    /** 还在队列里的请求数 */
    public int inFlight() {
        synchronized (queue) {
            return queue.size() + (current == null ? 0 : 1);
        }
    }

    // ---------------- 调用 ----------------

    public String call(String action, Hashtable params, Api.Sink sink) {
        if (!running) {
            if (sink != null) {
                sink.done(false, "HTTP 已停止");
            }
            return null;
        }
        Job j = new Job();
        j.action = action;
        j.params = params;
        j.sink = sink;
        synchronized (queue) {
            queue.addElement(j);
            queue.notifyAll();
        }
        return null;
    }

    public String call(String action, Hashtable params, Api.Result cb) {
        return call(action, params, cb == null ? null : Api.collect(cb));
    }

    public String getLoginInfo(Api.Result cb) {
        return call("get_login_info", Api.params(), cb);
    }

    public String getStatus(Api.Result cb) {
        return call("get_status", Api.params(), cb);
    }

    public String getVersionInfo(Api.Result cb) {
        return call("get_version_info", Api.params(), cb);
    }

    public String getFriendList(Api.Sink sink) {
        return call("get_friend_list", Api.params(), sink);
    }

    public String getGroupList(Api.Sink sink) {
        return call("get_group_list", Api.params(), sink);
    }

    public String getFriendsWithCategory(Api.Sink sink) {
        return call("get_friends_with_category", Api.params(), sink);
    }

    public String getStrangerInfo(long userId, Api.Result cb) {
        Hashtable p = Api.params();
        Api.putLong(p, "user_id", userId);
        Api.putBool(p, "no_cache", true);
        return call("get_stranger_info", p, cb);
    }

    public String getGroupInfo(long groupId, Api.Result cb) {
        Hashtable p = Api.params();
        Api.putLong(p, "group_id", groupId);
        return call("get_group_info", p, cb);
    }

    /** 群成员列表:标准只读动作,响应可能很大,必须用 Sink 流式消费。 */
    public static Hashtable getGroupMemberListParams(long groupId) {
        Hashtable p = Api.params();
        Api.putLong(p, "group_id", groupId);
        return p;
    }

    public String getGroupMemberList(long groupId, Api.Sink sink) {
        return call("get_group_member_list", getGroupMemberListParams(groupId), sink);
    }

    /** 群成员详情:标准 OneBot 11 动作;群名片/头衔/角色/群等级在 data 里。 */
    public static Hashtable getGroupMemberInfoParams(long groupId, long userId) {
        Hashtable p = Api.params();
        Api.putLong(p, "group_id", groupId);
        Api.putLong(p, "user_id", userId);
        Api.putBool(p, "no_cache", true);
        return p;
    }

    public String getGroupMemberInfo(long groupId, long userId, Api.Result cb) {
        return call("get_group_member_info",
                getGroupMemberInfoParams(groupId, userId), cb);
    }

    /** 群文件统计:扩展动作;失败就当作没有这个数据,不拿假数字顶上。 */
    public static Hashtable getGroupFileSystemInfoParams(long groupId) {
        Hashtable p = Api.params();
        Api.putLong(p, "group_id", groupId);
        return p;
    }

    public String getGroupFileSystemInfo(long groupId, Api.Result cb) {
        return call("get_group_file_system_info",
                getGroupFileSystemInfoParams(groupId), cb);
    }

    /** 名片赞:扩展动作;资料页只读展示计数,不尝试点赞。 */
    public static Hashtable getProfileLikeParams(long userId) {
        Hashtable p = Api.params();
        Api.putLong(p, "user_id", userId);
        return p;
    }

    public String getProfileLike(long userId, Api.Result cb) {
        return call("get_profile_like", getProfileLikeParams(userId), cb);
    }

    /** get_msg:标准只读动作;rawSegments 缺失时按 message_id 取完整消息。 */
    public static Hashtable getMsgParams(String messageId) {
        Hashtable p = Api.params();
        putMessageId(p, messageId);
        return p;
    }

    public String getMsg(String messageId, Api.Result cb) {
        return call("get_msg", getMsgParams(messageId), cb);
    }

    /** get_forward_msg:读取合并转发节点里的消息内容(P2)。 */
    public static Hashtable getForwardMsgParams(String forwardId) {
        Hashtable p = Api.params();
        p.put("id", forwardId == null ? "" : forwardId);
        return p;
    }

    public String getForwardMsg(String forwardId, Api.Result cb) {
        return call("get_forward_msg", getForwardMsgParams(forwardId), cb);
    }

    /**
     * get_record:仅 SnowLuma/NapCat 等协议端扩展;out_format 存在时协议端把
     * SILK 原始语音转码并返回 base64。标准 OneBot 不支持时调用方退回直链。
     */
    public static Hashtable getRecordParams(String file, String outFormat) {
        Hashtable p = Api.params();
        p.put("file", file == null ? "" : file);
        if (outFormat != null && outFormat.length() > 0) {
            p.put("out_format", outFormat);
        }
        return p;
    }

    public String getRecord(String file, String outFormat, Api.Result cb) {
        return call("get_record", getRecordParams(file, outFormat), cb);
    }

    private static void putMessageId(Hashtable p, String messageId) {
        if (messageId == null || messageId.length() == 0) {
            return;
        }
        try {
            Api.putLong(p, "message_id", Long.parseLong(messageId));
        } catch (NumberFormatException e) {
            p.put("message_id", messageId);
        }
    }

    public String getGroupMsgHistory(long groupId, long count, Api.Sink sink) {
        return getGroupMsgHistory(groupId, count, null, sink);
    }

    public String getGroupMsgHistory(long groupId, long count, String beforeId, Api.Sink sink) {
        return getGroupMsgHistory(groupId, count, beforeId, 0L, sink);
    }

    /**
     * 同时带 message_id 和 message_seq:不同协议端认的游标不一样,
     * 两个都给能让它对上哪个用哪个。
     */
    public String getGroupMsgHistory(long groupId, long count, String beforeId,
                                     long beforeSeq, Api.Sink sink) {
        Hashtable p = Api.params();
        Api.putLong(p, "group_id", groupId);
        Api.putLong(p, "count", count);
        putMessageId(p, beforeId);
        if (beforeSeq > 0) {
            Api.putLong(p, "message_seq", beforeSeq);
        }
        return call("get_group_msg_history", p, sink);
    }

    public String getFriendMsgHistory(long userId, long count, Api.Sink sink) {
        return getFriendMsgHistory(userId, count, null, sink);
    }

    public String getFriendMsgHistory(long userId, long count, String beforeId, Api.Sink sink) {
        return getFriendMsgHistory(userId, count, beforeId, 0L, sink);
    }

    public String getFriendMsgHistory(long userId, long count, String beforeId,
                                      long beforeSeq, Api.Sink sink) {
        Hashtable p = Api.params();
        Api.putLong(p, "user_id", userId);
        Api.putLong(p, "count", count);
        putMessageId(p, beforeId);
        if (beforeSeq > 0) {
            Api.putLong(p, "message_seq", beforeSeq);
        }
        return call("get_friend_msg_history", p, sink);
    }

    /** 非标准扩展:最近联系人,只用于冷启动近似,失败忽略 */
    public String getRecentContact(int count, Api.Sink sink) {
        Hashtable p = Api.params();
        Api.putLong(p, "count", count);
        return call("get_recent_contact", p, sink);
    }

    /** 非标准扩展:账号收藏的表情(NapCat/LLOneBot 系),返回图片 URL 列表 */
    public String fetchCustomFace(int count, Api.Sink sink) {
        Hashtable p = Api.params();
        Api.putLong(p, "count", count);
        return call("fetch_custom_face", p, sink);
    }

    // ---------------- 工作线程 ----------------

    private void loop() {
        while (running) {
            Job j;
            synchronized (queue) {
                while (running && queue.size() == 0) {
                    try {
                        queue.wait();
                    } catch (InterruptedException e) {
                        return;
                    }
                }
                if (!running) {
                    return;
                }
                j = (Job) queue.elementAt(0);
                queue.removeElementAt(0);
            }
            execute(j);
        }
    }

    private void execute(Job job) {
        JobSink js = new JobSink(job);
        String body = Json.stringify(job.params == null ? new Hashtable() : job.params);
        int httpRetry = 0;
        boolean ioRetried = false;
        while (true) {
            timedOut = false;
            synchronized (this) {
                current = job;
                currentSince = System.currentTimeMillis();
            }
            try {
                ensureConn();
                boolean keep = exchangeRaw(conn.in, conn.out, host, port, basePath,
                        job.action, body, token, js);
                if (!keep) {
                    closeConn();
                }
                finish(job);
                return;
            } catch (HttpException he) {
                closeConn();
                int delay = he.retryable ? retryDelayMs(httpRetry) : -1;
                if (running && !timedOut && delay >= 0 && !js.consumed) {
                    httpRetry++;
                    if (!sleepBackoff(delay)) {
                        js.done(false, "HTTP 已停止");
                        finish(job);
                        return;
                    }
                    continue;
                }
                lastError = he.getMessage();
                js.done(false, lastError);
                finish(job);
                return;
            } catch (Throwable t) {
                closeConn();
                if (running && !timedOut && !ioRetried && !js.consumed) {
                    ioRetried = true;
                    continue;
                }
                lastError = Api.describe(t);
                js.done(false, timedOut ? "响应超时" : ("HTTP 请求失败: " + lastError));
                finish(job);
                return;
            }
        }
    }

    /** 退避等待;stop() 最多 250ms 后就能退出 */
    private boolean sleepBackoff(int ms) {
        long end = System.currentTimeMillis() + ms;
        while (running) {
            long left = end - System.currentTimeMillis();
            if (left <= 0) {
                return true;
            }
            try {
                Thread.sleep(Math.min(250, left));
            } catch (InterruptedException e) {
                return false;
            }
        }
        return false;
    }

    private void finish(Job job) {
        synchronized (this) {
            if (current == job) {
                current = null;
            }
        }
    }

    private static void done(Job job, boolean ok, String message) {
        synchronized (job) {
            if (job.delivered) {
                return;
            }
            job.delivered = true;
        }
        if (job.sink != null) {
            job.sink.done(ok, message);
        }
    }

    private void watch() {
        while (running) {
            try {
                Thread.sleep(2000);
            } catch (InterruptedException e) {
                return;
            }
            boolean kill = false;
            synchronized (this) {
                if (current != null && !current.delivered
                        && (conn != null || rawConn != null)
                        && System.currentTimeMillis() - currentSince > TIMEOUT_MS) {
                    timedOut = true;
                    kill = true;
                }
            }
            if (kill) {
                closeConn();
            }
        }
    }

    private void ensureConn() throws IOException {
        if (conn != null) {
            return;
        }
        SocketConnection sc = null;
        try {
            sc = (SocketConnection) Connector.open("socket://" + host + ":" + port);
            rawConn = sc;
            try {
                sc.setSocketOption(SocketConnection.DELAY, 0);
            } catch (Throwable ignored) {
            }
            InputStream in = sc.openInputStream();
            OutputStream out = sc.openOutputStream();
            if (tls) {
                TlsConnection tc = new TlsConnection(in, out, host);
                tc.handshake();
                in = tc.inputStream();
                out = tc.outputStream();
            }
            synchronized (this) {
                conn = new Conn(sc, in, out);
            }
            rawConn = null;
        } catch (Throwable t) {
            rawConn = null;
            if (sc != null) {
                try {
                    sc.close();
                } catch (Throwable ignored) {
                }
            }
            throw new IOException("HTTP 连接失败: " + Api.describe(t));
        }
    }

    /**
     * 看门狗会在 worker 阻塞于 TCP/TLS 读时调用这里。不能让它等 worker 的锁，
     * 所以连接对象在握手前后都要能被外部关掉(rawConn)。
     */
    private void closeConn() {
        Conn c;
        SocketConnection raw;
        synchronized (this) {
            c = conn;
            conn = null;
            raw = rawConn;
            rawConn = null;
        }
        if (c != null) {
            c.close();
        }
        if (raw != null) {
            try {
                raw.close();
            } catch (Throwable ignored) {
            }
        }
    }

    // ---------------- HTTP/1.1(纯逻辑,桌面自测用) ----------------

    /**
     * 在裸流上发一条 OneBot HTTP 动作并解析响应。
     *
     * @return true 表示连接可以继续复用(keep-alive);false 表示调用方应关闭
     */
    public static boolean exchange(InputStream in, OutputStream out,
                                   String host, int port, String basePath,
                                   String action, String body, String token,
                                   Api.Sink sink) throws IOException {
        try {
            return exchangeRaw(in, out, host, port, basePath, action, body, token, sink);
        } catch (HttpException he) {
            if (sink != null) {
                sink.done(false, he.getMessage());
            }
            return false;
        }
    }

    /** 单次请求;非 200 抛 HttpException 交给工作线程决定是否重试 */
    static boolean exchangeRaw(InputStream in, OutputStream out,
                               String host, int port, String basePath,
                               String action, String body, String token,
                               Api.Sink sink) throws IOException {
        byte[] payload = body == null ? new byte[0] : body.getBytes("UTF-8");
        String path = (basePath == null || basePath.length() == 0)
                ? ("/" + action) : (basePath + "/" + action);
        StringBuffer req = new StringBuffer(256);
        req.append("POST ").append(path).append(" HTTP/1.1\r\n");
        req.append("Host: ").append(host);
        if (port != 80 && port != 443) {
            req.append(':').append(port);
        }
        req.append("\r\n");
        req.append("User-Agent: ").append(USER_AGENT).append("\r\n");
        req.append("Accept: application/json\r\n");
        req.append("Content-Type: application/json\r\n");
        if (token != null && token.length() > 0) {
            req.append("Authorization: Bearer ").append(token).append("\r\n");
        }
        req.append("Connection: keep-alive\r\n");
        req.append("Content-Length: ").append(payload.length).append("\r\n");
        req.append("\r\n");
        out.write(req.toString().getBytes("UTF-8"));
        out.write(payload, 0, payload.length);
        out.flush();

        String statusLine = readLine(in);
        if (statusLine == null) {
            throw new IOException("HTTP 无响应");
        }
        int code = statusCode(statusLine);
        boolean http11 = statusLine.startsWith("HTTP/1.1");

        Hashtable headers = new Hashtable();
        while (true) {
            String line = readLine(in);
            if (line == null) {
                throw new IOException("HTTP 头被截断");
            }
            if (line.length() == 0) {
                break;
            }
            int c = line.indexOf(':');
            if (c > 0) {
                headers.put(line.substring(0, c).trim().toLowerCase(),
                        line.substring(c + 1).trim());
            }
        }

        String te = (String) headers.get("transfer-encoding");
        boolean chunked = te != null && te.toLowerCase().indexOf("chunked") >= 0;
        int contentLength = -1;
        String cl = (String) headers.get("content-length");
        if (cl != null) {
            try {
                contentLength = Integer.parseInt(cl.trim());
            } catch (NumberFormatException e) {
                contentLength = -1;
            }
        }
        boolean closeHeader = "close".equalsIgnoreCase((String) headers.get("connection"));
        boolean framed = chunked || contentLength >= 0;

        InputStream bodyIn;
        if (chunked) {
            bodyIn = new ChunkedInput(in);
        } else if (contentLength >= 0) {
            bodyIn = new FixedInput(in, contentLength);
        } else {
            bodyIn = in;
        }
        if (contentLength > MAX_RESPONSE_BYTES) {
            throw new HttpException(code, "HTTP 响应体超过 " + MAX_RESPONSE_BYTES + " 字节", false);
        }
        bodyIn = new LimitedInput(bodyIn, MAX_RESPONSE_BYTES);

        if (code != 200) {
            String snippet = readSnippet(bodyIn, 256);
            String msg = "HTTP " + code;
            if (snippet.length() > 0) {
                msg = msg + ": " + snippet;
            }
            throw new HttpException(code, msg, isRetryableStatus(code));
        }

        Hashtable fields = new Hashtable();
        Json.Reader r = Json.reader(bodyIn);
        r.expect('{');
        if (!r.consume('}')) {
            do {
                String k = r.parseString();
                r.expect(':');
                if ("data".equals(k) && sink != null) {
                    sink.consume(r);
                } else {
                    fields.put(k, r.parseValue());
                }
            } while (r.consume(','));
            r.expect('}');
        }

        boolean drained = drain(bodyIn);
        if (!drained) {
            throw new HttpException(200, "HTTP 响应体读取失败或超过上限", false);
        }

        String status = Json.str(fields, "status");
        int retcode = Json.integer(fields, "retcode", 0);
        String msg = Json.str(fields, "msg");
        if (msg.length() == 0) {
            msg = Json.str(fields, "wording");
        }
        boolean ok = "ok".equals(status) || retcode == 0;
        if ("failed".equals(status)) {
            ok = false;
        }
        if (sink != null) {
            if (ok) {
                sink.done(true, "");
            } else {
                sink.done(false, msg.length() > 0 ? msg : ("retcode=" + retcode));
            }
        }
        return http11 && framed && !closeHeader && drained;
    }

    private static int statusCode(String line) {
        int sp = line.indexOf(' ');
        if (sp < 0) {
            return -1;
        }
        int sp2 = line.indexOf(' ', sp + 1);
        String code = sp2 < 0 ? line.substring(sp + 1) : line.substring(sp + 1, sp2);
        try {
            return Integer.parseInt(code.trim());
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    private static String readSnippet(InputStream in, int max) {
        StringBuffer sb = new StringBuffer();
        byte[] buf = new byte[64];
        int total = 0;
        try {
            while (total < max) {
                int n = in.read(buf, 0, Math.min(buf.length, max - total));
                if (n < 0) {
                    break;
                }
                for (int i = 0; i < n; i++) {
                    sb.append((char) (buf[i] & 0xFF));
                }
                total += n;
            }
        } catch (IOException ignored) {
        }
        return sb.toString();
    }

    private static boolean drain(InputStream in) {
        byte[] buf = new byte[256];
        try {
            while (in.read(buf) >= 0) {
                // 丢弃剩余的响应体,保持 keep-alive 连接干净
            }
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    private static String readLine(InputStream in) throws IOException {
        StringBuffer sb = new StringBuffer(64);
        while (true) {
            int c = in.read();
            if (c < 0) {
                return sb.length() == 0 ? null : sb.toString();
            }
            if (c == '\n') {
                int n = sb.length();
                if (n > 0 && sb.charAt(n - 1) == '\r') {
                    sb.setLength(n - 1);
                }
                return sb.toString();
            }
            sb.append((char) c);
            if (sb.length() > 4096) {
                throw new IOException("HTTP 行过长");
            }
        }
    }

    // ---------------- 定长 / chunked 响应体 ----------------

    private static final class LimitedInput extends InputStream {

        private final InputStream in;
        private int left;

        LimitedInput(InputStream in, int max) {
            this.in = in;
            this.left = max;
        }

        public int read() throws IOException {
            if (left <= 0) {
                if (in.read() < 0) {
                    return -1;
                }
                throw new IOException("HTTP 响应体超过 " + MAX_RESPONSE_BYTES + " 字节");
            }
            int b = in.read();
            if (b >= 0) {
                left--;
            }
            return b;
        }

        public int read(byte[] b, int off, int len) throws IOException {
            if (left <= 0) {
                if (in.read() < 0) {
                    return -1;
                }
                throw new IOException("HTTP 响应体超过 " + MAX_RESPONSE_BYTES + " 字节");
            }
            int n = in.read(b, off, Math.min(len, left));
            if (n > 0) {
                left -= n;
            }
            return n;
        }
    }

    private static final class FixedInput extends InputStream {

        private final InputStream in;
        private int left;

        FixedInput(InputStream in, int len) {
            this.in = in;
            this.left = len;
        }

        public int read() throws IOException {
            if (left <= 0) {
                return -1;
            }
            int b = in.read();
            if (b < 0) {
                throw new IOException("HTTP 响应体被截断");
            }
            left--;
            return b;
        }

        public int read(byte[] b, int off, int len) throws IOException {
            if (len == 0) {
                return 0;
            }
            if (left <= 0) {
                return -1;
            }
            int n = in.read(b, off, Math.min(len, left));
            if (n < 0) {
                throw new IOException("HTTP 响应体被截断");
            }
            left -= n;
            return n;
        }
    }

    private static final class ChunkedInput extends InputStream {

        private final InputStream in;
        private int remaining;
        private boolean eof;
        private boolean needCrlf;

        ChunkedInput(InputStream in) {
            this.in = in;
        }

        public int read() throws IOException {
            if (!ensureChunk()) {
                return -1;
            }
            int b = in.read();
            if (b < 0) {
                throw new IOException("chunked 响应被截断");
            }
            remaining--;
            if (remaining == 0) {
                needCrlf = true;
            }
            return b;
        }

        public int read(byte[] b, int off, int len) throws IOException {
            if (len == 0) {
                return 0;
            }
            if (!ensureChunk()) {
                return -1;
            }
            int n = in.read(b, off, Math.min(len, remaining));
            if (n < 0) {
                throw new IOException("chunked 响应被截断");
            }
            remaining -= n;
            if (remaining == 0) {
                needCrlf = true;
            }
            return n;
        }

        private boolean ensureChunk() throws IOException {
            if (eof) {
                return false;
            }
            if (remaining > 0) {
                return true;
            }
            if (needCrlf) {
                consumeCrlf();
                needCrlf = false;
            }
            String line = readLine(in);
            if (line == null) {
                throw new IOException("chunked 缺少块长度");
            }
            int semi = line.indexOf(';');
            if (semi >= 0) {
                line = line.substring(0, semi);
            }
            line = line.trim();
            if (line.length() == 0) {
                throw new IOException("chunked 块长度为空");
            }
            int size = 0;
            for (int i = 0; i < line.length(); i++) {
                int d = hex(line.charAt(i));
                if (d < 0) {
                    throw new IOException("chunked 块长度非法: " + line);
                }
                size = (size << 4) | d;
            }
            if (size == 0) {
                while (true) {
                    String t = readLine(in);
                    if (t == null || t.length() == 0) {
                        break;
                    }
                }
                eof = true;
                return false;
            }
            remaining = size;
            return true;
        }

        private void consumeCrlf() throws IOException {
            int a = in.read();
            if (a < 0) {
                throw new IOException("chunked 缺少 CRLF");
            }
            if (a == '\r') {
                int b = in.read();
                if (b != '\n') {
                    throw new IOException("chunked CRLF 非法");
                }
            } else if (a != '\n') {
                throw new IOException("chunked CRLF 非法");
            }
        }

        private static int hex(char c) {
            if (c >= '0' && c <= '9') {
                return c - '0';
            }
            if (c >= 'a' && c <= 'f') {
                return c - 'a' + 10;
            }
            if (c >= 'A' && c <= 'F') {
                return c - 'A' + 10;
            }
            return -1;
        }
    }
}
