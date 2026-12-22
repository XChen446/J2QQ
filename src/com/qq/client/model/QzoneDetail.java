package com.qq.client.model;

import java.util.Vector;

/** get_qzone_msg_detail 的结果(正文和一级评论)。 */
public class QzoneDetail {
    public String tid = "";
    public String content = "";
    public int commentNum;
    public Vector comments = new Vector();
}
