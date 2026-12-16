package com.qq.client.model;

import java.util.Vector;

/**
 * 会话主体:私聊好友或群。
 *
 * 一个类同时表示好友与群,是因为 UI 里"会话"这个概念对两者是同构的
 * (标题、头像、未读数、消息列表),旧的私有协议就是这么做的,保留这个形状
 * 可以让 Tabs / ChatScreen 的绘制逻辑几乎不用改。
 *
 * 关键点:key() 才是会话的唯一标识。QQ 昵称会重名、会被改,user_id / group_id 不会。
 * 界面上显示 name(),进 API 的参数用 id。
 */
public class Friend {

    public static final int KIND_PRIVATE = 0;
    public static final int KIND_GROUP = 1;

    /** user_id(私聊)或 group_id(群) */
    public long id;
    public int kind;
    /** 显示名:好友取 remark 优先,群取 group_name */
    public String name;
    /** 好友备注(原始) */
    public String remark;
    public int unread;
    /** Presence.* */
    public int status = Presence.UNKNOWN;
    /** 好友分组名;协议端不支持 get_friends_with_category 时为空 */
    public String category;

    public Friend(long id, int kind, String name) {
        this.id = id;
        this.kind = kind;
        this.name = name == null ? "" : name;
    }

    /** 会话唯一键:"u123" / "g456" */
    public String key() {
        return key(id, kind);
    }

    public static String key(long id, int kind) {
        return (kind == KIND_GROUP ? "g" : "u") + id;
    }

    public static long idOf(String key) {
        if (key == null || key.length() < 2) {
            return 0L;
        }
        try {
            return Long.parseLong(key.substring(1));
        } catch (NumberFormatException e) {
            return 0L;
        }
    }

    public static int kindOf(String key) {
        if (key != null && key.length() > 0 && key.charAt(0) == 'g') {
            return KIND_GROUP;
        }
        return KIND_PRIVATE;
    }

    /** 严格的会话键校验:u/g + 正的十进制 64 位 id。 */
    public static boolean isValidKey(String key) {
        if (key == null || key.length() < 2) {
            return false;
        }
        char p = key.charAt(0);
        if (p != 'u' && p != 'g') {
            return false;
        }
        for (int i = 1; i < key.length(); i++) {
            char c = key.charAt(i);
            if (c < '0' || c > '9') {
                return false;
            }
        }
        try {
            return Long.parseLong(key.substring(1)) > 0L;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    /** 未知会话的兜底名字:群消息先到、群列表还没拉到时会用到 */
    public static String placeholderName(String key) {
        long id = idOf(key);
        return (kindOf(key) == KIND_GROUP ? "群 " : "用户 ") + id;
    }

    public boolean isGroup() {
        return kind == KIND_GROUP;
    }

    // ---------------- 持久化 ----------------

    /**
     * 一行文本(写 RMS 用)。字段用制表符分隔,所以字段内的 \t \n \\ 必须转义,
     * 否则昵称里一个换行就能把整条记录读错位。
     */
    public String toLine() {
        StringBuffer b = new StringBuffer();
        b.append(id).append('\t');
        b.append(kind).append('\t');
        b.append(escape(name)).append('\t');
        b.append(escape(remark)).append('\t');
        b.append(escape(category));
        return b.toString();
    }

    public static Friend fromLine(String line) {
        Vector p = splitTabs(line);
        if (p.size() < 5) {
            return null;
        }
        try {
            long id = Long.parseLong((String) p.elementAt(0));
            int kind = Integer.parseInt((String) p.elementAt(1));
            Friend f = new Friend(id, kind, unescape((String) p.elementAt(2)));
            f.remark = unescape((String) p.elementAt(3));
            f.category = unescape((String) p.elementAt(4));
            return f;
        } catch (Throwable t) {
            return null;
        }
    }

    private static Vector splitTabs(String s) {
        Vector v = new Vector();
        if (s == null) {
            return v;
        }
        StringBuffer cur = new StringBuffer();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\\' && i + 1 < s.length()) {
                // 转义序列整体保留,交给 unescape 处理
                cur.append(c).append(s.charAt(i + 1));
                i++;
            } else if (c == '\t') {
                v.addElement(cur.toString());
                cur.setLength(0);
            } else {
                cur.append(c);
            }
        }
        v.addElement(cur.toString());
        return v;
    }

    private static String escape(String s) {
        if (s == null) {
            return "";
        }
        StringBuffer b = new StringBuffer(s.length() + 8);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\\') {
                b.append("\\\\");
            } else if (c == '\t') {
                b.append("\\t");
            } else if (c == '\n') {
                b.append("\\n");
            } else if (c == '\r') {
                // 丢弃
            } else {
                b.append(c);
            }
        }
        return b.toString();
    }

    private static String unescape(String s) {
        if (s == null) {
            return "";
        }
        StringBuffer b = new StringBuffer(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\\' && i + 1 < s.length()) {
                char n = s.charAt(i + 1);
                if (n == 't') {
                    b.append('\t');
                    i++;
                } else if (n == 'n') {
                    b.append('\n');
                    i++;
                } else if (n == '\\') {
                    b.append('\\');
                    i++;
                } else {
                    b.append(c);
                }
            } else {
                b.append(c);
            }
        }
        return b.toString();
    }
}
