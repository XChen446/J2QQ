import com.qq.client.UpdateCheck;

/** 更新检查的纯逻辑:版本比较、tag 归一、releases/latest 响应解析 */
public class UpdateSelfTest {

    private static int passed = 0;
    private static int failed = 0;

    public static void main(String[] args) {
        check("2.0.1 比 2.0.0 新", UpdateCheck.isNewer("2.0.1", "2.0.0"));
        check("2.0.0 不比 2.0.0 新", !UpdateCheck.isNewer("2.0.0", "2.0.0"));
        check("2.0.0 不比 2.0.1 新", !UpdateCheck.isNewer("2.0.0", "2.0.1"));
        check("2.1 比 2.0.9 新", UpdateCheck.isNewer("2.1", "2.0.9"));
        check("2.1.0 与 2.1 相等", !UpdateCheck.isNewer("2.1.0", "2.1"));
        check("2.0.10 比 2.0.9 新(按数字比)", UpdateCheck.isNewer("2.0.10", "2.0.9"));
        check("v 前缀被去掉", "2.0.1".equals(UpdateCheck.stripV("v2.0.1")));
        check("非版本号返回 null", UpdateCheck.stripV("nightly") == null);

        String json = "{\"url\":\"https://api.github.com/repos/XChen446/J2QQ/releases/1\","
                + "\"tag_name\":\"v2.1.0\","
                + "\"html_url\":\"https://github.com/XChen446/J2QQ/releases/tag/v2.1.0\"}";
        String[] hit = UpdateCheck.parseLatest(json, "2.0.0");
        check("解析出新版本号", hit != null && "2.1.0".equals(hit[0]));
        check("取到 release 页地址", hit != null
                && "https://github.com/XChen446/J2QQ/releases/tag/v2.1.0".equals(hit[1]));
        check("同版本不算新", UpdateCheck.parseLatest(json, "2.1.0") == null);
        check("坏 JSON 返回 null", UpdateCheck.parseLatest("{", "2.0.0") == null);
        String noUrl = "{\"tag_name\":\"v3.0.0\"}";
        String[] fb = UpdateCheck.parseLatest(noUrl, "2.0.0");
        check("缺 html_url 时拼 tag 页", fb != null
                && "https://github.com/XChen446/J2QQ/releases/tag/v3.0.0".equals(fb[1]));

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
