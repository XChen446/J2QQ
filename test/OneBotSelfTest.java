import com.qq.client.model.ForwardEntry;
import com.qq.client.model.Friend;
import com.qq.client.model.Group;
import com.qq.client.model.GroupMember;
import com.qq.client.model.Message;
import com.qq.client.model.Presence;
import com.qq.client.net.Json;
import com.qq.client.onebot.EventParser;
import com.qq.client.onebot.FaceMap;
import com.qq.client.onebot.Segment;

import java.util.Hashtable;
import java.util.Vector;

/**
 * OneBot 语义层的离线自测:消息段翻译、事件归一、持久化编解码。
 *
 * 这三块都是纯数据变换,不碰网络也不碰 MIDP,所以全部可以在桌面 JDK 上验证。
 * 最值得测的是 message_sent 的归属(HANDOVER §6-1 的坑):
 * 按 post_type == "message" 分发会把别的终端发的消息吞掉。
 */
public class OneBotSelfTest {

    private static int passed = 0;
    private static int failed = 0;

    public static void main(String[] args) throws Exception {
        testSegments();
        testMedia();
        testOutgoingSegments();
        testPrivateMessage();
        testGroupMessage();
        testMessageSent();
        testRecall();
        testPoke();
        testHeartbeat();
        testHistoryEntry();
        testMessageMeta();
        testFriendCodec();
        testGroupCodec();
        testGroupMember();
        testKeys();

        System.out.println();
        System.out.println("passed=" + passed + " failed=" + failed);
        if (failed > 0) {
            System.exit(1);
        }
    }

    private static void check(String name, boolean cond) {
        if (cond) {
            passed++;
            System.out.println("  PASS  " + name);
        } else {
            failed++;
            System.out.println("  FAIL  " + name);
        }
    }

    private static Hashtable parse(String s) {
        return Json.map(Json.parse(s));
    }

    // ---- 1. 消息段 -> 文本 ----
    private static void testSegments() {
        System.out.println("[1] 消息段数组 -> 显示文本");
        String s = "[{\"type\":\"at\",\"data\":{\"qq\":\"10001\"}},"
                + "{\"type\":\"text\",\"data\":{\"text\":\"你好\"}},"
                + "{\"type\":\"face\",\"data\":{\"id\":\"178\"}},"
                + "{\"type\":\"image\",\"data\":{\"file\":\"a.jpg\","
                + "\"url\":\"http://x/a.jpg\"}}]";
        Vector segs = Json.vec(Json.parse(s));
        String text = Segment.toText(segs);
        check("at 渲染为 @号", text.indexOf("@10001") >= 0);
        check("text 原文保留", text.indexOf("你好") >= 0);
        check("face.id 178 映射为 [斜眼笑]", text.indexOf("[斜眼笑]") >= 0);
        check("face.id 未知回退 [表情]", Segment.toText(Json.vec(Json.parse("[{\"type\":\"face\",\"data\":{\"id\":\"99999\"}}]"))).indexOf("[表情]") >= 0);
        check("FaceMap 表覆盖至少 300 个", FaceMap.size() >= 300);
        check("image 渲染为 [图片]", text.indexOf("[图片]") >= 0);
    }

