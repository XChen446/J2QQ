import com.qq.client.net.NotifyTone;
import com.qq.client.net.VoicePlayer;
import com.qq.client.net.VoiceRecorder;

/**
 * VoiceRecorder 的离线自测。
 *
 * tools/stubs 里的 javax.microedition.media.Manager 会给 capture://audio 一个
 * 最小模拟实现(写一小段 AMR 头);真机用的是厂商的 JSR-135 实现。
 */
public class VoiceSelfTest {

    private static int passed = 0;
    private static int failed = 0;

    public static void main(String[] args) throws Exception {
        setUp();
        testNormal();
        testCancel();
        testPlaybackFormats();
        testNotifyVolumeBounds();

        System.out.println();
        System.out.println("passed=" + passed + " failed=" + failed);
        if (failed > 0) {
            System.exit(1);
        }
    }

    private static void setUp() {
    }

    private static void testNormal() throws Exception {
        System.out.println("[1] 录音:开始 -> 停止 -> 拿到数据");
        Waiter w = new Waiter();
        VoiceRecorder r = new VoiceRecorder(w);
        r.start();
        check("收到 onStarted", w.waitStarted(3000));
        Thread.sleep(50);
        r.stop(false);
        check("收到 onDone", w.waitDone(3000));
        check("录到了字节", w.data != null && w.data.length > 0);
        check("保留 content type", "audio/amr".equals(w.contentType));
        check("没有 onFailed", !w.failed);
    }

    private static void testCancel() throws Exception {
        System.out.println("[2] 录音:上滑取消");
        Waiter w = new Waiter();
        VoiceRecorder r = new VoiceRecorder(w);
        r.start();
        check("收到 onStarted", w.waitStarted(3000));
        r.stop(true);
        check("收到 onCancelled", w.waitCancelled(3000));
        check("取消后不发数据", !w.done && w.data == null);
    }

    private static void testPlaybackFormats() throws Exception {
        System.out.println("[3] 播放格式识别与优先级");
        check("AMR 魔数 -> audio/amr",
                "audio/amr".equals(VoicePlayer.sniffContentType("#!AMR\n".getBytes("UTF-8"))));
        check("WAV 魔数 -> audio/x-wav",
                "audio/x-wav".equals(VoicePlayer.sniffContentType("RIFF....WAVE".getBytes("UTF-8"))));
        check("MP3 魔数 -> audio/mpeg",
                "audio/mpeg".equals(VoicePlayer.sniffContentType("ID3".getBytes("UTF-8"))));
        check("SILK 不认作可播放",
                VoicePlayer.sniffContentType("#!SILK_V3".getBytes("UTF-8")) == null);
        String[] all = { "audio/mpeg", "audio/x-wav", "audio/amr" };
        check("支持 AMR 时优先 AMR", "amr".equals(VoicePlayer.chooseOutFormat(all)));
        check("只支持 MP3 时选 MP3",
                "mp3".equals(VoicePlayer.chooseOutFormat(new String[] { "audio/mpeg" })));
        check("WAV content type", "audio/x-wav".equals(VoicePlayer.contentTypeForFormat("wav")));
        check("MP3 content type", "audio/mpeg".equals(VoicePlayer.contentTypeForFormat("mp3")));
    }

    private static void testNotifyVolumeBounds() {
        System.out.println("[4] 提示音音量边界");
        check("提示音音量下限夹到 0", NotifyTone.clampVolume(-1) == 0);
        check("提示音音量上限夹到 100", NotifyTone.clampVolume(101) == 100);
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

    private static final class Waiter implements VoiceRecorder.Listener {
        boolean started;
        boolean done;
        boolean cancelled;
        boolean failed;
        byte[] data;
        String contentType;
        String error;

        public synchronized void onStarted() {
            started = true;
            notifyAll();
        }

        public synchronized void onTick(int seconds) {
        }

        public synchronized void onDone(byte[] data, String contentType) {
            this.data = data;
            this.contentType = contentType;
            done = true;
            notifyAll();
        }

        public synchronized void onCancelled() {
            cancelled = true;
            notifyAll();
        }

        public synchronized void onFailed(String message) {
            error = message;
            failed = true;
            notifyAll();
        }

        synchronized boolean waitStarted(long ms) throws InterruptedException {
            return waitFlag(0, ms);
        }

        synchronized boolean waitDone(long ms) throws InterruptedException {
            return waitFlag(1, ms);
        }

        synchronized boolean waitCancelled(long ms) throws InterruptedException {
            return waitFlag(2, ms);
        }

        private boolean waitFlag(int which, long ms) throws InterruptedException {
            long end = System.currentTimeMillis() + ms;
            while (true) {
                if (which == 0 && started) {
                    return true;
                }
                if (which == 1 && done) {
                    return true;
                }
                if (which == 2 && cancelled) {
                    return true;
                }
                long left = end - System.currentTimeMillis();
                if (left <= 0) {
                    return false;
                }
                wait(left);
            }
        }
    }
}
