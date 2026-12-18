package com.qq.client.model;

import java.util.Vector;

/** get_forward_msg 里的一条 node,供聊天记录只读页展示。 */
public final class ForwardEntry {
    public String name = "";
    public long userId;
    public int time;
    public String text = "";
    /** 这条记录里嵌套的聊天记录；null 表示没有 */
    public Vector nested;
    public String nestedTitle = "";
    /** json/xml 聊天记录卡片的 resid;没有则 null */
    public String nestedCardId;
    public String nestedCardTitle = "";
    public String nestedCardSummary = "";
}
