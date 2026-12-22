package com.qq.client.onebot;

import java.util.Enumeration;
import java.util.Hashtable;
import java.util.Vector;

import com.qq.client.model.ForwardEntry;
import com.qq.client.model.Friend;
import com.qq.client.model.Message;
import com.qq.client.net.Json;

/**
 * 把 OneBot 11 的事件 Json 归一成客户端能直接用的结构。
 *
 * 归一化的理由:Session 里的分发代码如果直接翻 Hashtable,
 * 很快就会变成一大堆 "message_type" 字符串比较;而且这部分逻辑(尤其是
 * message_sent 的归属判断)是最容易出错、也最值得被自测覆盖的地方。
 *
 * 已知坑(HANDOVER §6-1):按 post_type == "message" 分发会把 message_sent
 * 静默吞掉,后果是别的终端(电脑 QQ)发的消息在手机上看不到。
 * 这里把两者都归到 KIND_MESSAGE,self 标记区分方向。
 */
public final class EventParser {

    public static final int KIND_OTHER = 0;
    public static final int KIND_MESSAGE = 1;
    public static final int KIND_NOTICE = 2;
    public static final int KIND_META = 3;
    public static final int KIND_REQUEST = 4;

    private EventParser() {
    }

    /** 解析结果。一个事件只可能是其中一种形态,没用到的字段留空。 */
    public static final class Parsed {

        public int kind = KIND_OTHER;
        /** 会话键 u123 / g456 */
        public String key;
        /** 群聊或私聊里对方的显示名 */
        public String senderName = "";
        public long senderId;
        /** 这条消息是不是我自己发的(message_sent 或 user_id == self_id) */
        public boolean self;

        /** KIND_MESSAGE */
        public Message message;

        /** KIND_NOTICE:被撤回的消息 id(字符串),无则 null */
        public String recallId;
        /** KIND_NOTICE:系统行文案,无则 null */
        public String noticeText;

        /** KIND_META:heartbeat 的 interval(毫秒);-1 表示不是心跳 */
        public int heartbeatMs = -1;
        /** KIND_META:go-cqhttp/NapCat 上报的在线状态 */
        public boolean metaOnline;
        public boolean metaGood;
        /** 诊断用:无法识别的 post_type / notice_type */
        public String unknown;
    }

    /** 消息里能拿到的目标 id(群号或用户号) */
    public static long targetId(Hashtable ev, long selfId) {
        String mt = Json.str(ev, "message_type");
        if ("group".equals(mt)) {
            return Json.lng(ev, "group_id");
        }
        long uid = Json.lng(ev, "user_id");
        long tid = Json.lng(ev, "target_id");
        if (uid == selfId && tid != 0) {
            // message_sent 的私聊:user_id 是"我",target_id 才是对方
            return tid;
        }
        return uid;
    }

    /** 会话键;目标编号无效时返回 null(不要制造 u0/g0 会话)。 */
    public static String convKey(Hashtable ev, long selfId) {
        String mt = Json.str(ev, "message_type");
        long id = "group".equals(mt) ? Json.lng(ev, "group_id") : targetId(ev, selfId);
        if (id <= 0L) {
            return null;
        }
        return Friend.key(id, "group".equals(mt) ? Friend.KIND_GROUP : Friend.KIND_PRIVATE);
    }

    /** 发言者显示名:群名片 > 昵称 > 号 */
    public static String senderName(Hashtable ev, long selfId) {
        Hashtable sender = Json.map(ev, "sender");
        String card = Json.str(sender, "card");
        if (card.length() > 0) {
            return card;
        }
        String nick = Json.str(sender, "nickname");
        if (nick.length() > 0) {
            return nick;
        }
        long uid = Json.lng(ev, "user_id");
        return uid == 0 ? "" : Long.toString(uid);
    }

