package com.qq.client.model;

import java.util.Vector;

/**
 * 一条聊天消息(气泡模型)。
 *
 * 从旧的 ChatScreen.Msg 内部类提出来,变成独立的数据类型,
 * 这样它可以在 JDK 上被自测覆盖(事件解析 -> Message 的映射),
 * 也让 ChatScreen 只剩"怎么画"。
 *
 * img 字段声明成 Object 而不是 javax.microedition.lcdui.Image,
 * 是为了让 model 包不依赖 MIDP —— 否则 Message 就没法在桌面 JDK 上跑测试。
 */
public class Message {

    public static final int ST_NORMAL = 0;
    public static final int ST_RECALLED = 1;
    public static final int ST_SYSTEM = 2;
    public static final int ST_SENDING = 3;
    public static final int ST_FAILED = 4;

    public static final int MEDIA_TEXT = 0;
    public static final int MEDIA_IMAGE = 1;
    public static final int MEDIA_FILE = 2;
    /** 语音(OneBot record 段) */
    public static final int MEDIA_VOICE = 3;
    /** 视频(OneBot video 段,或视频文件) */
    public static final int MEDIA_VIDEO = 4;
    /** 普通音频文件(可播放的 file 段) */
    public static final int MEDIA_AUDIO = 5;

    /** 显示文本(图片消息是"[图片]"这类占位文案) */
    public String text;
    /** 是否是我发出的 */
    public boolean me;
    /** 秒级时间戳,0=未知 */
    public long time;
    /** 本地乐观气泡的临时标识;发送确认后清空。id 只放协议的 message_id。 */
    public String localId;
    /** OneBot message_id(字符串形式,用于撤回匹配);null=无 */
    public String id;
    /** OneBot message_seq(历史分页用;协议端可能缺省为 0) */
    public long seq;
    /** ST_* */
    public int state = ST_NORMAL;
    /** MEDIA_* */
    public int media = MEDIA_TEXT;
    public String mediaUrl;
    /** 语音 record 段的协议端引用(传给 get_record,不直接下载) */
    public String recordRef;
    /** 0 未加载 / 1 加载中 / 2 已加载 / 3 失败 */
    public int imgState;
    public int imgW;
    public int imgH;
    /** 已解码的图片(javax.microedition.lcdui.Image) */
    public Object img;
    /** 原始字节是 GIF(仅内存标记;GIF 首帧也按普通静态 Image 画) */
    public boolean gif;
    public String failWhy;
    /** 群聊里发言者的显示名;私聊为空 */
    public String sender;
    /** 群聊里发言者的 QQ 号 */
    public long senderId;

    /** 原始 OneBot message 消息段数组(解析结果的引用,不整份拷贝事件) */
    public Vector rawSegments;
    /** 原始段超过单条上限,故意不保留;需要时按 message_id 走 get_msg */
    public boolean rawSegmentsTruncated;
    /** 原始段被预算裁掉时仍保留的可展示元数据 */
    public long replyId;
    public String forwardId;
    public String mediaCaption = "";
    /** 单条消息最多保留 32 段:按 500 条/24 页的内存预算守住上限 */
    public static final int MAX_RAW_SEGMENTS = 32;
    /** 单条消息原始段树最多保留约 32K 字符,防止超长文本/嵌套子树占住内存 */
    public static final int MAX_RAW_SEGMENT_CHARS = 32768;

    /** 多图消息里的单个图片槽(只用于 image 段多于 1 条时) */
    public static final class MediaPart {
        public String url;
        /** 0 未加载 / 1 加载中 / 2 已加载 / 3 失败 */
        public int state;
        public int width;
        public int height;
        public Object image;
        public boolean gif;
    }

    /** 多于一张图片时的媒体槽;单图仍用 media/mediaUrl/img 那套 */
    public Vector mediaParts;
    public static final int MAX_MEDIA_PARTS = 4;

    /** sender 快照(尽力提供;匿名消息不可信)。私聊也保留,显示名仍用 sender。 */
    public String senderNickname;
    public String senderCard;
    public String senderRole;
    public String senderLevel;
    public String senderTitle;

    /** 事件级元数据(按需保留,供展示与后续动作使用) */
    public String subType;
    public String messageType;
    public String rawMessage;
    public int font;
    public String messageFormat;
    public String anonymousId;
    public String anonymousName;
    public String anonymousFlag;

    public Message(String text, boolean me) {
        this.text = text == null ? "" : text;
        this.me = me;
    }

    /**
     * 用另一条同编号消息补齐本条缺少的原始段/发送者快照/事件元数据。
     * 不覆盖已有文本与显示字段:本地乐观气泡先显示,回显后只补协议侧信息。
     */
    public void fillMetaFrom(Message src) {
        if (src == null) {
            return;
        }
        if (src.rawSegments != null) {
            rawSegments = src.rawSegments;
            rawSegmentsTruncated = false;
        } else if (rawSegments == null && src.rawSegmentsTruncated) {
            rawSegmentsTruncated = true;
        }
        if (replyId == 0L && src.replyId != 0L) {
            replyId = src.replyId;
        }
        if (blank(forwardId) && !blank(src.forwardId)) {
            forwardId = src.forwardId;
        }
        if (blank(mediaCaption) && !blank(src.mediaCaption)) {
            mediaCaption = src.mediaCaption;
        }
        if (blank(recordRef) && !blank(src.recordRef)) {
            recordRef = src.recordRef;
        }
        if (media == MEDIA_VOICE && blank(mediaUrl) && !blank(src.mediaUrl)) {
            mediaUrl = src.mediaUrl;
        }
        if (blank(senderNickname) && !blank(src.senderNickname)) {
            senderNickname = src.senderNickname;
        }
        if (blank(senderCard) && !blank(src.senderCard)) {
            senderCard = src.senderCard;
        }
        if (blank(senderRole) && !blank(src.senderRole)) {
            senderRole = src.senderRole;
        }
        if (blank(senderLevel) && !blank(src.senderLevel)) {
            senderLevel = src.senderLevel;
        }
        if (blank(senderTitle) && !blank(src.senderTitle)) {
            senderTitle = src.senderTitle;
        }
        if (blank(subType) && !blank(src.subType)) {
            subType = src.subType;
        }
        if (blank(messageType) && !blank(src.messageType)) {
            messageType = src.messageType;
        }
        if (blank(rawMessage) && !blank(src.rawMessage)) {
            rawMessage = src.rawMessage;
        }
        if (font == 0 && src.font != 0) {
            font = src.font;
        }
        if (blank(messageFormat) && !blank(src.messageFormat)) {
            messageFormat = src.messageFormat;
        }
        if (blank(anonymousId) && !blank(src.anonymousId)) {
            anonymousId = src.anonymousId;
        }
        if (blank(anonymousName) && !blank(src.anonymousName)) {
            anonymousName = src.anonymousName;
        }
        if (blank(anonymousFlag) && !blank(src.anonymousFlag)) {
            anonymousFlag = src.anonymousFlag;
        }
    }

    private static boolean blank(String s) {
        return s == null || s.length() == 0;
    }

    public Message system(String t) {
        this.text = t;
        this.state = ST_SYSTEM;
        return this;
    }

    /** 会话列表预览用:系统行和撤回行不该当预览 */
    public boolean countable() {
        return state != ST_SYSTEM && state != ST_RECALLED
                && text != null && text.length() > 0;
    }
}
