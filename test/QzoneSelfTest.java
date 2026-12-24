import com.qq.client.model.QzoneComment;
import com.qq.client.model.QzoneDetail;
import com.qq.client.model.QzoneFeed;
import com.qq.client.model.QzoneFeedPage;
import com.qq.client.model.QzonePostPage;
import com.qq.client.model.QzoneProfile;
import com.qq.client.net.Json;
import com.qq.client.model.QzoneRawFeed;
import com.qq.client.onebot.QzoneParser;

/** QZone 扩展响应 schema 的离线解析测试。 */
public class QzoneSelfTest {

    private static int passed = 0;
    private static int failed = 0;

    public static void main(String[] args) throws Exception {
        testFeeds();
        testDetail();
        testPostsAndProfile();
        testRawFeedsPassThrough();
        testLiveShapes();
        System.out.println();
        System.out.println("passed=" + passed + " failed=" + failed);
        if (failed > 0) {
            System.exit(1);
        }
    }

    private static void check(String name, boolean ok) {
        if (ok) {
            passed++;
            System.out.println("  PASS  " + name);
        } else {
            failed++;
            System.out.println("  FAIL  " + name);
        }
    }

    private static void testFeeds() throws Exception {
        System.out.println("[1] get_qzone_feeds");
        String s = "{\"feeds\":["
                + "{\"uin\":10001,\"nickname\":\"A\",\"time\":1700000000,"
                + "\"appid\":311,\"key\":\"k1\",\"html\":\"<div/>\",\"tid\":\"abc\","
                + "\"content\":\"hello\",\"content_complete\":true,"
                + "\"images\":[\"http://a/1.jpg\",\"http://a/2.jpg\"],"
                + "\"like_count\":7,\"comment_count\":3},"
                + "{\"uin\":10002,\"nickname\":\"B\",\"time\":0,\"appid\":4,"
                + "\"key\":\"k2\",\"html\":\"\",\"tid\":null,\"content\":null,"
                + "\"content_complete\":null,\"images\":null,"
                + "\"like_count\":null,\"comment_count\":null}],"
                + "\"has_more\":true,\"next_cursor\":\"cursor-1\"}";
        QzoneFeedPage page = QzoneParser.parseFeeds(Json.parse(s));
        check("feed 数 = 2", page.feeds.size() == 2);
        check("has_more 保留", page.hasMore);
        check("next_cursor 保留", "cursor-1".equals(page.nextCursor));
        QzoneFeed a = (QzoneFeed) page.feeds.elementAt(0);
        check("uin/time/appid", a.uin == 10001L && a.time == 1700000000L && a.appid == 311);
        check("tid/content/key", "abc".equals(a.tid) && "hello".equals(a.content)
                && "k1".equals(a.key));
        check("images 2 张", a.images != null && a.images.size() == 2);
        check("like/comment 保留", a.likeCount == 7 && a.commentCount == 3);
        QzoneFeed b = (QzoneFeed) page.feeds.elementAt(1);
        check("null tid 变空串", !b.hasTid());
        check("null count 变 -1", b.likeCount == -1 && b.commentCount == -1);
    }

    private static void testDetail() throws Exception {
        System.out.println("[2] get_qzone_msg_detail");
        String s = "{\"tid\":\"abc\",\"content\":\"post\",\"comment_num\":2,"
                + "\"comments\":[{\"uin\":10001,\"name\":\"A\",\"time\":1700000000,"
                + "\"content\":\"first\",\"comment_id\":\"c1\",\"replies\":["
                + "{\"uin\":10002,\"name\":\"B\",\"time\":1700000001,"
                + "\"content\":\"reply\",\"comment_id\":\"r1\","
                + "\"parent_comment_id\":\"c1\",\"parent_comment_uin\":10001}]},"
                + "{\"uin\":10003,\"name\":\"C\",\"time\":1700000002,"
                + "\"content\":\"second\",\"comment_id\":\"c2\",\"replies\":[]}]}";
        QzoneDetail d = QzoneParser.parseDetail(Json.parse(s));
        check("detail 正文/评论数", "post".equals(d.content) && d.commentNum == 2);
        check("一级评论 2 条", d.comments.size() == 2);
        QzoneComment c = (QzoneComment) d.comments.elementAt(0);
        check("评论字段", c.uin == 10001L && "A".equals(c.name)
                && "first".equals(c.content) && "c1".equals(c.commentId));
        check("内联回复 1 条", c.replies.size() == 1);
        QzoneComment r = (QzoneComment) c.replies.elementAt(0);
        check("回复 parent 字段", "c1".equals(r.parentCommentId) && r.parentCommentUin == 10001L);
    }