    /** 直接从 get_msg 响应取 message 数组;不依赖 message_type/会话路由,也不受 32 段展示上限影响。 */
    public static Vector rawMessageSegments(Object data) {
        Hashtable d = Json.map(data);
        if (d == null) {
            return null;
        }
        return Json.vec(d, "message");
    }

    public static Parsed parse(Hashtable ev, long selfId) {
        Parsed p = new Parsed();
        if (ev == null) {
            p.kind = KIND_OTHER;
            return p;
        }
        String postType = Json.str(ev, "post_type");
        if ("message".equals(postType) || "message_sent".equals(postType)) {
            parseMessage(p, ev, selfId, "message_sent".equals(postType));
            return p;
        }
        if (postType.length() == 0 && Json.str(ev, "message_type").length() > 0) {
            // get_group_msg_history / get_friend_msg_history 的 data.messages[i]
            // 没有 post_type,但字段形状跟 message 事件一致。不当成消息处理,
            // 历史回填就得再写一套一模一样的解析。
            parseMessage(p, ev, selfId, false);
            return p;
        }
        if ("notice".equals(postType)) {
            parseNotice(p, ev, selfId);
            return p;
        }
        if ("meta_event".equals(postType)) {
            parseMeta(p, ev);
            return p;
        }
        if ("request".equals(postType)) {
            p.kind = KIND_REQUEST;
            return p;
        }
        p.unknown = postType;
        return p;
    }

    private static void parseMessage(Parsed p, Hashtable ev, long selfId, boolean sentByMe) {
        p.kind = KIND_MESSAGE;
        p.key = convKey(ev, selfId);
        if (p.key == null) {
            p.kind = KIND_OTHER;
            p.unknown = "message/no_target";
            return;
        }
        long uid = Json.lng(ev, "user_id");
        // 群历史条目没有 post_type;只要作者编号等于自己就是自己发的,不能按聊天类型排除。
        p.self = sentByMe || (selfId != 0 && uid == selfId);
        p.senderId = sentByMe ? selfId : uid;
        p.senderName = senderName(ev, selfId);

        Message m = new Message("", p.self);
        m.senderId = p.senderId;
        m.id = messageIdText(ev);
        m.seq = Json.lng(ev, "message_seq");
        m.time = Json.lng(ev, "time");
        m.subType = Json.str(ev, "sub_type");
        m.messageType = Json.str(ev, "message_type");
        m.rawMessage = Json.str(ev, "raw_message");
        m.font = Json.integer(ev, "font", 0);
        m.messageFormat = Json.str(ev, "message_format");
        Hashtable senderSnap = Json.map(ev, "sender");
        if (senderSnap != null) {
            m.senderNickname = Json.str(senderSnap, "nickname");
            m.senderCard = Json.str(senderSnap, "card");
            m.senderRole = Json.str(senderSnap, "role");
            m.senderLevel = Json.str(senderSnap, "level");
            m.senderTitle = Json.str(senderSnap, "title");
        }
        Hashtable anonymous = Json.map(ev, "anonymous");
        if (anonymous != null) {
            m.anonymousId = Json.str(anonymous, "id");
            m.anonymousName = Json.str(anonymous, "name");
            m.anonymousFlag = Json.str(anonymous, "flag");
        }
        if (m.time <= 0) {
            m.time = System.currentTimeMillis() / 1000;
        }
        Vector segs = Json.vec(ev, "message");
        if (segs == null) {
            // message_format 不是 array 或者字段缺失时,退到 raw_message
            m.text = Json.str(ev, "raw_message");
        } else {
            m.text = Segment.toText(segs);
            Segment.Media media = Segment.firstMedia(segs);
            if (media != null) {
                if ("image".equals(media.type)) {
                    m.media = Message.MEDIA_IMAGE;
                } else if ("record".equals(media.type)) {
                    m.media = Message.MEDIA_VOICE;
                } else if ("video".equals(media.type)) {
                    m.media = Message.MEDIA_VIDEO;
                } else if ("file".equals(media.type) && isAudioMedia(media)) {
                    m.media = Message.MEDIA_AUDIO;
                } else if ("file".equals(media.type) && isVideoMedia(media)) {
                    m.media = Message.MEDIA_VIDEO;
                } else {
                    m.media = Message.MEDIA_FILE;
                }
                m.mediaUrl = media.url;
                if ("record".equals(media.type)) {
                    m.recordRef = Segment.recordRef(segs);
                }
            }
        }
        if (segs != null) {
            m.replyId = Segment.replyId(segs);
            m.forwardId = Segment.forwardId(segs);
            if (segs.size() <= Message.MAX_RAW_SEGMENTS
                    && segmentChars(segs) <= Message.MAX_RAW_SEGMENT_CHARS) {
                m.rawSegments = segs;
            } else {
                m.rawSegmentsTruncated = true;
            }
            Vector urls = Segment.imageUrls(segs, Message.MAX_MEDIA_PARTS);
            if (urls.size() > 1) {
                m.mediaParts = new Vector();
                for (int i = 0; i < urls.size(); i++) {
                    Message.MediaPart part = new Message.MediaPart();
                    part.url = (String) urls.elementAt(i);
                    m.mediaParts.addElement(part);
                }
                m.mediaCaption = Segment.textWithoutImages(segs);
            }
        }
        if (p.key != null && Friend.kindOf(p.key) == Friend.KIND_GROUP && !p.self) {
            if (m.anonymousName != null && m.anonymousName.length() > 0) {
                m.sender = "匿名:" + m.anonymousName;
                m.senderId = 0;
            } else {
                m.sender = p.senderName;
                m.senderId = uid;
            }
        }
        p.message = m;
    }

