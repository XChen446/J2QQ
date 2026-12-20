import com.qq.client.model.Conversation;

/** Conversation 的 RMS 行编解码:字段、单行预览、坏行处理 */
public class ConversationSelfTest {

    private static int passed = 0;
    private static int failed = 0;

    public static void main(String[] args) {
        Conversation c = new Conversation("u123");
        c.time = 123;
        c.unread = 2;
        c.lastSeen = 100;
        c.hasNew = true;
        c.pinned = true;
        c.muted = true;
        c.setPreview("hi\tthere\nx");
        Conversation d = Conversation.fromLine(c.toLine());
        check("key 保留", d != null && "u123".equals(d.key));
        check("time 保留", d != null && d.time == 123);
        check("unread 保留", d != null && d.unread == 2);
        check("lastSeen 保留", d != null && d.lastSeen == 100);
        check("预览压成单行", d != null && "hi there x".equals(d.preview));
        check("hasNew 往返", d != null && d.hasNew);
        check("pinned 往返", d != null && d.pinned);
        check("muted 往返", d != null && d.muted);
        check("免打扰不计入总数", d != null && d.unreadContribution() == 0);
        d.muted = false;
        check("取消免打扰恢复计数", d.unreadContribution() == 2);

        Conversation legacy = Conversation.fromLine("u777\t1\t2\t3\told\t1");
        check("旧 6 列行默认不置顶不免打扰", legacy != null
                && !legacy.pinned && !legacy.muted);

        Conversation e = new Conversation("g1");
        Conversation f = Conversation.fromLine(e.toLine());
        check("空预览可往返", f != null && "g1".equals(f.key) && f.preview.length() == 0);

        check("坏行返回 null", Conversation.fromLine("bad") == null);
        check("u0 坏键返回 null", Conversation.fromLine("u0\t1\t0\t0\t") == null);
        check("错前缀键返回 null", Conversation.fromLine("x1\t1\t0\t0\t") == null);

        System.out.println();
        System.out.println("passed=" + passed + " failed=" + failed);
        System.exit(failed > 0 ? 1 : 0);
    }

    private static void check(String name, boolean cond) {
        if (cond) {
            passed++;
            System.out.println("  PASS  " + name);
        } else {
            failed++;
            System.out.println("  FAIL  " + name);
        }
    }
}
