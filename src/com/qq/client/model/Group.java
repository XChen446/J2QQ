package com.qq.client.model;

/**
 * 群(get_group_list 的一条)。
 *
 * 只做"群列表"这一件事:会话本身用 Friend(kind=GROUP) 表示。
 * 分开是因为两者的生命周期不同 —— 群列表是登录时拉一次的全量数据,
 * 会话是随消息按需创建的。
 */
public class Group {

    public long groupId;
    public String groupName;
    public int memberCount;

    public Group(long groupId, String groupName, int memberCount) {
        this.groupId = groupId;
        this.groupName = groupName == null ? "" : groupName;
        this.memberCount = memberCount;
    }

    public Friend toFriend() {
        Friend f = new Friend(groupId, Friend.KIND_GROUP, groupName);
        return f;
    }

    /** 一行文本(写 RMS 用),字段间用制表符,群名里的控制字符由 Friend 的同款转义处理 */
    public String toLine() {
        return groupId + "\t" + memberCount + "\t" + toFriend().toLine();
    }

    public static Group fromLine(String line) {
        if (line == null) {
            return null;
        }
        int t1 = line.indexOf('\t');
        if (t1 < 0) {
            return null;
        }
        int t2 = line.indexOf('\t', t1 + 1);
        if (t2 < 0) {
            return null;
        }
        try {
            long id = Long.parseLong(line.substring(0, t1));
            int mc = Integer.parseInt(line.substring(t1 + 1, t2));
            Friend f = Friend.fromLine(line.substring(t2 + 1));
            if (f == null) {
                return null;
            }
            return new Group(id, f.name, mc);
        } catch (Throwable t) {
            return null;
        }
    }
}
