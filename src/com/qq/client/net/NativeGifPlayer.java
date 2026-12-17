package com.qq.client.net;

import java.io.ByteArrayInputStream;

import javax.microedition.lcdui.Display;
import javax.microedition.media.Manager;
import javax.microedition.media.Player;
import javax.microedition.media.control.VideoControl;

/**
 * 可选的原生 GIF 播放器:只用于全屏看图。
 *
 * 有些 JSR-135 实现接受 image/gif 的 Player,可以用 VideoControl 直接交给
 * 系统解码播放(J2ME Polish 的 AnimatedGifBackground 也走这条路)。它不是
 * 标准保证,而且直接视频层不能叠 Canvas 内容,所以只能全屏看图用;聊天
 * 气泡绝不能依赖它。不支持时调用方显示静态首帧并明确提示。
 */
public final class NativeGifPlayer {

    private Player player;
    private VideoControl video;

    /** 只看魔数,不依赖平台 Image 是否认识 GIF。 */
    public static boolean isGif(byte[] data) {
        if (data == null || data.length < 6) {
            return false;
        }
        return data[0] == 'G' && data[1] == 'I' && data[2] == 'F'
                && data[3] == '8'
                && (data[4] == '7' || data[4] == '9')
                && data[5] == 'a';
    }

    /**
     * 尝试原生播放。成功返回 true,并接管屏幕;失败会清理自己返回 false。
     * x/y 固定 0,把画面按源尺寸等比放进 maxWidth×maxHeight 的中央,不放大。
     */
    public boolean start(byte[] data, Display display, int maxWidth, int maxHeight) {
        stop();
        if (!isGif(data) || display == null || maxWidth <= 0 || maxHeight <= 0) {
            return false;
        }
        Player p = null;
        VideoControl v = null;
        try {
            p = Manager.createPlayer(new ByteArrayInputStream(data), "image/gif");
            p.realize();
            Object c = p.getControl("VideoControl");
            if (!(c instanceof VideoControl)) {
                p.close();
                return false;
            }
            v = (VideoControl) c;
            v.initDisplayMode(VideoControl.USE_DIRECT_VIDEO, display);

            int sw = v.getSourceWidth();
            int sh = v.getSourceHeight();
            if (sw <= 0 || sh <= 0) {
                p.close();
                return false;
            }
            int tw = sw;
            int th = sh;
            if (tw > maxWidth) {
                th = th * maxWidth / tw;
                tw = maxWidth;
            }
            if (th > maxHeight) {
                tw = tw * maxHeight / th;
                th = maxHeight;
            }
            if (tw < 1) {
                tw = 1;
            }
            if (th < 1) {
                th = 1;
            }
            v.setDisplayLocation((maxWidth - tw) / 2, (maxHeight - th) / 2);
            v.setDisplaySize(tw, th);
            p.setLoopCount(-1);
            v.setVisible(true);
            p.start();
            player = p;
            video = v;
            return true;
        } catch (Throwable t) {
            if (v != null) {
                try { v.setVisible(false); } catch (Throwable ignored) { }
            }
            if (p != null) {
                try { p.stop(); } catch (Throwable ignored) { }
                try { p.deallocate(); } catch (Throwable ignored) { }
                try { p.close(); } catch (Throwable ignored) { }
            }
            return false;
        }
    }

    public boolean isActive() {
        return player != null;
    }

    /** 退出全屏看图 / 换图 / 页面隐藏时调用;可重复调用。 */
    public void stop() {
        if (video != null) {
            try { video.setVisible(false); } catch (Throwable ignored) { }
            video = null;
        }
        if (player != null) {
            try { player.stop(); } catch (Throwable ignored) { }
            try { player.deallocate(); } catch (Throwable ignored) { }
            try { player.close(); } catch (Throwable ignored) { }
            player = null;
        }
    }
}
