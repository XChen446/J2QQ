import com.qq.client.net.NativeGifPlayer;

/** NativeGifPlayer 的纯魔数判定;不碰 MMAPI 初始化。 */
public class GifSupportSelfTest {
    private static int passed = 0;
    private static int failed = 0;

    public static void main(String[] args) throws Exception {
        check("GIF89a 魔数", NativeGifPlayer.isGif("GIF89a....".getBytes("UTF-8")));
        check("GIF87a 魔数", NativeGifPlayer.isGif("GIF87a....".getBytes("UTF-8")));
        check("PNG 不是 GIF", !NativeGifPlayer.isGif("\211PNG".getBytes("UTF-8")));
        check("短数据不是 GIF", !NativeGifPlayer.isGif("GIF".getBytes("UTF-8")));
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