    // ---- 2. 媒体提取 ----
    private static void testMedia() {
        System.out.println("[2] 媒体 URL 与类型");
        String s = "[{\"type\":\"text\",\"data\":{\"text\":\"看这个\"}},"
                + "{\"type\":\"image\",\"data\":{\"file\":\"a.jpg\","
                + "\"url\":\"http://x/a.jpg\"}}]";
        Vector segs = Json.vec(Json.parse(s));
        check("媒体类型 = image", "image".equals(Segment.mediaType(segs)));
        check("媒体 URL 取 url 字段",
                "http://x/a.jpg".equals(Segment.mediaUrl(segs)));

        String s2 = "[{\"type\":\"image\",\"data\":{\"file\":\"b.jpg\"}}]";
        Vector segs2 = Json.vec(Json.parse(s2));
        check("file 标识不当 URL",
                Segment.mediaUrl(segs2) == null);

        String s3 = "[{\"type\":\"text\",\"data\":{\"text\":\"纯文本\"}}]";
        check("纯文本没有媒体", Segment.mediaType(Json.vec(Json.parse(s3))) == null);

        String s4 = "[{\"type\":\"record\",\"data\":{\"file\":\"v.amr\","
                + "\"url\":\"http://x/v.amr\"}}]";
        Vector segs4 = Json.vec(Json.parse(s4));
        check("语音渲染为 [语音]", "[语音]".equals(Segment.toText(segs4)));
        check("媒体类型 = record", "record".equals(Segment.mediaType(segs4)));
        check("语音 URL 取 url 字段", "http://x/v.amr".equals(Segment.mediaUrl(segs4)));
        check("语音 file 标识可传给 get_record", "v.amr".equals(Segment.recordRef(segs4)));

        String ev = "{\"post_type\":\"message\",\"message_type\":\"private\","
                + "\"time\":1735000000,\"self_id\":10001,\"message_id\":77,\"user_id\":20002,"
                + "\"sender\":{\"user_id\":20002,\"nickname\":\"Tom\"},\"message\":[{\"type\":\"record\","
                + "\"data\":{\"file\":\"v.amr\",\"url\":\"http://x/v.amr\"}}]}";
        EventParser.Parsed p = EventParser.parse(parse(ev), 10001L);
        check("record 事件 media = MEDIA_VOICE", p.message.media == Message.MEDIA_VOICE);
        check("record 事件保留 file 引用", "v.amr".equals(p.message.recordRef));

        String mixed = "[{\"type\":\"image\",\"data\":{\"file\":\"only-id.jpg\"}},"
                + "{\"type\":\"record\",\"data\":{\"file\":\"next.amr\","
                + "\"url\":\"http://x/next.amr\"}}]";
        Vector mixedSegs = Json.vec(Json.parse(mixed));
        Segment.Media fm = Segment.firstMedia(mixedSegs);
        check("媒体类型取自同一段,file 标识不当 URL",
                fm != null && "image".equals(fm.type) && fm.url == null);
        String mixedEv = "{\"post_type\":\"message\",\"message_type\":\"private\","
                + "\"self_id\":10001,\"message_id\":78,\"user_id\":20002,"
                + "\"time\":1735000000,"
                + "\"message\":" + mixed + "}";
        EventParser.Parsed mp = EventParser.parse(parse(mixedEv), 10001L);
        check("图片不会串用下一段语音 URL",
                mp.message.media == Message.MEDIA_IMAGE
                        && mp.message.mediaUrl == null);
    }

    // ---- 3. 发送用的消息段 ----
    private static void testOutgoingSegments() {
        System.out.println("[3] 文本 -> 发送段 -> 序列化");
        Vector segs = Segment.textSegments("你好 \"世界\"");
        check("一段", segs.size() == 1);
        Hashtable seg = Json.map(segs.elementAt(0));
        check("type = text", "text".equals(Json.str(seg, "type")));
        String json = Json.stringify(segs);
        check("序列化里有转义引号", json.indexOf("\\\"世界\\\"") > 0);

        Vector img = Segment.imageSegment("base64://AAAA");
        check("图片段 type = image",
                "image".equals(Json.str(Json.map(img.elementAt(0)), "type")));
        check("图片段 file 保留 base64 前缀",
                "base64://AAAA".equals(Json.str(Json.map(Json.map(img.elementAt(0)), "data"),
                        "file")));

        Vector rec = Segment.recordSegment("base64://AAAA");
        check("语音段 type = record",
                "record".equals(Json.str(Json.map(rec.elementAt(0)), "type")));
        check("语音段 file 保留 base64 前缀",
                "base64://AAAA".equals(Json.str(Json.map(Json.map(rec.elementAt(0)), "data"),
                        "file")));
        Vector vid = Segment.videoSegment("base64://AAAA");
        check("视频段 type = video",
                "video".equals(Json.str(Json.map(vid.elementAt(0)), "type")));
        check("视频段 file 保留 base64 前缀",
                "base64://AAAA".equals(Json.str(Json.map(Json.map(vid.elementAt(0)), "data"),
                        "file")));

        Hashtable rep = Segment.replySegment("999");
        check("reply 段 type = reply", "reply".equals(Json.str(rep, "type")));
        check("reply 段 id 保留", "999".equals(Json.str(Json.map(rep, "data"), "id")));
        Vector nodeContent = Segment.textSegments("合并内容");
        Hashtable node = Segment.nodeSegment(12345L, "昵称", nodeContent);
        check("node 段 type = node", "node".equals(Json.str(node, "type")));
        check("node user_id 保留", Json.lng(Json.map(node, "data"), "user_id") == 12345L);
        check("node nickname 保留", "昵称".equals(Json.str(Json.map(node, "data"), "nickname")));
        check("node content 是消息段数组",
                Json.vec(Json.map(node, "data"), "content") == nodeContent);

        Vector mentions = new Vector();
        mentions.addElement(new Segment.Mention("@小明", 20002L));
        Vector mixed = Segment.textWithMentions("hi @小明 there", mentions);
        check("提及组装 3 段", mixed.size() == 3);
        check("文字前段", "text".equals(Json.str(Json.map(mixed.elementAt(0)), "type")));
        check("中间是 at 段", "at".equals(Json.str(Json.map(mixed.elementAt(1)), "type"))
                && "20002".equals(Json.str(Json.map(Json.map(mixed.elementAt(1)), "data"), "qq")));
        check("文字后段", "text".equals(Json.str(Json.map(mixed.elementAt(2)), "type")));
        Vector only = Segment.textWithMentions("@小明 ", mentions);
        check("只有提及时只有一个 at 段", only.size() == 1
                && "at".equals(Json.str(Json.map(only.elementAt(0)), "type")));
        Vector no = Segment.textWithMentions("@小明2 hi", mentions);
        check("前缀相同不误命中", no.size() == 1
                && "text".equals(Json.str(Json.map(no.elementAt(0)), "type")));
    }

