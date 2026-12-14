package com.qq.client.model;

/**
 * 在线状态。
 *
 * 注意 OneBot 11 的 get_friend_list 只返回 user_id / nickname / remark,没有在线状态,
 * 所以好友的 status 一律是 UNKNOWN;这个类主要服务于"我自己"的状态
 * (来自 get_status 的 online/good)以及界面配色与文案的分支。
 */
public final class Presence {

    public static final int OFFLINE = 0;
    public static final int ONLINE = 1;
    public static final int BUSY = 2;
    public static final int AWAY = 3;
    /** 协议端没有提供(好友列表就是这种情况) */
    public static final int UNKNOWN = 4;

    private Presence() {
    }

    public static String name(int st) {
        if (st == ONLINE) {
            return "在线";
        }
        if (st == BUSY) {
            return "忙碌";
        }
        if (st == AWAY) {
            return "离开";
        }
        if (st == OFFLINE) {
            return "离线";
        }
        return "好友";
    }

    /** 由 get_status 的 online / good 推导 */
    public static int fromStatus(boolean online, boolean good) {
        if (!online) {
            return OFFLINE;
        }
        return good ? ONLINE : AWAY;
    }
}