    /** 合并转发的展示标题:第一个 node 的昵称 + "的聊天记录" */
    private static boolean isAudioMedia(Segment.Media media) {
        String s = media.name;
        if (s == null || s.length() == 0) {
            s = media.url;
        }
        if (s == null) {
            return false;
        }
        s = s.toLowerCase();
        int q = s.indexOf('?');
        if (q >= 0) {
            s = s.substring(0, q);
        }
        return s.endsWith(".mp3") || s.endsWith(".wav") || s.endsWith(".amr")
                || s.endsWith(".aac") || s.endsWith(".m4a") || s.endsWith(".ogg")
                || s.endsWith(".flac") || s.endsWith(".mid") || s.endsWith(".midi");
    }

    private static boolean isVideoMedia(Segment.Media media) {
        String s = media.name;
        if (s == null || s.length() == 0) {
            s = media.url;
        }
        if (s == null) {
            return false;
        }
        s = s.toLowerCase();
        int q = s.indexOf('?');
        if (q >= 0) {
            s = s.substring(0, q);
        }
        return s.endsWith(".mp4") || s.endsWith(".3gp") || s.endsWith(".3g2")
                || s.endsWith(".avi") || s.endsWith(".mkv") || s.endsWith(".webm")
                || s.endsWith(".rm") || s.endsWith(".rmvb");
    }

    private static long segmentChars(Object o) {
        if (o instanceof String) {
            return ((String) o).length();
        }
        long total = 0L;
        if (o instanceof Vector) {
            Vector v = (Vector) o;
            for (int i = 0; i < v.size(); i++) {
                total += segmentChars(v.elementAt(i));
            }
            return total;
        }
        if (o instanceof Hashtable) {
            Hashtable h = (Hashtable) o;
            Enumeration e = h.keys();
            while (e.hasMoreElements()) {
                Object k = e.nextElement();
                total += segmentChars(k);
                total += segmentChars(h.get(k));
            }
        }
        return total;
    }