    // ---- 4. 私聊消息 ----
    private static void testPrivateMessage() {
        System.out.println("[4] 私聊消息事件");
        String s = "{\"post_type\":\"message\",\"message_type\":\"private\","
                + "\"time\":1735000000,\"self_id\":10001,\"message_id\":999,\"message_seq\":123456,"
                + "\"user_id\":20002,"
                + "\"sender\":{\"user_id\":20002,\"nickname\":\"Tom\"},"
                + "\"message\":[{\"type\":\"text\",\"data\":{\"text\":\"在吗\"}}]}";
        EventParser.Parsed p = EventParser.parse(parse(s), 10001L);
        check("kind = MESSAGE", p.kind == EventParser.KIND_MESSAGE);
        check("会话键 = u20002", "u20002".equals(p.key));
        check("不是自己发的", !p.self);
        check("文本 = 在吗", "在吗".equals(p.message.text));
        check("message_id 保留", "999".equals(p.message.id));
        check("message_seq 保留", p.message.seq == 123456L);
        check("时间保留", p.message.time == 1735000000L);
        check("群聊 sender 为空(私聊不显示)", p.message.sender == null);
        check("私聊 senderId 快照保留", p.message.senderId == 20002L);
    }

    // ---- 5. 群聊消息 ----
    private static void testGroupMessage() {
        System.out.println("[5] 群聊消息事件(要标出发言者)");
        String s = "{\"post_type\":\"message\",\"message_type\":\"group\","
                + "\"self_id\":10001,\"message_id\":1000,\"group_id\":55501,"
                + "\"user_id\":20002,"
                + "\"sender\":{\"user_id\":20002,\"nickname\":\"Tom\",\"card\":\"群名片\"},"
                + "\"message\":[{\"type\":\"text\",\"data\":{\"text\":\"大家好\"}}]}";
        EventParser.Parsed p = EventParser.parse(parse(s), 10001L);
        check("会话键 = g55501", "g55501".equals(p.key));
        check("发言者取群名片", "群名片".equals(p.senderName));
        check("Message 带 sender", "群名片".equals(p.message.sender));
        check("Message 带 senderId", p.message.senderId == 20002L);
        check("不是自己发的", !p.self);
    }

    // ---- 6. message_sent(别的终端发的) ----
    private static void testMessageSent() {
        System.out.println("[6] message_sent 不能被吞掉(HANDOVER §6-1)");
        String s = "{\"post_type\":\"message_sent\",\"message_type\":\"private\","
                + "\"self_id\":10001,\"user_id\":10001,\"target_id\":20002,"
                + "\"message_id\":1001,"
                + "\"sender\":{\"user_id\":10001,\"nickname\":\"我\"},"
                + "\"message\":[{\"type\":\"text\",\"data\":{\"text\":\"电脑上发的\"}}]}";
        EventParser.Parsed p = EventParser.parse(parse(s), 10001L);
        check("被识别为消息事件", p.kind == EventParser.KIND_MESSAGE);
        check("标记为自己发的", p.self);
        check("会话键跟的是 target_id,不是自己",
                "u20002".equals(p.key));
        check("文本保留", "电脑上发的".equals(p.message.text));
    }

