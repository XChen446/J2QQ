package com.qq.client.model;

import java.util.Vector;

/** 空间说说的一级评论(以及服务端内联返回的回复)。 */
public class QzoneComment {
    public long uin;
    public String name = "";
    public long time;
    public String content = "";
    public String commentId = "";
    /** 二级回复所属一级评论；一级评论为空 */
    public String parentCommentId = "";
    public long parentCommentUin;
    public Vector replies = new Vector();
}
