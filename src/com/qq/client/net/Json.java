package com.qq.client.net;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Hashtable;
import java.util.Vector;

/**
 * CLDC 1.1 子集的 JSON 解析 / 序列化。
 *
 * 设计约束(J2ME 端,不是服务器端):
 *   - 无泛型、无增强 for、无自动装箱、无 StringBuilder(用 StringBuffer)
 *   - 不用 java.lang.Character / java.lang.Double(CLDC 1.1 不保证),
 *     跳过空白与判断数字一律手写字符比较
 *   - 值类型映射:object -> Hashtable, array -> Vector, string -> String,
 *     整数 -> Long, 小数/指数 -> Json.Num(保留原始文本), true/false -> Boolean,
 *     null -> Json.NULL
 *
 * 为什么要流式:OneBot 的 get_friend_list / get_group_list 没有分页,一次返回全量,
 * 真实账号几百个好友就是几百 KB。整棵树建在堆里会直接撑爆 CLDC 的几百 KB 堆,
 * 所以提供 streamArray():一次只物化一个元素,调用方拿到就写 RMS 然后丢掉。
 *
 * Hashtable 不接受 null 值,JSON 的 null 用 Json.NULL 哨兵代替,
 * 访问器 str()/map()/vec() 把 Json.NULL 当作"没有"处理。
 */
public final class Json {

    private Json() {
    }

    /** JSON null 的哨兵(Hashtable 不能存 null 值) */
    public static final Object NULL = new NullValue();

    public static final class NullValue {

        private NullValue() {
        }

        public String toString() {
            return "null";
        }
    }

    /** 非整数值:保留原始文本,避免依赖 CLDC 不保证的 Double */
    public static final class Num {

        public final String raw;

        public Num(String raw) {
            this.raw = raw;
        }

        public String toString() {
            return raw;
        }

        /** 尽力转成 int,失败返回 def */
        public int intValue(int def) {
            try {
                return Integer.parseInt(raw);
            } catch (Throwable t) {
                return def;
            }
        }
    }

    /** streamArray 的逐元素回调 */
    public interface ArrayVisitor {

        void onElement(Object value) throws IOException;
    }

    // ---------------- 入口 ----------------

    public static Reader reader(InputStream in) {
        return new Reader(in);
    }

    /** 从已物化的 JSON 文本建立 Reader(WS 小响应回放给 Sink 用) */
    public static Reader reader(String text) throws IOException {
        return new Reader(new ByteArrayInputStream(text.getBytes("UTF-8")));
    }

    /** 整棵树解析(仅用于小响应;大数组请用 streamArray) */
    public static Object parse(InputStream in) throws IOException {
        return new Reader(in).parseValue();
    }

    /** 便捷版:从字符串解析,失败返回 NULL */
    public static Object parse(String text) {
        if (text == null) {
            return NULL;
        }
        try {
            return parse(new ByteArrayInputStream(text.getBytes("UTF-8")));
        } catch (Throwable t) {
            return NULL;
        }
    }

    // ---------------- 解析器 ----------------

    public static final class Reader {

        private final InputStream in;
        private final byte[] buf = new byte[1024];
        private int pos;
        private int len;
        private static final int NONE = -2;
        private int pushed = NONE;

        Reader(InputStream in) {
            this.in = in;
        }

        private int raw() throws IOException {
            if (pos >= len) {
                len = in.read(buf, 0, buf.length);
                pos = 0;
                if (len <= 0) {
                    len = 0;
                    return -1;
                }
            }
            return buf[pos++] & 0xFF;
        }

        private int read() throws IOException {
            if (pushed != NONE) {
                int c = pushed;
                pushed = NONE;
                return c;
            }
            return raw();
        }

        private int peek() throws IOException {
            if (pushed == NONE) {
                pushed = raw();
            }
            return pushed;
        }

        /** 跳过空白,返回下一个字节(不消费);-1 表示结束 */
        public int skipWs() throws IOException {
            int c;
            while ((c = peek()) != -1) {
                if (c == ' ' || c == '\t' || c == '\r' || c == '\n') {
                    read();
                } else {
                    return c;
                }
            }
            return -1;
        }

        /** 若下一个非空字符是 ch 则消费并返回 true */
        public boolean consume(char ch) throws IOException {
            if (skipWs() == ch) {
                read();
                return true;
            }
            return false;
        }

        public void expect(char ch) throws IOException {
            if (!consume(ch)) {
                throw new IOException("JSON: 期望 '" + ch + "' 但遇到 " + describe());
            }
        }