    // ---- 7. 撤回 ----
    private static void testRecall() {
        System.out.println("[7] 撤回通知");
        String s = "{\"post_type\":\"notice\",\"notice_type\":\"group_recall\","
                + "\"group_id\":55501,\"user_id\":20002,\"message_id\":999}";
        EventParser.Parsed p = EventParser.parse(parse(s), 10001L);
        check("kind = NOTICE", p.kind == EventParser.KIND_NOTICE);
        check("撤回的 message_id = 999", "999".equals(p.recallId));
        check("会话键 = g55501", "g55501".equals(p.key));
    }

    // ---- 8. 戳一戳 ----
    private static void testPoke() {
        System.out.println("[8] 戳一戳/通知");
        String s = "{\"post_type\":\"notice\",\"notice_type\":\"notify\","
                + "\"sub_type\":\"poke\",\"group_id\":55501,"
                + "\"user_id\":20002,\"target_id\":10001,"
                + "\"sender\":{\"user_id\":20002,\"nickname\":\"Tom\"}}";
        EventParser.Parsed p = EventParser.parse(parse(s), 10001L);
        check("kind = NOTICE", p.kind == EventParser.KIND_NOTICE);
        check("有系统行文案", p.noticeText != null && p.noticeText.length() > 0);
        check("文案里点出是谁", p.noticeText != null && p.noticeText.indexOf("Tom") >= 0);
        check("文案说明是戳", p.noticeText != null && p.noticeText.indexOf("戳") >= 0);
    }

    // ---- 9. 心跳 ----
    private static void testHeartbeat() {
        System.out.println("[9] meta_event 心跳");
        String s = "{\"post_type\":\"meta_event\",\"meta_event_type\":\"heartbeat\","
                + "\"interval\":30000,"
                + "\"status\":{\"online\":true,\"good\":true}}";
        EventParser.Parsed p = EventParser.parse(parse(s), 10001L);
        check("kind = META", p.kind == EventParser.KIND_META);
        check("interval = 30000", p.heartbeatMs == 30000);
        check("online = true", p.metaOnline);
        check("good = true", p.metaGood);
        check("Presence 推导为 ONLINE",
                Presence.fromStatus(p.metaOnline, p.metaGood) == Presence.ONLINE);
    }

    // ---- 9b. 历史条目(没有 post_type) ----
    private static void testHistoryEntry() {
        System.out.println("[9b] get_group_msg_history 的历史条目");
        // 历史条目没有 post_type,只有 message_type + sender + message
        String s = "{\"message_type\":\"group\",\"self_id\":10001,"
                + "\"message_id\":555,\"group_id\":55501,\"user_id\":20002,"
                + "\"time\":1700000000,"
                + "\"sender\":{\"user_id\":20002,\"nickname\":\"Tom\"},"
                + "\"message\":[{\"type\":\"text\",\"data\":{\"text\":\"旧消息\"}}]}";
        EventParser.Parsed p = EventParser.parse(parse(s), 10001L);
        check("仍被识别为消息", p.kind == EventParser.KIND_MESSAGE);
        check("会话键 = g55501", "g55501".equals(p.key));
        check("文本 = 旧消息", p.message != null && "旧消息".equals(p.message.text));
        check("message_id 保留", p.message != null && "555".equals(p.message.id));
        check("时间保留", p.message != null && p.message.time == 1700000000L);

        String own = "{\"message_type\":\"group\",\"self_id\":10001,"
                + "\"message_id\":556,\"group_id\":55501,\"user_id\":10001,"
                + "\"time\":1700000001,"
                + "\"sender\":{\"user_id\":10001,\"nickname\":\"我\"},"
                + "\"message\":[{\"type\":\"text\",\"data\":{\"text\":\"我自己说的\"}}]}";
        EventParser.Parsed ownP = EventParser.parse(parse(own), 10001L);
        check("历史里自己的群消息标为 me", ownP.message != null && ownP.message.me);
    }

