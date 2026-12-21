package com.qq.client.net;

import javax.microedition.media.Manager;
import javax.microedition.media.Player;
import javax.microedition.media.control.VideoControl;

/**
 * 相机拍照:走 JSR-135 的 capture://image + VideoControl.getSnapshot。
 *
 * 只在工作线程里创建 Player 和取快照,回调由调用方切回 UI 线程。
 * 设备没有相机/没有 VideoControl/拒绝快照时返回失败,不伪造图片。
 */
public final class CameraCapture {

    public interface Listener {
        void onCaptured(byte[] data);
        void onFailed(String why);
    }

    private CameraCapture() {
    }

    public static void capture(final Listener cb) {
        Thread t = new Thread(new Runnable() {
            public void run() {
                take(cb);
            }
        });
        t.start();
    }

    private static void take(Listener cb) {
        Player p = null;
        try {
            p = Manager.createPlayer("capture://image");
            p.realize();
            VideoControl vc = (VideoControl) p.getControl("VideoControl");
            if (vc == null) {
                throw new RuntimeException("设备没有 VideoControl");
            }
            byte[] data;
            try {
                data = vc.getSnapshot("encoding=jpeg&width=320&height=240");
            } catch (Throwable first) {
                // 少数实现要求先进入 GUI primitive 模式再取快照
                try {
                    vc.initDisplayMode(VideoControl.USE_GUI_PRIMITIVE, null);
                } catch (Throwable ignored) {
                }
                data = vc.getSnapshot("encoding=jpeg&width=320&height=240");
            }
            if (data == null || data.length == 0) {
                throw new RuntimeException("相机没有返回照片");
            }
            if (data.length > 400 * 1024) {
                throw new RuntimeException("照片超过 400KB");
            }
            if (cb != null) {
                cb.onCaptured(data);
            }
        } catch (Throwable t) {
            if (cb != null) {
                cb.onFailed(describe(t));
            }
        } finally {
            if (p != null) {
                try {
                    p.close();
                } catch (Throwable ignored) {
                }
            }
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
