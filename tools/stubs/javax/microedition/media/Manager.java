package javax.microedition.media;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

/**
 * JSR-135 桩:Manager。
 *
 * 除了给 javac 当类型用,还给 VoiceSelfTest 一个最小的 capture://audio 模拟实现:
 * 真机上是厂商的 MMAPI,KEmulator 根本没有 capture://audio(见 README)。
 */
public class Manager {

    public static Player createPlayer(InputStream in, String contentType) throws IOException, MediaException {
        // 桩不模拟 image/gif 原生播放;真机由厂商 MMAPI 决定。
        throw new MediaException("stub: unsupported content type: " + contentType);
    }

    public static Player createPlayer(String locator) throws IOException, MediaException {
        if (locator != null && locator.startsWith("capture://audio")) {
            return new FakeAudioPlayer();
        }
        throw new MediaException("stub: unsupported locator: " + locator);
    }

    public static String[] getSupportedContentTypes(String protocol) {
        return new String[0];
    }

    public static void playTone(int note, int duration, int volume) throws MediaException {
        // 桩不发声;真机由厂商 MMAPI 实现。
    }

    private static final class FakeAudioPlayer implements Player {
        private final FakeRecordControl record = new FakeRecordControl();

        public void realize() {
        }

        public void prefetch() {
        }

        public void start() {
        }

        public void stop() {
        }

        public void deallocate() {
        }

        public void setLoopCount(int count) {
        }

        public void close() {
        }

        public String getContentType() {
            return "audio/amr";
        }

        public int getState() {
            return STARTED;
        }

        public void addPlayerListener(PlayerListener listener) {
        }

        public void removePlayerListener(PlayerListener listener) {
        }

        public long getDuration() {
            return 0;
        }

        public long getMediaTime() {
            return 0;
        }

        public long setMediaTime(long now) {
            return now;
        }

        public Control getControl(String controlType) {
            return "RecordControl".equals(controlType) ? record : null;
        }

        public Control[] getControls() {
            return new Control[] { record };
        }
    }

    private static final class FakeRecordControl implements javax.microedition.media.control.RecordControl {
        private OutputStream out;

        public void setRecordLocation(String locator) {
        }

        public int setRecordSizeLimit(int size) {
            return size;
        }

        public void setRecordStream(OutputStream stream) {
            out = stream;
        }

        public void startRecord() {
            write(new byte[] { '#', '!', 'A', 'M', 'R', '\n', 0, 0, 0, 0, 0, 0 });
        }

        public void stopRecord() {
        }

        public void commit() {
        }

        public void reset() {
        }

        public String getContentType() {
            return "audio/amr";
        }

        private void write(byte[] b) {
            if (out == null) {
                return;
            }
            try {
                out.write(b);
            } catch (IOException ignored) {
            }
        }
    }
}
