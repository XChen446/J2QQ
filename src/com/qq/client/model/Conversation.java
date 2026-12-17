package com.qq.client.model;

import java.util.Vector;

/**
 * 会话列表的轻量缓存:未读数、最后一条预览、最后消息时间、最后查看时间。
 *
 * 它不持有消息正文,只够「消息」标签页在冷启动时先画出一行;
 * 点进会话仍然走 ChatScreen + 历史接口。hasNew 表示"可能有新消息",
 * 冷启动时用 get_recent_contact 的远端时间与 lastSeen 对比更新,
 * 并随行缓存;不冒充准确未读数。
 */
public class Conversation {

    /** 会话键 "u123" / "g456" */
    public String key;
    /** 最后一条可计数的消息预览(已压成单行) */
    public String preview = "";
    /** 最后消息时间(秒) */
    public long time;
    /** 未读数(仅本次运行内准确) */
    public int unread;
    /** 最后一次查看该会话的时间(秒) */
    public long lastSeen;
    /** 冷启动近似:远端最后消息时间晚于 lastSeen */
    public boolean hasNew;

    public Conversation(String key) {
        this.key = key == null ? "" : key;
    }

    public void setPreview(String p) {
        preview = sanitize(p);
        if (preview.length() > 200) {
            preview = preview.substring(0, 200); // RMS 每行有上限,预览留个字节预算
        }
    }

    // ---------------- 持久化 ----------------

    /** key \t time \t unread \t lastSeen \t preview \t hasNew(可选) */
    public String toLine() {
        StringBuffer b = new StringBuffer(64);
        b.append(key).append('\t');
        b.append(time).append('\t');
        b.append(unread).append('\t');
        b.append(lastSeen).append('\t');
        b.append(preview).append('\t');
        b.append(hasNew ? '1' : '0');
        return b.toString();
    }

    public static Conversation fromLine(String line) {
        if (line == null) {
            return null;
        }
        Vector p = splitTabs(line);
        if (p.size() < 5) {
            return null;
        }
        try {
            String k = (String) p.elementAt(0);
            if (!Friend.isValidKey(k)) {
                return null;
            }
            Conversation c = new Conversation(k);
            c.time = Long.parseLong((String) p.elementAt(1));
            c.unread = Integer.parseInt((String) p.elementAt(2));
            c.lastSeen = Long.parseLong((String) p.elementAt(3));
            c.preview = (String) p.elementAt(4);
            if (p.size() >= 6) {
                c.hasNew = "1".equals(p.elementAt(5));
            }
            return c;
        } catch (Throwable t) {
            return null;
        }
    }

    private static Vector splitTabs(String s) {
        Vector v = new Vector();
        int start = 0;
        for (int i = 0; i < s.length(); i++) {
            if (s.charAt(i) == '\t') {
                v.addElement(s.substring(start, i));
                start = i + 1;
            }
        }
        v.addElement(s.substring(start));
        return v;
    }

    /** 预览只占一行:制表符/换行会把一行 RMS 记录读错位,直接压成空格 */
    private static String sanitize(String s) {
        if (s == null) {
            return "";
        }
        StringBuffer b = new StringBuffer(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\t' || c == '\n' || c == '\r') {
                b.append(' ');
            } else {
                b.append(c);
            }
        }
        return b.toString();
    }
}
