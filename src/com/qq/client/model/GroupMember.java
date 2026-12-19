package com.qq.client.model;

import java.util.Hashtable;

import com.qq.client.net.Json;

/**
 * 群成员资料(来自 get_group_member_list / get_group_member_info)。
 *
 * 这是只读展示模型,不落盘;流程只在 Session 的 HTTP 回调里构造,再经
 * EVT_GROUP_MEMBERS / EVT_GROUP_MEMBER_INFO 交给 UI。群名片(card)优先
 * 作为展示名,空时退回昵称;群主/管理员/成员是 OneBot 的原值映射。
 */
public final class GroupMember {

    public final long userId;
    public final String nickname;
    public final String card;
    public final String role;
    public final String title;
    public final String level;
    public final long joinTime;

    public GroupMember(long userId, String nickname, String card, String role,
                       String title, String level, long joinTime) {
        this.userId = userId;
        this.nickname = nickname == null ? "" : nickname;
        this.card = card == null ? "" : card;
        this.role = role == null ? "" : role;
        this.title = title == null ? "" : title;
        this.level = level == null ? "" : level;
        this.joinTime = joinTime;
    }

    /** 从 OneBot 的成员对象解析;没有有效 user_id 时返回 null,不造占位成员。 */
    public static GroupMember fromMap(Object value) {
        Hashtable h = Json.map(value);
        if (h == null) {
            return null;
        }
        long id = Json.lng(h, "user_id");
        if (id == 0L) {
            return null;
        }
        return new GroupMember(id, Json.str(h, "nickname"), Json.str(h, "card"),
                Json.str(h, "role"), Json.str(h, "title"), Json.str(h, "level"),
                Json.lng(h, "join_time"));
    }

    /** 群成员宫格/资料卡显示名:群名片优先。 */
    public String displayName() {
        return card.length() > 0 ? card : nickname;
    }

    /** 群角色中文名;未知角色保留协议端原文。 */
    public String roleLabel() {
        if ("owner".equals(role)) {
            return "群主";
        }
        if ("admin".equals(role)) {
            return "管理员";
        }
        if ("member".equals(role)) {
            return "成员";
        }
        return role.length() > 0 ? role : "成员";
    }
}
