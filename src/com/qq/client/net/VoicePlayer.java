package com.qq.client.net;

import java.io.ByteArrayInputStream;

import javax.microedition.media.Manager;
import javax.microedition.media.Player;
import javax.microedition.media.PlayerListener;

/**
 * JSR-135 语音播放器:把协议端转码后的 AMR/WAV/MP3 字节交给平台 MMAPI。
 *
 * 播放线程只做 realize/prefetch/start 与状态回调,不碰界面;文本状态由
 * ChatScreen 自己切回 UI 线程。MMAPI 是可选包,JSR-135 缺失时类加载/调用
 * 会抛 Throwable,由调用方捕获并提示"本机不支持语音播放"。
 */
public final class VoicePlayer {

    public interface Listener {
        void onStarted();
        void onFinished();
        void onFailed(String message);
    }

    private Player player;
    private int seq;

    /**
     * 选择请求协议端转码的目标格式。按 J2ME 兼容性优先级:
     * AMR-NB(语音体积最小、功能机最稳) -> WAV -> MP3。
     */
    public static String chooseOutFormat() {
        String[] types = null;
        try {
            types = Manager.getSupportedContentTypes(null);
        } catch (Throwable ignored) {
            // 某些实现没有这个查询方法或返回异常,直接按最保守的 AMR 试
        }
        return chooseOutFormat(types);
    }

    /** 纯函数版本:方便离线测试,也避免测试依赖 MMAPI 行为。 */
    public static String chooseOutFormat(String[] types) {
        boolean amr = false;
        boolean wav = false;
        boolean mp3 = false;
        if (types != null) {
            for (int i = 0; i < types.length; i++) {
                String t = types[i] == null ? "" : types[i].toLowerCase();
                if ("audio/amr".equals(t) || "audio/x-amr".equals(t)
                        || "audio/amr-wb".equals(t)) {
                    amr = true;
                } else if ("audio/wav".equals(t) || "audio/x-wav".equals(t)
                        || "audio/wave".equals(t)) {
                    wav = true;
                } else if ("audio/mpeg".equals(t) || "audio/mp3".equals(t)) {
                    mp3 = true;
                }
            }
        }
        if (amr) {
            return "amr";
        }
        if (wav) {
            return "wav";
        }
        if (mp3) {
            return "mp3";
        }
        return "amr";
    }

    /** SnowLuma get_record 的 out_format -> MMAPI content type。 */
    public static String contentTypeForFormat(String format) {
        if ("wav".equals(format)) {
            return "audio/x-wav";
        }
        if ("mp3".equals(format)) {
            return "audio/mpeg";
        }
        return "audio/amr";
    }

    /**
     * 按魔数判格式。只认 AMR/WAV/MP3;SILK 或未知格式返回 null,
     * 让调用方明确提示"需要协议端转码",而不是把坏数据塞给 MMAPI。
     */
    public static String sniffContentType(byte[] data) {
        if (data == null) {
            return null;
        }
        if (data.length >= 6 && data[0] == '#' && data[1] == '!'
                && data[2] == 'A' && data[3] == 'M' && data[4] == 'R') {
            return "audio/amr";
        }
        if (data.length >= 12 && data[0] == 'R' && data[1] == 'I'
                && data[2] == 'F' && data[3] == 'F'
                && data[8] == 'W' && data[9] == 'A' && data[10] == 'V' && data[11] == 'E') {
            return "audio/x-wav";
        }
        if (data.length >= 3 && data[0] == 'I' && data[1] == 'D' && data[2] == '3') {
            return "audio/mpeg";
        }
        if (data.length >= 2 && (data[0] & 0xFF) == 0xFF && (data[1] & 0xE0) == 0xE0) {
            return "audio/mpeg";
        }
        return null;
    }

    /**
     * 异步创建并开始播放;上一个播放器会先被停止。回调都在工作线程,
     * 调用方负责用 UI 代次丢弃迟到回调。
     */
    public void play(final byte[] data, final String contentType, final Listener cb) {
        stop();
        if (data == null || data.length == 0 || contentType == null
                || contentType.length() == 0) {
            if (cb != null) {
                cb.onFailed("语音数据为空");
            }
            return;
        }
        final int my;
        synchronized (this) {
            my = ++seq;
        }
        Thread t = new Thread(new Runnable() {
            public void run() {
                runPlayer(my, data, contentType, cb);
            }
        });
        t.start();
    }

    private void runPlayer(int my, byte[] data, String contentType, Listener cb) {
        Player p = null;
        try {
            p = Manager.createPlayer(new ByteArrayInputStream(data), contentType);
            boolean stale;
            synchronized (this) {
                stale = (my != seq);
                if (!stale) {
                    player = p;
                }
            }
            if (stale) {
                closePlayer(p);
                return;
            }
            p.addPlayerListener(new PlayerListener() {
                public void playerUpdate(Player pl, String event, Object eventData) {
                    if (PlayerListener.END_OF_MEDIA.equals(event)
                            || PlayerListener.STOPPED.equals(event)) {
                        finish(my, false, cb);
                    } else if (PlayerListener.ERROR.equals(event)) {
                        finish(my, true, cb);
                    }
                }
            });
            p.realize();
            p.prefetch();
            synchronized (this) {
                stale = (my != seq);
            }
            if (stale) {
                closePlayer(p);
                return;
            }
            p.start();
            boolean current;
            synchronized (this) {
                current = (my == seq);
            }
            if (current && cb != null) {
                cb.onStarted();
            }
        } catch (Throwable t) {
            boolean current;
            synchronized (this) {
                current = (my == seq);
                if (current) {
                    seq++;
                    if (player == p) {
                        player = null;
                    }
                }
            }
            closePlayer(p);
            if (current && cb != null) {
                cb.onFailed(describe(t));
            }
        }
    }

    public void stop() {
        Player p;
        synchronized (this) {
            seq++;
            p = player;
            player = null;
        }
        closePlayer(p);
    }

    private void finish(int my, boolean failed, Listener cb) {
        Player p = null;
        synchronized (this) {
            if (my != seq) {
                return;
            }
            seq++;
            p = player;
            player = null;
        }
        closePlayer(p);
        if (cb != null) {
            if (failed) {
                cb.onFailed("播放失败");
            } else {
                cb.onFinished();
            }
        }
    }

    private static void closePlayer(Player p) {
        if (p == null) {
            return;
        }
        try {
            p.stop();
        } catch (Throwable ignored) {
        }
        try {
            p.deallocate();
        } catch (Throwable ignored) {
        }
        try {
            p.close();
        } catch (Throwable ignored) {
        }
    }

    private static String describe(Throwable t) {
        if (t == null) {
            return "未知错误";
        }
        String m = t.getMessage();
        if (m == null || m.length() == 0) {
            m = t.toString();
        }
        if (m.length() > 120) {
            m = m.substring(0, 120);
        }
        return m;
    }
}