    /** 实测响应形状:广告条目、评论 @ 标记、comment_count 恒为 null。 */
    private static void testLiveShapes() throws Exception {
        System.out.println("[5] 实测响应形状");
        String s = "{\"feeds\":["
                + "{\"uin\":2085564820,\"nickname\":\"A\",\"time\":1798105970,"
                + "\"appid\":311,\"key\":\"k1\",\"tid\":\"t1\",\"content\":\"\","
                + "\"images\":[],\"like_count\":6,\"comment_count\":null},"
                + "{\"uin\":0,\"nickname\":\"\",\"time\":1798113910,\"appid\":6600,"
                + "\"key\":\"advertisement_outlink_0\",\"tid\":null,\"content\":null,"
                + "\"images\":null,\"like_count\":null,\"comment_count\":null}],"
                + "\"has_more\":true}";
        QzoneFeedPage page = QzoneParser.parseFeeds(Json.parse(s));
        check("广告条目被丢弃", page.feeds.size() == 1);
        QzoneFeed f = (QzoneFeed) page.feeds.elementAt(0);
        check("真实条目 comment_count 为 -1", f.commentCount == -1 && f.likeCount == 6);

        String d = "{\"tid\":\"t1\",\"comment_num\":1,\"comments\":["
                + "{\"uin\":2027395830,\"name\":\"B\",\"time\":1798095363,"
                + "\"content\":\"hi\",\"comment_id\":\"1\",\"replies\":["
                + "{\"uin\":834859739,\"name\":\"C\",\"time\":1798101754,"
                + "\"content\":\"@{uin:2027395830,nick:nickname,who:1,auto:1}ok\","
                + "\"comment_id\":\"1\",\"parent_comment_id\":\"1\","
                + "\"parent_comment_uin\":2027395830}]}]}";
        QzoneDetail det = QzoneParser.parseDetail(Json.parse(d));
        QzoneComment r = (QzoneComment) ((QzoneComment) det.comments.elementAt(0))
                .replies.elementAt(0);
        check("@ 标记转成 @昵称", "@nicknameok".equals(r.content));
        check("无标记正文原样", QzoneParser.stripAtMarkup("普通正文") == null
                ? false : "普通正文".equals(QzoneParser.stripAtMarkup("普通正文")));
        check("残缺标记原样保留", "@{uin:1}".equals(QzoneParser.stripAtMarkup("@{uin:1}")));
    }

    private static void testRawFeedsPassThrough() throws Exception {
        System.out.println("[4] raw feeds pass-through");
        String s = "{\"feeds\":[{\"cell_common\":{\"union_id\":{\"feed_id\":\"f1\"}},"
                + "\"cell_user_info\":{\"user\":{\"uin\":\"10001\",\"nick\":\"A\"}},"
                + "\"unknown_future\":{\"x\":1}}],\"has_more\":false,\"next_cursor\":null}";
        java.util.Vector v = QzoneParser.parseRawFeeds(Json.parse(s));
        check("raw feed 1 条", v.size() == 1);
        QzoneRawFeed f = (QzoneRawFeed) v.elementAt(0);
        check("raw feed 作者/句柄", f.uin == 10001L && "A".equals(f.nick) && "f1".equals(f.feedId));
        check("raw feed 未知字段保留", f.raw != null
                && ((java.util.Hashtable) f.raw).containsKey("unknown_future"));
    }

    private static void testPostsAndProfile() throws Exception {
        System.out.println("[3] msg_list / profile");
        String posts = "{\"total\":1,\"msglist\":[{\"tid\":\"abc\",\"content\":\"own\","
                + "\"time\":1700000000,\"comment_num\":1,\"is_private\":true,"
                + "\"images\":[\"http://a/x.jpg\"]}]}";
        QzonePostPage p = QzoneParser.parsePosts(Json.parse(posts));
        check("own total/条数", p.total == 1 && p.posts.size() == 1);
        check("own private/images", ((com.qq.client.model.QzonePost) p.posts.elementAt(0)).isPrivate
                && ((com.qq.client.model.QzonePost) p.posts.elementAt(0)).images.size() == 1);
        QzoneProfile pr = QzoneParser.parseProfile(Json.parse("{\"name\":\"space\",\"description\":\"desc\"}"));
        check("profile 字段", "space".equals(pr.name) && "desc".equals(pr.description));
    }
}