    public static String forwardTitle(Object data) {
        Vector nodes = Json.vec(data, "messages");
        if (nodes != null && nodes.size() > 0) {
            Hashtable node = Json.map(nodes.elementAt(0));
            if (node != null) {
                Hashtable d = Json.map(node, "data");
                if (d == null) {
                    d = node;
                }
                String name = Json.str(d, "nickname");
                if (name.length() == 0) {
                    name = Json.str(Json.map(node, "sender"), "nickname");
                }
                if (name.length() > 0) {
                    return name + "的聊天记录";
                }
            }
        }
        return "聊天记录";
    }

    /** 合并转发响应里的 node 总数(用于截断提示/发送上限)。 */
    public static int forwardMessageCount(Object data) {
        Vector nodes = Json.vec(data, "messages");
        return nodes == null ? 0 : nodes.size();
    }

    public static String forwardTitle(Object data, int max) {
        String title = forwardTitle(data);
        int total = forwardMessageCount(data);
        if (total > max) {
            title = title + " (前" + max + "/共" + total + "条)";
        }
        return title;
    }

    /** 把 get_forward_msg 的 data.messages(node 数组)归一成转发页条目。 */
    public static Vector forwardEntries(Object data, int max) {
        return forwardEntries(data, max, 0);
    }

    private static Vector forwardEntries(Object data, int max, int depth) {
        Vector out = new Vector();
        Vector nodes = Json.vec(data, "messages");
        if (nodes == null) {
            return out;
        }
        for (int i = 0; i < nodes.size() && out.size() < max; i++) {
            Hashtable node = Json.map(nodes.elementAt(i));
            if (node == null) {
                continue;
            }
            Hashtable d = Json.map(node, "data");
            if (d == null) {
                d = node;
            }
            String name = Json.str(d, "nickname");
            long userId = Json.lng(d, "user_id");
            if (name.length() == 0) {
                Hashtable sender = Json.map(node, "sender");
                name = Json.str(sender, "nickname");
                if (userId == 0) {
                    userId = Json.lng(sender, "user_id");
                }
            }
            Vector content = Json.vec(d, "message");
            if (content == null || content.size() == 0) {
                content = Json.vec(d, "content");
            }
            if (content == null || content.size() == 0) {
                content = Json.vec(node, "message");
            }
            int cardIndex = -1;
            ForwardEntry card = null;
            if (content != null) {
                for (int k = 0; k < content.size(); k++) {
                    ForwardEntry c = forwardCard(Json.map(content.elementAt(k)));
                    if (c != null) {
                        card = c;
                        cardIndex = k;
                        break;
                    }
                }
                if (card == null) {
                    for (int k = 0; k < content.size(); k++) {
                        Hashtable seg = Json.map(content.elementAt(k));
                        if (seg == null || !"forward".equals(Json.str(seg, "type"))) {
                            continue;
                        }
                        String fid = Json.str(Json.map(seg, "data"), "id");
                        if (fid.length() > 0) {
                            ForwardEntry fcard = new ForwardEntry();
                            fcard.nestedCardId = fid;
                            fcard.nestedCardTitle = "聊天记录";
                            fcard.nestedCardSummary = "点击查看";
                            card = fcard;
                            break;
                        }
                    }
                }
            }
            String text = Segment.toTextForForward(content, cardIndex);
            Vector nested = null;
            String nestedTitle = "";
            if (depth < 3 && content != null) {
                Vector subNodes = nestedNodes(content);
                if (subNodes != null && subNodes.size() > 0) {
                    Hashtable wrap = new Hashtable();
                    wrap.put("messages", subNodes);
                    nested = forwardEntries(wrap, max, depth + 1);
                    if (nested.size() == 0) {
                        nested = null;
                    } else {
                        nestedTitle = forwardTitle(wrap);
                    }
                }
            }
            if (text.length() == 0 && nested == null && card == null) {
                continue;
            }
            ForwardEntry e = new ForwardEntry();
            e.name = name;
            e.userId = userId;
            e.time = (int) Json.lng(d, "time");
            e.text = text;
            e.nested = nested;
            e.nestedTitle = nestedTitle;
            if (card != null) {
                e.nestedCardId = card.nestedCardId;
                e.nestedCardTitle = card.nestedCardTitle;
                e.nestedCardSummary = card.nestedCardSummary;
            }
            out.addElement(e);
        }
        return out;
    }

