package com.qq.client.onebot;

import java.util.Hashtable;
import java.util.Vector;

import com.qq.client.net.Json;

/**
 * OneBot 11 消息段数组 <-> 显示文本。
 *
 * 部署前提里写明了协议端必须用 array 格式上报(message 字段是消息段数组),
 * 所以这里不需要处理 CQ 码字符串 —— 少一整条解析路径,也少一类转义 bug。
 *
 * 这个类是纯函数,不碰网络也不碰 UI,可以直接在桌面 JDK 上自测。
 */
public final class Segment {

    private Segment() {
    }

    /**
     * 把消息段数组拼成给人看的一行文本。
     * 媒体类段落成占位符,真正的 URL 由 mediaUrl() 另取 —— 分开是因为
     * 气泡要显示"图片",而下载器要的是 url,两者不该纠缠在一根字符串里。
     */
    public static String toText(Vector segs) {
        if (segs == null || segs.size() == 0) {
            return "";
        }
        StringBuffer sb = new StringBuffer();
        for (int i = 0; i < segs.size(); i++) {
            Hashtable seg = Json.map(segs.elementAt(i));
            if (seg == null) {
                continue;
            }
            String type = Json.str(seg, "type");
            Hashtable data = Json.map(seg, "data");
            append(sb, type, data);
        }
        return sb.toString();
    }

    private static void append(StringBuffer sb, String type, Hashtable data) {
        if ("text".equals(type)) {
            sb.append(Json.str(data, "text"));
        } else if ("at".equals(type)) {
            String qq = Json.str(data, "qq");
            if ("all".equals(qq)) {
                sb.append("@全体成员 ");
            } else if (qq.length() > 0) {
                sb.append('@').append(qq).append(' ');
            }
        } else if ("face".equals(type)) {
            String name = FaceMap.name(Json.str(data, "id"));
            if (name == null) {
                sb.append("[表情]");
            } else {
                sb.append('[').append(name).append(']');
            }
        } else if ("image".equals(type)) {
            sb.append("[图片]");
        } else if ("record".equals(type)) {
            sb.append("[语音]");
        } else if ("video".equals(type)) {
            sb.append("[视频]");
        } else if ("file".equals(type)) {
            String name = Json.str(data, "name");
            sb.append("[文件");
            if (name.length() > 0) {
                sb.append(':').append(name);
            }
            sb.append(']');
        } else if ("mface".equals(type)) {
            String summary = Json.str(data, "summary");
            if (summary.length() == 0) {
                summary = Json.str(data, "name");
            }
            sb.append(summary.length() == 0 ? "[表情]" : ("[表情:" + shortText(summary, 20) + "]"));
        } else if ("reply".equals(type)) {
            // 引用回复不占正文位置,气泡里靠 replyId() 单独显示
        } else if ("forward".equals(type)) {
            sb.append("[聊天记录]");
        } else if ("json".equals(type) || "xml".equals(type)) {
            String prompt = Json.str(data, "prompt");
            if (prompt.length() == 0) {
                prompt = Json.str(data, "title");
            }
            if (prompt.length() > 0) {
                sb.append("[卡片:").append(shortText(prompt, 20)).append(']');
            } else {
                sb.append("[卡片消息]");
            }
        } else if ("share".equals(type)) {
            String title = Json.str(data, "title");
            sb.append(title.length() == 0 ? "[分享]" : ("[分享:" + shortText(title, 20) + "]"));
        } else if ("poke".equals(type)) {
            sb.append("[戳一戳]");
        } else if ("dice".equals(type) || "rps".equals(type)) {
            sb.append("[骰子]");
        } else if ("location".equals(type)) {
            sb.append("[位置]");
        } else if ("contact".equals(type)) {
            sb.append("[推荐联系人]");
        } else if ("music".equals(type)) {
            String title = Json.str(data, "title");
            sb.append(title.length() == 0 ? "[音乐]" : ("[音乐:" + shortText(title, 20) + "]"));
        } else if ("shake".equals(type)) {
            sb.append("[窗口抖动]");
        } else if ("markdown".equals(type)) {
            sb.append("[Markdown]");
        } else if (type.length() > 0) {
            sb.append('[').append(type).append(']');
        }
    }

