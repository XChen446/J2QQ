package com.qq.client.model;

import java.util.Vector;

/** QQ 空间好友动态(get_qzone_feeds)的一条卡片数据。 */
public class QzoneFeed {

    public long uin;
    public String nickname = "";
    public long time;
    public int appid;
    public String key = "";
    public String tid;
    public String content;
    public boolean contentComplete;
    /** 图片 URL；null/空表示没有可提取的正文图片 */
    public Vector images;
    /** -1 表示服务端没有给出 */
    public int likeCount = -1;
    public int commentCount = -1;

    public boolean hasTid() {
        return tid != null && tid.length() > 0;
    }
}