    /** 识别聊天记录卡片:json multimsg 或 xml viewMultiMsg。 */
    private static ForwardEntry forwardCard(Hashtable seg) {
        if (seg == null) {
            return null;
        }
        String type = Json.str(seg, "type");
        if (!"json".equals(type) && !"xml".equals(type)) {
            return null;
        }
        Hashtable sd = Json.map(seg, "data");
        String raw = Json.str(sd, "data");
        if (raw.length() == 0) {
            raw = Json.str(sd, "xml");
        }
        if (raw.length() == 0) {
            return null;
        }
        if (raw.indexOf("viewMultiMsg") >= 0 || raw.indexOf("serviceID=\"35\"") >= 0) {
            ForwardEntry e = new ForwardEntry();
            e.nestedCardId = xmlAttr(raw, "m_resid");
            e.nestedCardTitle = xmlValue(raw, "title");
            if (e.nestedCardTitle.length() == 0) {
                e.nestedCardTitle = "聊天记录";
            }
            e.nestedCardSummary = xmlValue(raw, "summary");
            if (e.nestedCardSummary.length() == 0) {
                String tsum = xmlAttr(raw, "tSum");
                e.nestedCardSummary = tsum.length() > 0
                        ? ("查看" + tsum + "条转发消息")
                        : "协议端未提供可展开内容";
            }
            return e;
        }
        if (raw.indexOf("com.tencent.multimsg") < 0) {
            return null;
        }
        Hashtable card;
        try {
            card = Json.map(Json.parse(raw));
        } catch (Throwable t) {
            return null;
        }
        Hashtable detail = Json.map(Json.map(card, "meta"), "detail");
        String resid = Json.str(detail, "resid");
        ForwardEntry e = new ForwardEntry();
        e.nestedCardId = resid;
        String title = Json.str(detail, "source");
        if (title.length() == 0) {
            title = Json.str(detail, "summary");
        }
        if (title.length() == 0) {
            title = "聊天记录";
        }
        e.nestedCardTitle = title;
        e.nestedCardSummary = Json.str(detail, "summary");
        if (e.nestedCardSummary.length() == 0) {
            e.nestedCardSummary = resid.length() == 0
                    ? "协议端未提供可展开内容" : "点击查看";
        }
        return e;
    }

    private static String xmlValue(String raw, String tag) {
        int a = raw.indexOf("<" + tag);
        if (a < 0) {
            return "";
        }
        int b = raw.indexOf('>', a);
        int c = b < 0 ? -1 : raw.indexOf("</" + tag + ">", b + 1);
        if (b < 0 || c < 0) {
            return "";
        }
        String v = raw.substring(b + 1, c).trim();
        if (v.startsWith("<![CDATA[")) {
            int d = v.indexOf("]]>");
            if (d >= 0) {
                v = v.substring(9, d);
            }
        }
        return v;
    }

    private static String xmlAttr(String raw, String name) {
        int i = raw.indexOf(name + "=\"");
        if (i < 0) {
            return "";
        }
        i += name.length() + 2;
        int e = raw.indexOf('"', i);
        return e < 0 ? "" : raw.substring(i, e);
    }

    /** content 里若含嵌套 node/forward,取出它的子 node 数组。 */
    private static Vector nestedNodes(Vector content) {
        for (int i = 0; i < content.size(); i++) {
            Hashtable seg = Json.map(content.elementAt(i));
            if (seg == null) {
                continue;
            }
            String type = Json.str(seg, "type");
            if (!"node".equals(type) && !"forward".equals(type)) {
                continue;
            }
            Hashtable data = Json.map(seg, "data");
            Vector sub = Json.vec(data, "message");
            if (sub == null || sub.size() == 0) {
                sub = Json.vec(data, "content");
            }
            if (isNodeArray(sub)) {
                return sub;
            }
        }
        return null;
    }