    // ---- 9c. 原始段/发送者快照/事件元数据 ----
    private static void testMessageMeta() {
        System.out.println("[9c] 原始消息段与发送者快照");
        String s = "{\"post_type\":\"message\",\"message_type\":\"group\",\"sub_type\":\"normal\","
                + "\"self_id\":10001,\"message_id\":1200,\"group_id\":55501,\"user_id\":20002,"
                + "\"time\":1735000000,\"font\":0,\"message_format\":\"array\","
                + "\"raw_message\":\"[CQ:reply,id=999] 看这个 [CQ:face,id=178]\","
                + "\"sender\":{\"user_id\":20002,\"nickname\":\"Tom\",\"card\":\"汤姆\","
                + "\"role\":\"admin\",\"level\":\"5\",\"title\":\"群头衔\"},"
                + "\"anonymous\":{\"id\":\"a1\",\"name\":\"匿名\",\"flag\":\"f1\"},"
                + "\"message\":[{\"type\":\"reply\",\"data\":{\"id\":\"999\"}},"
                + "{\"type\":\"at\",\"data\":{\"qq\":\"10001\"}},"
                + "{\"type\":\"text\",\"data\":{\"text\":\" 看这个 \"}},"
                + "{\"type\":\"face\",\"data\":{\"id\":\"178\"}},"
                + "{\"type\":\"image\",\"data\":{\"file\":\"a.jpg\",\"url\":\"http://x/a.jpg\"}}]}";
        EventParser.Parsed p = EventParser.parse(parse(s), 10001L);
        Message m = p.message;
        check("rawSegments 保留全部 5 段", m.rawSegments != null && m.rawSegments.size() == 5);
        check("rawSegments 保留 reply id",
                m.rawSegments != null
                        && "999".equals(Json.str(Json.map(m.rawSegments.elementAt(0), "data"), "id")));
        check("replyId 从原始段解析", Segment.replyId(m.rawSegments) == 999L);
        Vector negReply = Json.vec(Json.parse("[{\"type\":\"reply\",\"data\":{\"id\":-42}}]"));
        check("replyId 支持负编号", Segment.replyId(negReply) == -42L);
        check("sender 昵称快照", "Tom".equals(m.senderNickname));
        check("sender 群名片快照", "汤姆".equals(m.senderCard));
        check("sender role 快照", "admin".equals(m.senderRole));
        check("sender level 快照", "5".equals(m.senderLevel));
        check("sender title 快照", "群头衔".equals(m.senderTitle));
        check("匿名快照", "匿名".equals(m.anonymousName));
        check("匿名消息的显示名", "匿名:匿名".equals(m.sender));
        check("匿名消息不信原 senderId", m.senderId == 0);
        check("事件级元数据", "normal".equals(m.subType) && "group".equals(m.messageType)
                && "array".equals(m.messageFormat) && m.font == 0);
        check("raw_message 快照", m.rawMessage.indexOf("CQ:reply") >= 0);
        check("显示文本仍是渲染文本", m.text.indexOf("看这个") >= 0 && m.text.indexOf("[图片]") >= 0);

        Vector special = Json.vec(Json.parse("["
                + "{\"type\":\"share\",\"data\":{\"title\":\"分享标题\"}},"
                + "{\"type\":\"music\",\"data\":{\"title\":\"音乐名\"}},"
                + "{\"type\":\"json\",\"data\":{\"prompt\":\"卡片摘要\"}}]"));
        String st = Segment.toText(special);
        check("share 显示标题", st.indexOf("[分享:分享标题]") >= 0);
        check("music 显示标题", st.indexOf("[音乐:音乐名]") >= 0);
        check("json 显示摘要", st.indexOf("[卡片:卡片摘要]") >= 0);
        Vector fsegs = Json.vec(Json.parse("[{\"type\":\"forward\",\"data\":{\"id\":\"abc\"}}]"));
        check("forwardId 提取", "abc".equals(Segment.forwardId(fsegs)));
        String fjson = "{\"messages\":[{\"type\":\"node\",\"data\":{\"nickname\":\"A\","
                + "\"user_id\":1001,\"time\":1700000000,"
                + "\"content\":[{\"type\":\"text\",\"data\":{\"text\":\"你好\"}}]}},"
                + "{\"type\":\"node\",\"data\":{\"nickname\":\"B\","
                + "\"message\":[{\"type\":\"face\",\"data\":{\"id\":\"14\"}}]}}]}";
        Vector fentries = EventParser.forwardEntries(parse(fjson), 50);
        check("forwardEntries 两条", fentries.size() == 2);
        ForwardEntry fe0 = (ForwardEntry) fentries.elementAt(0);
        check("forwardEntries 解析 name", "A".equals(fe0.name));
        check("forwardEntries 解析 user_id/time", fe0.userId == 1001
                && fe0.time == 1700000000);
        check("forwardEntries 解析 content", "你好".equals(fe0.text));
        check("forwardEntries 兼容 message", ((ForwardEntry) fentries.elementAt(1)).text.indexOf("[微笑]") >= 0);
        check("forwardTitle 取首个昵称", "A的聊天记录".equals(EventParser.forwardTitle(parse(fjson))));
        check("forwardMessageCount 统计 node 数", EventParser.forwardMessageCount(parse(fjson)) == 2);
        check("forwardTitle 截断提示", EventParser.forwardTitle(parse(fjson), 1)
                .indexOf("前1/共2条") >= 0);
        String nestedJson = "{\"messages\":[{\"type\":\"node\",\"data\":{\"nickname\":\"A\","
                + "\"message\":[{\"type\":\"text\",\"data\":{\"text\":\"外层\"}},"
                + "{\"type\":\"forward\",\"data\":{\"content\":[{\"type\":\"node\","
                + "\"data\":{\"nickname\":\"C\",\"message\":[{\"type\":\"text\","
                + "\"data\":{\"text\":\"内层\"}}]}}]}}]}}]}";
        Vector nestedEntries = EventParser.forwardEntries(parse(nestedJson), 50);
        check("nested 外层一条", nestedEntries.size() == 1);
        ForwardEntry nestedOuter = (ForwardEntry) nestedEntries.elementAt(0);
        check("nested 正文不含 [聊天记录]", "外层".equals(nestedOuter.text));
        check("nested 保留内层", nestedOuter.nested != null && nestedOuter.nested.size() == 1);
        check("nested 内层正文", "内层".equals(((ForwardEntry) nestedOuter.nested.elementAt(0)).text));
        String cardRaw = "{\"app\":\"com.tencent.multimsg\",\"meta\":{\"detail\":{\"resid\":\"res123\","
                + "\"source\":\"群聊的聊天记录\",\"summary\":\"查看2条转发消息\"}}}";
        Hashtable jsonSeg = new Hashtable();
        jsonSeg.put("type", "json");
        Hashtable jsonData = new Hashtable();
        jsonData.put("data", cardRaw);
        jsonSeg.put("data", jsonData);
        Vector cardContent = new Vector();
        cardContent.addElement(jsonSeg);
        Hashtable cardNodeData = new Hashtable();
        cardNodeData.put("nickname", "A");
        cardNodeData.put("message", cardContent);
        Hashtable cardNode = new Hashtable();
        cardNode.put("type", "node");
        cardNode.put("data", cardNodeData);
        Vector cardNodes = new Vector();
        cardNodes.addElement(cardNode);
        Hashtable cardRoot = new Hashtable();
        cardRoot.put("messages", cardNodes);
        Vector cardEntries = EventParser.forwardEntries(cardRoot, 50);
        check("multimsg 卡片一条", cardEntries.size() == 1);
        ForwardEntry cardEntry = (ForwardEntry) cardEntries.elementAt(0);
        check("multimsg 提取 resid", "res123".equals(cardEntry.nestedCardId));
        check("multimsg 标题/摘要", "群聊的聊天记录".equals(cardEntry.nestedCardTitle)
                && "查看2条转发消息".equals(cardEntry.nestedCardSummary));
        check("multimsg 不混入 [卡片消息]", cardEntry.text.length() == 0);
        String xmlRaw = "<?xml version=\"1.0\"?><msg serviceID=\"35\" action=\"viewMultiMsg\""
                + " brief=\"[聊天记录]\" m_fileName=\"f\" m_resid=\"\" tSum=\"2\">"
                + "<item><title>群聊的聊天记录</title><summary>查看2条转发消息</summary></item></msg>";
        Hashtable xmlSeg = new Hashtable();
        xmlSeg.put("type", "xml");
        Hashtable xmlData = new Hashtable();
        xmlData.put("xml", xmlRaw);
        xmlSeg.put("data", xmlData);
        Vector xmlContent = new Vector();
        xmlContent.addElement(xmlSeg);
        Hashtable xmlNodeData = new Hashtable();
        xmlNodeData.put("nickname", "A");
        xmlNodeData.put("message", xmlContent);
        Hashtable xmlNode = new Hashtable();
        xmlNode.put("type", "node");
        xmlNode.put("data", xmlNodeData);
        Vector xmlNodes = new Vector();
        xmlNodes.addElement(xmlNode);
        Hashtable xmlRoot = new Hashtable();
        xmlRoot.put("messages", xmlNodes);
        Vector xmlEntries = EventParser.forwardEntries(xmlRoot, 50);
        check("viewMultiMsg 卡片一条", xmlEntries.size() == 1);
        ForwardEntry xmlEntry = (ForwardEntry) xmlEntries.elementAt(0);
        check("viewMultiMsg 标题", "群聊的聊天记录".equals(xmlEntry.nestedCardTitle));
        check("viewMultiMsg 无 resid", xmlEntry.nestedCardId == null || xmlEntry.nestedCardId.length() == 0);
        check("viewMultiMsg 不混入 [卡片消息]", xmlEntry.text.length() == 0);
        Hashtable fwdSeg = new Hashtable();
        fwdSeg.put("type", "forward");
        Hashtable fwdData = new Hashtable();
        fwdData.put("id", "resX");
        fwdSeg.put("data", fwdData);
        Vector fwdContent = new Vector();
        fwdContent.addElement(fwdSeg);
        Hashtable fwdNodeData = new Hashtable();
        fwdNodeData.put("nickname", "A");
        fwdNodeData.put("message", fwdContent);
        Hashtable fwdNode = new Hashtable();
        fwdNode.put("type", "node");
        fwdNode.put("data", fwdNodeData);
        Vector fwdNodes = new Vector();
        fwdNodes.addElement(fwdNode);
        Hashtable fwdRoot = new Hashtable();
        fwdRoot.put("messages", fwdNodes);
        Vector idEntries = EventParser.forwardEntries(fwdRoot, 50);
        check("纯 forward id 成卡片", idEntries.size() == 1
                && "resX".equals(((ForwardEntry) idEntries.elementAt(0)).nestedCardId));
        check("纯 forward id 无正文", ((ForwardEntry) idEntries.elementAt(0)).text.length() == 0);
        Vector twoImgs = Json.vec(Json.parse("["
                + "{\"type\":\"image\",\"data\":{\"url\":\"http://x/1.jpg\"}},"
                + "{\"type\":\"text\",\"data\":{\"text\":\"中间\"}},"
                + "{\"type\":\"image\",\"data\":{\"file\":\"http://x/2.png\"}}]"));
        check("imageUrls 取两张直链", Segment.imageUrls(twoImgs, 4).size() == 2);
        check("多图正文去掉图片占位", "中间".equals(Segment.textWithoutImages(twoImgs)));
        String multiEv = "{\"post_type\":\"message\",\"message_type\":\"group\","
                + "\"self_id\":10001,\"message_id\":1500,\"group_id\":55501,\"user_id\":20002,"
                + "\"message\":[{\"type\":\"image\",\"data\":{\"url\":\"http://x/1.jpg\"}},"
                + "{\"type\":\"text\",\"data\":{\"text\":\"和\"}},"
                + "{\"type\":\"image\",\"data\":{\"url\":\"http://x/2.jpg\"}}]}";
        Message mm = EventParser.parse(parse(multiEv), 10001L).message;
        check("多图消息建立 mediaParts", mm.mediaParts != null && mm.mediaParts.size() == 2);
        check("单图不建 mediaParts", m.rawSegments != null && m.mediaParts == null);

        Message local = new Message("本地", true);
        local.senderNickname = "旧名字";
        local.fillMetaFrom(m);
        check("合并补齐 rawSegments", local.rawSegments == m.rawSegments);
        check("合并不覆盖已有 nickname", "旧名字".equals(local.senderNickname));
        check("合并补齐 role", "admin".equals(local.senderRole));
        check("合并不改文本", "本地".equals(local.text));

        StringBuffer sb = new StringBuffer("[");
        for (int i = 0; i < Message.MAX_RAW_SEGMENTS + 1; i++) {
            if (i > 0) {
                sb.append(',');
            }
            sb.append("{\"type\":\"text\",\"data\":{\"text\":\"x\"}}");
        }
        sb.append(']');
        String big = "{\"post_type\":\"message\",\"message_type\":\"private\","
                + "\"self_id\":10001,\"message_id\":1300,\"user_id\":20002,"
                + "\"message\":" + sb.toString() + "}";
        Message bm = EventParser.parse(parse(big), 10001L).message;
        check("超过上限不保留 rawSegments", bm.rawSegments == null && bm.rawSegmentsTruncated);
        StringBuffer longText = new StringBuffer();
        for (int i = 0; i < 33000; i++) {
            longText.append('x');
        }
        String charEv = "{\"post_type\":\"message\",\"message_type\":\"private\","
                + "\"self_id\":10001,\"message_id\":1301,\"user_id\":20002,"
                + "\"message\":[{\"type\":\"reply\",\"data\":{\"id\":-1}},"
                + "{\"type\":\"forward\",\"data\":{\"id\":\"resBudget\"}},"
                + "{\"type\":\"text\",\"data\":{\"text\":\""
                + longText.toString() + "\"}}]}";
        Message cm = EventParser.parse(parse(charEv), 10001L).message;
        check("rawSegments 字符预算保留元数据", cm.rawSegments == null
                && cm.rawSegmentsTruncated && cm.replyId == -1L
                && "resBudget".equals(cm.forwardId));
        Vector longSegs = new Vector();
        for (int i = 0; i < 33; i++) {
            longSegs.addElement("s" + i);
        }
        Hashtable getMsgData = new Hashtable();
        getMsgData.put("message", longSegs);
        Vector direct = EventParser.rawMessageSegments(getMsgData);
        check("get_msg 直取 33 段", direct != null && direct.size() == 33);
        check("get_msg 无 message 返回 null", EventParser.rawMessageSegments(new Hashtable()) == null);
    }