    /** 多图气泡的正文:去掉每个 [图片] 占位,保留同条的文字/at/表情。 */
    public static String textWithoutImages(Vector segs) {
        StringBuffer sb = new StringBuffer();
        if (segs == null) {
            return "";
        }
        for (int i = 0; i < segs.size(); i++) {
            Hashtable seg = Json.map(segs.elementAt(i));
            if (seg == null || "image".equals(Json.str(seg, "type"))) {
                continue;
            }
            append(sb, Json.str(seg, "type"), Json.map(seg, "data"));
        }
        return sb.toString();
    }

    /** 转发节点正文:跳过嵌套卡片段,避免把 [聊天记录] 混进正文。 */
    public static String toTextForForward(Vector segs) {
        return toTextForForward(segs, -1);
    }

    /** 同上,额外跳过指定下标的 json/xml 卡片段。 */
    public static String toTextForForward(Vector segs, int skipIndex) {
        StringBuffer sb = new StringBuffer();
        if (segs == null) {
            return "";
        }
        for (int i = 0; i < segs.size(); i++) {
            Hashtable seg = Json.map(segs.elementAt(i));
            if (seg == null) {
                continue;
            }
            String type = Json.str(seg, "type");
            if (i == skipIndex || "forward".equals(type) || "node".equals(type)) {
                continue;
            }
            append(sb, type, Json.map(seg, "data"));
        }
        return sb.toString();
    }

    private static String shortText(String s, int max) {
        if (s == null) {
            return "";
        }
        if (s.length() <= max) {
            return s;
        }
        return s.substring(0, max) + "…";
    }

    private static boolean isDirectUrl(String s) {
        return s.startsWith("http://") || s.startsWith("https://")
                || s.startsWith("base64://");
    }

    /** 取 forward 段的 id;没有则 null */
    public static String forwardId(Vector segs) {
        if (segs == null) {
            return null;
        }
        for (int i = 0; i < segs.size(); i++) {
            Hashtable seg = Json.map(segs.elementAt(i));
            if (seg == null || !"forward".equals(Json.str(seg, "type"))) {
                continue;
            }
            Hashtable data = Json.map(seg, "data");
            String id = Json.str(data, "id");
            if (id.length() > 0) {
                return id;
            }
        }
        return null;
    }

    /** 图片段 URL 列表(用于多图消息);最多 max 个,非法/非直链跳过 */
    public static Vector imageUrls(Vector segs, int max) {
        Vector out = new Vector();
        if (segs == null) {
            return out;
        }
        for (int i = 0; i < segs.size() && out.size() < max; i++) {
            Hashtable seg = Json.map(segs.elementAt(i));
            if (seg == null || !"image".equals(Json.str(seg, "type"))) {
                continue;
            }
            Hashtable data = Json.map(seg, "data");
            String url = Json.str(data, "url");
            if (url.length() == 0) {
                url = Json.str(data, "file");
            }
            if (isDirectUrl(url)) {
                out.addElement(url);
            }
        }
        return out;
    }

    /** 取第一个可下载的媒体 URL(file 只在它本身就是 URL 时兜底) */
    public static String mediaUrl(Vector segs) {
        if (segs == null) {
            return null;
        }
        for (int i = 0; i < segs.size(); i++) {
            Hashtable seg = Json.map(segs.elementAt(i));
            if (seg == null) {
                continue;
            }
            String type = Json.str(seg, "type");
            if (!"image".equals(type) && !"record".equals(type)
                    && !"video".equals(type) && !"file".equals(type)) {
                continue;
            }
            Hashtable data = Json.map(seg, "data");
            String url = Json.str(data, "url");
            if (url.length() == 0) {
                url = Json.str(data, "file");
                if (!isDirectUrl(url)) {
                    url = ""; // file 往往只是协议端内部标识,不能拿去当链接下载
                }
            }
            if (url.length() > 0) {
                return url;
            }
        }
        return null;
    }

    /**
     * 语音段的协议端引用(file 优先,其次 file_id)。它只用于 get_record
     * 扩展动作,不能当下载 URL 用;没有时返回空串,调用方再退回 mediaUrl。
     */
    public static String recordRef(Vector segs) {
        if (segs == null) {
            return "";
        }
        for (int i = 0; i < segs.size(); i++) {
            Hashtable seg = Json.map(segs.elementAt(i));
            if (seg == null || !"record".equals(Json.str(seg, "type"))) {
                continue;
            }
            Hashtable data = Json.map(seg, "data");
            String ref = Json.str(data, "file");
            if (ref.length() == 0) {
                ref = Json.str(data, "file_id");
            }
            if (ref.length() > 0) {
                return ref;
            }
        }
        return "";
    }

