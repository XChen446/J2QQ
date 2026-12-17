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
            sb.append("[表情]");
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
            sb.append("[表情]");
        } else if ("reply".equals(type)) {
            // 引用回复不占正文位置,气泡里靠 replyId() 单独显示
        } else if ("forward".equals(type)) {
            sb.append("[聊天记录]");
        } else if ("json".equals(type) || "xml".equals(type)) {
            sb.append("[卡片消息]");
        } else if ("poke".equals(type)) {
            sb.append("[戳一戳]");
        } else if ("dice".equals(type) || "rps".equals(type)) {
            sb.append("[骰子]");
        } else if ("location".equals(type)) {
            sb.append("[位置]");
        } else if ("contact".equals(type)) {
            sb.append("[推荐联系人]");
        } else if ("music".equals(type)) {
            sb.append("[音乐]");
        } else if ("shake".equals(type)) {
            sb.append("[窗口抖动]");
        } else if ("markdown".equals(type)) {
            sb.append("[Markdown]");
        } else if (type.length() > 0) {
            sb.append('[').append(type).append(']');
        }
    }

    private static boolean isDirectUrl(String s) {
        return s.startsWith("http://") || s.startsWith("https://")
                || s.startsWith("base64://");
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

    /** 一段媒体的类型与引用必须来自同一个消息段,避免图片没 URL 时串到下一段语音。 */
    public static final class Media {
        public String type;
        public String url;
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
}