    // ---- 10. 好友持久化 ----
    private static void testFriendCodec() {
        System.out.println("[10] Friend 行编解码(含制表符/换行注入)");
        Friend f = new Friend(2147483648L, Friend.KIND_PRIVATE, "带\t制表符的昵称");
        f.remark = "备注\n带换行";
        f.category = "同事";
        String line = f.toLine();
        check("行里不含裸制表符造成多列", line.split("\t").length == 5);
        Friend back = Friend.fromLine(line);
        check("往返 id", back != null && back.id == 2147483648L);
        check("往返 kind", back != null && back.kind == Friend.KIND_PRIVATE);
        check("往返名字(制表符还原)", back != null
                && "带\t制表符的昵称".equals(back.name));
        check("往返备注(换行还原)", back != null && "备注\n带换行".equals(back.remark));
        check("往返分组", back != null && "同事".equals(back.category));
    }

    // ---- 11. 群持久化 ----
    private static void testGroupCodec() {
        System.out.println("[11] Group 行编解码");
        Group g = new Group(300000001L, "技术\t交流群", 12);
        Group back = Group.fromLine(g.toLine());
        check("往返群号", back != null && back.groupId == 300000001L);
        check("往返群名", back != null && "技术\t交流群".equals(back.groupName));
        check("往返人数", back != null && back.memberCount == 12);
        check("转成 Friend 后 kind = GROUP",
                back != null && back.toFriend().kind == Friend.KIND_GROUP);
    }

