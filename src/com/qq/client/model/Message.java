package com.qq.client.model;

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

    public Message(String text, boolean me) {
        this.text = text == null ? "" : text;
        this.me = me;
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