    /** 一段媒体的类型与引用必须来自同一个消息段,避免图片没 URL 时串到下一段语音。 */
    public static final class Media {
        public String type;
        public String url;
        /** 原始文件名/协议端 file 标识,用于判断音频/视频后缀 */
        public String name;
    }

    public static Media firstMedia(Vector segs) {
        if (segs == null) {
            return null;
        }
        for (int i = 0; i < segs.size(); i++) {
            Hashtable seg = Json.map(segs.elementAt(i));
            if (seg == null) {
                continue;
            }
            String type = Json.str(seg, "type");
            if (!"image".equals(type) && !"record".equals(type)
                    && !"video".equals(type) && !"file".equals(type)) {
                continue;
            }
            Hashtable data = Json.map(seg, "data");
            String url = Json.str(data, "url");
            if (url.length() == 0) {
                url = Json.str(data, "file");
                if (!isDirectUrl(url)) {
                    url = ""; // 不要用内部 file 标识覆盖真正的缺失 URL
                }
            }
            Media m = new Media();
            m.type = type;
            m.url = url.length() > 0 ? url : null;
            String name = Json.str(data, "name");
            if (name.length() == 0) {
                name = Json.str(data, "file");
            }
            m.name = name;
            return m;
        }
        return null;
    }

    /** 第一个媒体段的类型:image / record / video / file;没有则 null */
    public static String mediaType(Vector segs) {
        if (segs == null) {
            return null;
        }
        for (int i = 0; i < segs.size(); i++) {
            Hashtable seg = Json.map(segs.elementAt(i));
            if (seg == null) {
                continue;
            }
            String type = Json.str(seg, "type");
            if ("image".equals(type)) {
                return "image";
            }
            if ("record".equals(type)) {
                return "record";
            }
            if ("video".equals(type)) {
                return "video";
            }
            if ("file".equals(type)) {
                return "file";
            }
        }
        return null;
    }

    /** 引用的那条消息的 id(message_id),没有则 0 */
    public static long replyId(Vector segs) {
        if (segs == null) {
            return 0L;
        }
        for (int i = 0; i < segs.size(); i++) {
            Hashtable seg = Json.map(segs.elementAt(i));
            if (seg == null) {
                continue;
            }
            if ("reply".equals(Json.str(seg, "type"))) {
                return Json.lng(Json.map(seg, "data"), "id");
            }
        }
        return 0L;
    }

    /** 用户发一段文字时的消息段数组 */
    public static Vector textSegments(String text) {
        Vector segs = new Vector();
        Hashtable seg = new Hashtable();
        seg.put("type", "text");
        Hashtable data = new Hashtable();
        data.put("text", text == null ? "" : text);
        seg.put("data", data);
        segs.addElement(seg);
        return segs;
    }

    /** 单个图片段(用 base64:// 或 file:// 或 http url) */
    public static Vector imageSegment(String ref) {
        Vector segs = new Vector();
        Hashtable seg = new Hashtable();
        seg.put("type", "image");
        Hashtable data = new Hashtable();
        data.put("file", ref);
        seg.put("data", data);
        segs.addElement(seg);
        return segs;
    }

    /** 单个语音段(用 base64:// 或 file:// 或 http url) */
    public static Vector recordSegment(String ref) {
        Vector segs = new Vector();
        Hashtable seg = new Hashtable();
        seg.put("type", "record");
        Hashtable data = new Hashtable();
        data.put("file", ref);
        seg.put("data", data);
        segs.addElement(seg);
        return segs;
    }

    /** 单个视频段(相机录像/本地视频,用 base64:// 或 file:// 或 http url) */
    public static Vector videoSegment(String ref) {
        Vector segs = new Vector();
        Hashtable seg = new Hashtable();
        seg.put("type", "video");
        Hashtable data = new Hashtable();
        data.put("file", ref);
        seg.put("data", data);
        segs.addElement(seg);
        return segs;
    }

    /** 单个 json 卡片段:data.data 是协议端要求的卡片原文 */
    public static Vector jsonSegment(String raw) {
        Vector segs = new Vector();
        Hashtable seg = new Hashtable();
        seg.put("type", "json");
        Hashtable data = new Hashtable();
        data.put("data", raw == null ? "" : raw);
        seg.put("data", data);
        segs.addElement(seg);
        return segs;
    }