        private String describe() throws IOException {
            int c = skipWs();
            if (c == -1) {
                return "<结束>";
            }
            return "'" + (char) c + "'";
        }

        public Object parseValue() throws IOException {
            int c = skipWs();
            if (c == -1) {
                throw new IOException("JSON: 意外结束");
            }
            if (c == '{') {
                return parseObject();
            }
            if (c == '[') {
                return parseArray();
            }
            if (c == '"') {
                return parseString();
            }
            if (c == 't') {
                literal("true");
                return Boolean.TRUE;
            }
            if (c == 'f') {
                literal("false");
                return Boolean.FALSE;
            }
            if (c == 'n') {
                literal("null");
                return NULL;
            }
            return parseNumber();
        }

        private void literal(String word) throws IOException {
            for (int i = 0; i < word.length(); i++) {
                if (read() != word.charAt(i)) {
                    throw new IOException("JSON: 非法字面量,期望 " + word);
                }
            }
        }

        public Hashtable parseObject() throws IOException {
            expect('{');
            Hashtable m = new Hashtable();
            if (consume('}')) {
                return m;
            }
            do {
                String k = parseString();
                expect(':');
                m.put(k, parseValue());
            } while (consume(','));
            expect('}');
            return m;
        }

        public Vector parseArray() throws IOException {
            expect('[');
            Vector a = new Vector();
            if (consume(']')) {
                return a;
            }
            do {
                a.addElement(parseValue());
            } while (consume(','));
            expect(']');
            return a;
        }

        /**
         * 流式消费顶层数组:一次只物化一个元素,回调返回后即可被回收。
         * 这是喂 get_friend_list 这类全量响应给 RMS 的唯一低内存方式。
         */
        public void streamArray(ArrayVisitor visitor) throws IOException {
            expect('[');
            if (consume(']')) {
                return;
            }
            do {
                visitor.onElement(parseValue());
            } while (consume(','));
            expect(']');
        }

        public String parseString() throws IOException {
            expect('"');
            StringBuffer sb = new StringBuffer();
            while (true) {
                int c = read();
                if (c == -1) {
                    throw new IOException("JSON: 字符串未闭合");
                }
                if (c == '"') {
                    return sb.toString();
                }
                if (c != '\\') {
                    appendUtf8(sb, c);
                    continue;
                }
                int e = read();
                if (e == -1) {
                    throw new IOException("JSON: 转义被截断");
                }
                if (e == '"' || e == '\\' || e == '/') {
                    sb.append((char) e);
                } else if (e == 'b') {
                    sb.append('\b');
                } else if (e == 'f') {
                    sb.append('\f');
                } else if (e == 'n') {
                    sb.append('\n');
                } else if (e == 'r') {
                    sb.append('\r');
                } else if (e == 't') {
                    sb.append('\t');
                } else if (e == 'u') {
                    int v = 0;
                    for (int i = 0; i < 4; i++) {
                        v = (v << 4) | hexVal(read());
                    }
                    sb.append((char) v);
                } else {
                    throw new IOException("JSON: 未知转义 \\" + (char) e);
                }
            }
        }

        private int hexVal(int c) throws IOException {
            if (c >= '0' && c <= '9') {
                return c - '0';
            }
            if (c >= 'a' && c <= 'f') {
                return c - 'a' + 10;
            }
            if (c >= 'A' && c <= 'F') {
                return c - 'A' + 10;
            }
            throw new IOException("JSON: \\u 后不是十六进制");
        }

        /** 按需累加 UTF-8 字节,不经 InputStreamReader(避开部分塞班 JVM 的怪癖) */
        private void appendUtf8(StringBuffer sb, int b0) throws IOException {
            if (b0 < 0x80) {
                sb.append((char) b0);
                return;
            }
            int need = (b0 >= 0xF0) ? 3 : ((b0 >= 0xE0) ? 2 : 1);
            int cp = b0 & (0x3F >> need);
            for (int i = 0; i < need; i++) {
                int b = read();
                if (b == -1) {
                    throw new IOException("JSON: UTF-8 被截断");
                }
                cp = (cp << 6) | (b & 0x3F);
            }
            if (cp > 0xFFFF) {
                cp -= 0x10000;
                sb.append((char) (0xD800 + (cp >> 10)));
                sb.append((char) (0xDC00 + (cp & 0x3FF)));
            } else {
                sb.append((char) cp);
            }
        }

