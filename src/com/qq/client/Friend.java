package com.qq.client;

/** 好友模型:账号、在线状态、未读消息数、QQ 号(桥接模式,用于加载头像) */
public class Friend {

    public String name;
    public int status = com.qq.client.net.Protocol.ST_OFFLINE;
    public int unread = 0;
    public int kind = 0; // 0 私聊好友 / 1 群
    public long qq = 0;  // 桥接模式下的 QQ 号/群号,0=无(私服模式)

    public Friend(String name) {
        this.name = name;
    }
}