    // ---- 12. 群成员 ----
    private static void testGroupMember() {
        System.out.println("[12] 群成员模型");
        GroupMember m = GroupMember.fromMap(parse("{\"user_id\":42,"
                + "\"nickname\":\"昵称\",\"card\":\"群名片\","
                + "\"role\":\"admin\",\"title\":\"头衔\","
                + "\"level\":\"100\",\"join_time\":123}"));
        check("成员 id", m != null && m.userId == 42L);
        check("群名片优先显示", m != null && "群名片".equals(m.displayName()));
        check("成员角色映射", m != null && "管理员".equals(m.roleLabel()));
        check("头衔/等级/入群时间", m != null && "头衔".equals(m.title)
                && "100".equals(m.level) && m.joinTime == 123L);
        GroupMember plain = GroupMember.fromMap(parse("{\"user_id\":43,"
                + "\"nickname\":\"纯昵称\",\"role\":\"member\"}"));
        check("无名片退回昵称", plain != null
                && "纯昵称".equals(plain.displayName())
                && "成员".equals(plain.roleLabel()));
        check("无 user_id 丢弃", GroupMember.fromMap(parse("{\"nickname\":\"x\"}")) == null);
    }

    // ---- 13. 会话键 ----
    private static void testKeys() {
        System.out.println("[12] 会话键 u/g");
        check("私聊键", "u123".equals(Friend.key(123L, Friend.KIND_PRIVATE)));
        check("群键", "g456".equals(Friend.key(456L, Friend.KIND_GROUP)));
        check("解析 id", Friend.idOf("g456") == 456L);
        check("解析 kind", Friend.kindOf("g456") == Friend.KIND_GROUP);
        check("私聊 kind", Friend.kindOf("u456") == Friend.KIND_PRIVATE);
        check("越界键不炸", Friend.idOf("uabc") == 0L);
        check("占位名带出号", Friend.placeholderName("g789").indexOf("789") >= 0);
        check("合法键", Friend.isValidKey("u123") && Friend.isValidKey("g456"));
        check("零编号/错前缀非法", !Friend.isValidKey("u0") && !Friend.isValidKey("x1")
                && !Friend.isValidKey("u-1") && !Friend.isValidKey(null));
    }
}
