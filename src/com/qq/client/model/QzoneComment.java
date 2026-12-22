package com.qq.client.model;

import java.util.Vector;

/** 空间说说的一级评论(以及服务端内联返回的回复)。 */
public class QzoneComment {
    public long uin;
    public String name = "";
    public long time;
    public String content = "";
    public String commentId = "";
    public Vector replies = new Vector();
}