    private static boolean isNodeArray(Vector segs) {
        if (segs == null) {
            return false;
        }
        for (int i = 0; i < segs.size(); i++) {
            Hashtable seg = Json.map(segs.elementAt(i));
            if (seg != null && "node".equals(Json.str(seg, "type"))) {
                return true;
            }
        }
        return false;
    }

    private static String messageIdText(Hashtable ev) {
        Object v = Json.get(ev, "message_id");
        if (v == null) {
            return null;
        }
        return v.toString();
    }

    private static void parseNotice(Parsed p, Hashtable ev, long selfId) {
        p.kind = KIND_NOTICE;
        String nt = Json.str(ev, "notice_type");
        long gid = Json.lng(ev, "group_id");
        long uid = Json.lng(ev, "user_id");
        Hashtable sender = Json.map(ev, "sender");
        String who = Json.str(sender, "card");
        if (who.length() == 0) {
            who = Json.str(sender, "nickname");
        }
        if (who.length() == 0 && uid != 0) {
            who = Long.toString(uid);
        }
        if (gid != 0) {
            p.key = Friend.key(gid, Friend.KIND_GROUP);
        } else if (uid != 0) {
            p.key = Friend.key(uid, Friend.KIND_PRIVATE);
        }

        if ("group_recall".equals(nt) || "friend_recall".equals(nt)) {
            p.recallId = messageIdText(ev);
            return;
        }
        if ("group_increase".equals(nt)) {
            p.noticeText = who + " 加入了群聊";
            return;
        }
        if ("group_decrease".equals(nt)) {
            String sub = Json.str(ev, "sub_type");
            p.noticeText = who + ("kick".equals(sub) ? " 被移出群聊" : " 退出了群聊");
            return;
        }
        if ("group_admin".equals(nt)) {
            p.noticeText = who + ("set".equals(Json.str(ev, "sub_type")) ? " 成为管理员" : " 被取消管理员");
            return;
        }
        if ("group_ban".equals(nt)) {
            long dur = Json.lng(ev, "duration");
            p.noticeText = who + (dur == 0 ? " 解除禁言" : (" 被禁言 " + dur + " 秒"));
            return;
        }
        if ("group_upload".equals(nt)) {
            p.noticeText = who + " 上传了文件 " + Json.str(Json.map(ev, "file"), "name");
            return;
        }
        if ("notify".equals(nt)) {
            String sub = Json.str(ev, "sub_type");
            if ("poke".equals(sub)) {
                long target = Json.lng(ev, "target_id");
                String text = who + " 戳了戳你";
                if (selfId != 0 && target != 0 && target != selfId) {
                    text = who + " 戳了戳 " + target;
                }
                p.noticeText = text;
                return;
            }
            if ("lucky_king".equals(sub)) {
                p.noticeText = who + " 是运气王";
                return;
            }
            if ("honor".equals(sub)) {
                p.noticeText = who + " 获得群荣誉";
                return;
            }
            p.unknown = "notify/" + sub;
            return;
        }
        p.unknown = "notice/" + nt;
    }

    private static void parseMeta(Parsed p, Hashtable ev) {
        p.kind = KIND_META;
        String mt = Json.str(ev, "meta_event_type");
        if ("heartbeat".equals(mt)) {
            Hashtable st = Json.map(ev, "status");
            p.heartbeatMs = Json.integer(ev, "interval", -1);
            p.metaOnline = "true".equals(String.valueOf(Json.get(st, "online")))
                    || Boolean.TRUE.equals(Json.get(st, "online"));
            p.metaGood = Boolean.TRUE.equals(Json.get(st, "good"));
            return;
        }
        if (!"lifecycle".equals(mt)) {
            p.unknown = "meta/" + mt;
        }
    }
}