        private Object parseNumber() throws IOException {
            StringBuffer sb = new StringBuffer();
            boolean neg = false;
            int c = skipWs();
            if (c == '-') {
                neg = true;
                read();
            }
            boolean fractional = false;
            while (true) {
                c = peek();
                if (c >= '0' && c <= '9') {
                    sb.append((char) read());
                } else if (c == '.' || c == 'e' || c == 'E' || c == '+' || c == '-') {
                    fractional = true;
                    sb.append((char) read());
                } else {
                    break;
                }
            }
            String digits = sb.toString();
            if (digits.length() == 0) {
                throw new IOException("JSON: 非法数字");
            }
            if (fractional) {
                return new Num(neg ? ("-" + digits) : digits);
            }
            String raw = neg ? ("-" + digits) : digits;
            try {
                return new Long(Long.parseLong(raw));
            } catch (NumberFormatException e) {
                // 超出 int64:保留原文,由 lng() 返回默认值,绝不让累加回绕成假编号
                return new Num(raw);
            }
        }
    }

    // ---------------- 访问器 ----------------

    public static Hashtable map(Object o) {
        return (o instanceof Hashtable) ? (Hashtable) o : null;
    }

    public static Vector vec(Object o) {
        return (o instanceof Vector) ? (Vector) o : null;
    }

    public static Object get(Object o, String key) {
        Hashtable m = map(o);
        if (m == null || key == null) {
            return null;
        }
        Object v = m.get(key);
        return (v == NULL || v == null) ? null : v;
    }

    public static Hashtable map(Object o, String key) {
        return map(get(o, key));
    }

    public static Vector vec(Object o, String key) {
        return vec(get(o, key));
    }

    public static String str(Object o, String key) {
        Object v = get(o, key);
        if (v == null) {
            return "";
        }
        if (v instanceof String) {
            return (String) v;
        }
        return v.toString();
    }

    public static long lng(Object o, String key) {
        return lng(get(o, key), 0L);
    }

    public static long lng(Object o, String key, long def) {
        return lng(get(o, key), def);
    }

    public static long lng(Object v, long def) {
        if (v instanceof Long) {
            return ((Long) v).longValue();
        }
        if (v instanceof String) {
            try {
                return Long.parseLong((String) v);
            } catch (Throwable t) {
                return def;
            }
        }
        return def;
    }

    public static int integer(Object o, String key, int def) {
        return (int) lng(o, key, def);
    }

    // ---------------- 序列化 ----------------

    /** 构造动作请求用:{"action":..,"params":{..},"echo":..} */
    public static String stringify(Object v) {
        StringBuffer sb = new StringBuffer();
        write(sb, v);
        return sb.toString();
    }

    private static void write(StringBuffer sb, Object v) {
        if (v == null || v == NULL) {
            sb.append("null");
        } else if (v instanceof String) {
            quote(sb, (String) v);
        } else if (v instanceof Boolean) {
            sb.append(((Boolean) v).booleanValue() ? "true" : "false");
        } else if (v instanceof Long) {
            sb.append(Long.toString(((Long) v).longValue()));
        } else if (v instanceof Integer) {
            sb.append(Integer.toString(((Integer) v).intValue()));
        } else if (v instanceof Num) {
            sb.append(((Num) v).raw);
        } else if (v instanceof Hashtable) {
            Hashtable m = (Hashtable) v;
            sb.append('{');
            boolean first = true;
            java.util.Enumeration keys = m.keys();
            while (keys.hasMoreElements()) {
                String k = (String) keys.nextElement();
                if (!first) {
                    sb.append(',');
                }
                first = false;
                quote(sb, k);
                sb.append(':');
                write(sb, m.get(k));
            }
            sb.append('}');
        } else if (v instanceof Vector) {
            Vector a = (Vector) v;
            sb.append('[');
            for (int i = 0; i < a.size(); i++) {
                if (i > 0) {
                    sb.append(',');
                }
                write(sb, a.elementAt(i));
            }
            sb.append(']');
        } else {
            quote(sb, v.toString());
        }
    }

    private static void quote(StringBuffer sb, String s) {
        sb.append('"');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '"') {
                sb.append("\\\"");
            } else if (c == '\\') {
                sb.append("\\\\");
            } else if (c == '\n') {
                sb.append("\\n");
            } else if (c == '\r') {
                sb.append("\\r");
            } else if (c == '\t') {
                sb.append("\\t");
            } else if (c < 0x20) {
                sb.append("\\u");
                String h = Integer.toHexString(c);
                for (int k = h.length(); k < 4; k++) {
                    sb.append('0');
                }
                sb.append(h);
            } else {
                sb.append(c);
            }
        }
        sb.append('"');
    }
}
