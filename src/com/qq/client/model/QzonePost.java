package com.qq.client.model;

import java.util.Vector;

/** 自己空间说说列表(get_qzone_msg_list)的一条。 */
public class QzonePost {
    public String tid = "";
    public String content = "";
    public long time;
    public int commentNum;
    public boolean isPrivate;
    public Vector images = new Vector();
}