    /** 单个 reply 段:引用 message_id(发送引用回复时放在消息段数组最前) */
    public static Hashtable replySegment(String messageId) {
        Hashtable seg = new Hashtable();
        seg.put("type", "reply");
        Hashtable data = new Hashtable();
        data.put("id", messageId == null ? "" : messageId);
        seg.put("data", data);
        return seg;
    }

    /** 单个 node 段:合并转发的内容节点(user_id / nickname / content) */
    public static Hashtable nodeSegment(long userId, String nickname, Vector content) {
        Hashtable seg = new Hashtable();
        seg.put("type", "node");
        Hashtable data = new Hashtable();
        data.put("user_id", new Long(userId));
        data.put("nickname", nickname == null ? "" : nickname);
        data.put("content", content == null ? new Vector() : content);
        seg.put("data", data);
        return seg;
    }

    /** 单个 face 段 */
    public static Vector faceSegment(long faceId) {
        Vector segs = new Vector();
        Hashtable seg = new Hashtable();
        seg.put("type", "face");
        Hashtable data = new Hashtable();
        data.put("id", Long.toString(faceId));
        seg.put("data", data);
        segs.addElement(seg);
        return segs;
    }

    /** 输入框里一个待发送的 @ 目标:显示为 token(含 @),协议段用 id。 */
    public static final class Mention {
        public final String token;
        public final long id;

        public Mention(String token, long id) {
            this.token = token == null ? "" : token;
            this.id = id;
        }
    }

    /** 单个 at 段。protocol 要求 qq 为字符串或数字,这里统一发字符串。 */
    public static Hashtable atSegment(long qq) {
        Hashtable seg = new Hashtable();
        seg.put("type", "at");
        Hashtable data = new Hashtable();
        data.put("qq", Long.toString(qq));
        seg.put("data", data);
        return seg;
    }

    /**
     * 把输入框文本组装成消息段:匹配到的待发送 @ 目标改成真正的 at 段,
     * 其余文字仍按 text 段发。token 按字面量匹配,并要求后面是空白/文本结尾,
     * 避免 "@Ann" 命中 "@Anna";匹配不到(用户删改了)就退化为普通文本。
     * 纯函数,供 ChatScreen.doSend 和离线自测使用。
     */
    public static Vector textWithMentions(String text, Vector mentions) {
        String raw = text == null ? "" : text;
        if (mentions == null || mentions.size() == 0) {
            return textSegments(raw.trim());
        }
        Vector segs = new Vector();
        int pos = 0;
        boolean matched = false;
        while (pos < raw.length()) {
            Mention best = null;
            int bestAt = -1;
            for (int i = 0; i < mentions.size(); i++) {
                Object o = mentions.elementAt(i);
                if (!(o instanceof Mention)) {
                    continue;
                }
                Mention m = (Mention) o;
                if (m.id <= 0 || m.token.length() == 0) {
                    continue;
                }
                int k = findMention(raw, pos, m.token);
                if (k < 0) {
                    continue;
                }
                if (best == null || k < bestAt
                        || (k == bestAt && m.token.length() > best.token.length())) {
                    best = m;
                    bestAt = k;
                }
            }
            if (best == null) {
                break;
            }
            addMentionText(segs, raw.substring(pos, bestAt));
            segs.addElement(atSegment(best.id));
            matched = true;
            pos = bestAt + best.token.length();
            if (pos < raw.length() && raw.charAt(pos) <= ' ') {
                pos++; // 吞掉插入 @ 时带的那个分隔空格
            }
        }
        if (!matched) {
            return textSegments(raw.trim());
        }
        if (pos < raw.length()) {
            addMentionText(segs, raw.substring(pos));
        }
        if (segs.size() == 0) {
            return textSegments(raw.trim());
        }
        return segs;
    }

    private static int findMention(String text, int from, String token) {
        if (token == null || token.length() == 0) {
            return -1;
        }
        int k = text.indexOf(token, from);
        while (k >= 0) {
            int end = k + token.length();
            if (end >= text.length() || text.charAt(end) <= ' ') {
                return k;
            }
            k = text.indexOf(token, k + 1);
        }
        return -1;
    }

    private static void addMentionText(Vector segs, String text) {
        if (text == null || text.length() == 0 || text.trim().length() == 0) {
            return;
        }
        segs.addElement(textSegments(text).elementAt(0));
    }
}
