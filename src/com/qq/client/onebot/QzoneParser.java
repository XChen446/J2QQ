package com.qq.client.onebot;

import java.util.Hashtable;
import java.util.Vector;

import com.qq.client.model.QzoneComment;
import com.qq.client.model.QzoneDetail;
import com.qq.client.model.QzoneFeed;
import com.qq.client.model.QzoneFeedPage;
import com.qq.client.model.QzonePost;
import com.qq.client.model.QzonePostPage;
import com.qq.client.model.QzoneProfile;
import com.qq.client.model.QzoneRawFeed;
import com.qq.client.net.Json;

/** SnowLuma QZone action 返回值的轻量模型转换。 */
public final class QzoneParser {

    private QzoneParser() {
    }

    public static QzoneFeedPage parseFeeds(Object data) {
        QzoneFeedPage page = new QzoneFeedPage();
        Hashtable d = Json.map(data);
        if (d == null) {
            return page;
        }
        Vector arr = Json.vec(d, "feeds");
        for (int i = 0; arr != null && i < arr.size(); i++) {
            Hashtable h = Json.map(arr.elementAt(i));
            if (h == null) {
                continue;
            }
            QzoneFeed f = new QzoneFeed();
            f.uin = Json.lng(h, "uin", 0);
            f.nickname = Json.str(h, "nickname");
            f.time = Json.lng(h, "time", 0);
            f.appid = Json.integer(h, "appid", 0);
            f.key = Json.str(h, "key");
            f.tid = Json.str(h, "tid");
            f.content = Json.str(h, "content");
            f.contentComplete = Boolean.TRUE.equals(h.get("content_complete"));
            f.images = strings(Json.vec(h, "images"));
            f.likeCount = Json.integer(h, "like_count", -1);
            f.commentCount = Json.integer(h, "comment_count", -1);
            page.feeds.addElement(f);
        }
        page.hasMore = Boolean.TRUE.equals(d.get("has_more"));
        page.nextCursor = Json.str(d, "next_cursor");
        return page;
    }

    public static QzoneDetail parseDetail(Object data) {
        QzoneDetail d = new QzoneDetail();
        Hashtable h = Json.map(data);
        if (h == null) {
            return d;
        }
        d.tid = Json.str(h, "tid");
        d.content = Json.str(h, "content");
        d.commentNum = Json.integer(h, "comment_num", 0);
        d.comments = comments(Json.vec(h, "comments"));
        return d;
    }

    public static QzoneComment parseComment(Object o) {
        Hashtable h = Json.map(o);
        if (h == null) {
            return null;
        }
        QzoneComment c = new QzoneComment();
        c.uin = Json.lng(h, "uin", 0);
        c.name = Json.str(h, "name");
        c.time = Json.lng(h, "time", 0);
        c.content = Json.str(h, "content");
        c.commentId = Json.str(h, "comment_id");
        c.parentCommentId = Json.str(h, "parent_comment_id");
        c.parentCommentUin = Json.lng(h, "parent_comment_uin", 0);
        c.replies = comments(Json.vec(h, "replies"));
        return c;
    }

    private static Vector comments(Vector arr) {
        Vector out = new Vector();
        for (int i = 0; arr != null && i < arr.size(); i++) {
            QzoneComment c = parseComment(arr.elementAt(i));
            if (c != null) {
                out.addElement(c);
            }
        }
        return out;
    }

    public static QzonePostPage parsePosts(Object data) {
        QzonePostPage page = new QzonePostPage();
        Hashtable d = Json.map(data);
        if (d == null) {
            return page;
        }
        page.total = Json.integer(d, "total", 0);
        Vector arr = Json.vec(d, "msglist");
        for (int i = 0; arr != null && i < arr.size(); i++) {
            Hashtable h = Json.map(arr.elementAt(i));
            if (h == null) {
                continue;
            }
            QzonePost p = new QzonePost();
            p.tid = Json.str(h, "tid");
            p.content = Json.str(h, "content");
            p.time = Json.lng(h, "time", 0);
            p.commentNum = Json.integer(h, "comment_num", 0);
            p.isPrivate = Boolean.TRUE.equals(h.get("is_private"));
            p.images = strings(Json.vec(h, "images"));
            page.posts.addElement(p);
        }
        return page;
    }

    public static java.util.Vector parseRawFeeds(Object data) {
        java.util.Vector out = new java.util.Vector();
        Hashtable d = Json.map(data);
        Vector arr = d == null ? null : Json.vec(d, "feeds");
        for (int i = 0; arr != null && i < arr.size(); i++) {
            Hashtable h = Json.map(arr.elementAt(i));
            if (h == null) {
                continue;
            }
            QzoneRawFeed f = new QzoneRawFeed();
            f.raw = h;
            Hashtable user = Json.map(Json.map(h, "cell_user_info"), "user");
            if (user != null) {
                f.uin = Json.lng(user, "uin", 0);
                f.nick = Json.str(user, "nick");
            }
            Hashtable union = Json.map(Json.map(h, "cell_common"), "union_id");
            if (union != null) {
                f.feedId = Json.str(union, "feed_id");
            }
            out.addElement(f);
        }
        return out;
    }

    public static QzoneProfile parseProfile(Object data) {
        QzoneProfile p = new QzoneProfile();
        Hashtable h = Json.map(data);
        if (h != null) {
            p.name = Json.str(h, "name");
            p.description = Json.str(h, "description");
        }
        return p;
    }

    private static Vector strings(Vector arr) {
        Vector out = new Vector();
        for (int i = 0; arr != null && i < arr.size(); i++) {
            Object v = arr.elementAt(i);
            if (v != null && v != Json.NULL) {
                String s = v.toString();
                if (s.length() > 0) {
                    out.addElement(s);
                }
            }
        }
        return out;
    }
}
