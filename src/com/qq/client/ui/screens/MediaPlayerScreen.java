package com.qq.client.ui.screens;

import java.io.InputStream;

import javax.microedition.io.Connector;
import javax.microedition.io.file.FileConnection;
import javax.microedition.lcdui.Graphics;
import javax.microedition.media.Manager;
import javax.microedition.media.Player;
import javax.microedition.media.PlayerListener;
import javax.microedition.media.control.VideoControl;

import com.qq.client.net.FileUtil;
import com.qq.client.net.MediaDownloader;
import com.qq.client.net.MediaType;
import com.qq.client.ui.Screen;
import com.qq.client.ui.UI;
import com.qq.client.ui.UIManager;

/**
 * 聊天媒体播放页:远程视频/音频先流式下载到临时文件,再让 Player 从文件读;
 * 本地文件(例如相机录像)直接播放。不把整段媒体读进 byte[]。
 */
public class MediaPlayerScreen extends Screen implements PlayerListener {

    private static final int STATE_LOADING = 0;
    private static final int STATE_PLAYING = 1;
    private static final int STATE_STOPPED = 2;
    private static final int STATE_ENDED = 3;
    private static final int STATE_ERROR = 4;

    private static final int TOP_BAR = 36;
    private static final int BOTTOM_BAR = 64;

    private final String sourceUrl;
    private final boolean videoHint;

    private volatile boolean active;
    private int state = STATE_LOADING;
    private String error;
    private String fileUrl;
    private boolean ownedTemp;

    private Player player;
    private VideoControl video;
    private FileConnection fileFc;
    private InputStream fileIn;

    public MediaPlayerScreen(String title, String sourceUrl, boolean videoHint) {
        this.sourceUrl = sourceUrl;
        this.videoHint = videoHint;
        this.title = title == null || title.length() == 0 ? (videoHint ? "视频" : "音频") : title;
    }

    public void init(UIManager u) {
        super.init(u);
    }

    public void onShow() {
        active = true;
        startSource();
    }

    public void onHide() {
        active = false;
        closePlayback();
        deleteIfOwned();
    }

    private int previewHeight() {
        int ph = h - TOP_BAR - BOTTOM_BAR;
        return ph > 1 ? ph : 1;
    }

    private boolean isLocalFile() {
        return sourceUrl != null && sourceUrl.startsWith("file:///");
    }

    private void startSource() {
        state = STATE_LOADING;
        error = null;
        repaint();
        if (isLocalFile()) {
            fileUrl = sourceUrl;
            ownedTemp = false;
            startPlayback();
            return;
        }
        final String temp = FileUtil.createTempFile("j2qq_media_", "bin");
        if (temp == null) {
            showError("无法创建临时文件");
            return;
        }
        fileUrl = temp;
        ownedTemp = true;
        new Thread(new Runnable() {
            public void run() {
                try {
                    long n = MediaDownloader.downloadToFile(sourceUrl, temp);
                    if (!active) {
                        FileUtil.deleteQuietly(temp);
                        return;
                    }
                    if (n <= 0) {
                        throw new RuntimeException("空媒体文件");
                    }
                    postUi(new Runnable() {
                        public void run() {
                            if (active) {
                                startPlayback();
                            }
                        }
                    });
                } catch (Throwable t) {
                    FileUtil.deleteQuietly(temp);
                    final String why = describe(t);
                    postUi(new Runnable() {
                        public void run() {
                            if (active) {
                                showError("下载失败\n" + why);
                            }
                        }
                    });
                }
            }
        }).start();
    }

    private void startPlayback() {
        closePlayback();
        if (fileUrl == null) {
            showError("没有可播放的文件");
            return;
        }
        state = STATE_LOADING;
        error = null;
        repaint();
        String type = MediaType.sniffFile(fileUrl, videoHint);
        if (type == null) {
            showError("无法识别媒体格式");
            return;
        }
        FileConnection fc = null;
        InputStream in = null;
        Player p = null;
        VideoControl vc = null;
        try {
            fc = (FileConnection) Connector.open(fileUrl);
            if (!fc.exists() || fc.isDirectory()) {
                throw new RuntimeException("文件不存在");
            }
            in = fc.openInputStream();
            p = Manager.createPlayer(in, type);
            p.realize();
            if (videoHint) {
                vc = (VideoControl) p.getControl("VideoControl");
                if (vc == null) {
                    throw new RuntimeException("没有视频控制");
                }
                vc.initDisplayMode(VideoControl.USE_DIRECT_VIDEO, ui);
                vc.setDisplayLocation(0, TOP_BAR);
                vc.setDisplaySize(w, previewHeight());
            }
            fileFc = fc;
            fileIn = in;
            player = p;
            video = vc;
            p.addPlayerListener(this);
            p.start();
            if (vc != null) {
                vc.setVisible(true);
            }
            state = STATE_PLAYING;
            repaint();
        } catch (Throwable t) {
            closePlayer(p, vc);
            closeStreams(in, fc);
            player = null;
            video = null;
            fileFc = null;
            fileIn = null;
            showError("无法播放\n" + describe(t));
        }
    }

    private void showError(String why) {
        error = why;
        state = STATE_ERROR;
        repaint();
    }

    private void stopPlayback() {
        closePlayback();
        if (state == STATE_PLAYING) {
            state = STATE_STOPPED;
        }
        repaint();
    }

    private void closePlayback() {
        closePlayer(player, video);
        player = null;
        video = null;
        closeStreams(fileIn, fileFc);
        fileIn = null;
        fileFc = null;
    }

    private void deleteIfOwned() {
        if (ownedTemp && fileUrl != null) {
            FileUtil.deleteQuietly(fileUrl);
        }
        fileUrl = null;
        ownedTemp = false;
    }

    private static void closePlayer(Player p, VideoControl vc) {
        if (vc != null) {
            try { vc.setVisible(false); } catch (Throwable ignored) {}
        }
        if (p != null) {
            try { p.stop(); } catch (Throwable ignored) {}
            try { p.deallocate(); } catch (Throwable ignored) {}
            try { p.close(); } catch (Throwable ignored) {}
        }
    }

    private static void closeStreams(InputStream in, FileConnection fc) {
        if (in != null) {
            try { in.close(); } catch (Throwable ignored) {}
        }
        if (fc != null) {
            try { fc.close(); } catch (Throwable ignored) {}
        }
    }

    public void playerUpdate(Player pl, String event, Object eventData) {
        if (PlayerListener.END_OF_MEDIA.equals(event)) {
            postUi(new Runnable() {
                public void run() {
                    if (!active || player == null) {
                        return;
                    }
                    closePlayback();
                    state = STATE_ENDED;
                    repaint();
                }
            });
        } else if (PlayerListener.ERROR.equals(event)) {
            postUi(new Runnable() {
                public void run() {
                    if (active) {
                        closePlayback();
                        showError("播放失败");
                    }
                }
            });
        }
    }

    public void paint(Graphics g) {
        g.setColor(0x000000);
        g.fillRect(0, 0, w, h);
        g.setColor(0x101820);
        g.fillRect(0, 0, w, TOP_BAR);
        g.fillRect(0, h - BOTTOM_BAR, w, BOTTOM_BAR);

        g.setFont(UI.F_MED);
        g.setColor(0xFFFFFF);
        g.drawString("< 返回", 12, (TOP_BAR - UI.F_MED.getHeight()) / 2,
                Graphics.TOP | Graphics.LEFT);
        g.setFont(UI.F_SMALL);
        g.drawString(title, w / 2, (TOP_BAR - UI.F_SMALL.getHeight()) / 2,
                Graphics.TOP | Graphics.HCENTER);

        if (state == STATE_LOADING) {
            g.setFont(UI.F_MED);
            g.setColor(0xDDDDDD);
            g.drawString(ownedTemp ? "正在下载…" : "正在打开…", w / 2, h / 2,
                    Graphics.TOP | Graphics.HCENTER);
        } else if (state == STATE_ERROR) {
            g.setFont(UI.F_MED);
            g.setColor(0xFFFFFF);
            g.drawString("播放失败", w / 2, h / 2 - 14, Graphics.TOP | Graphics.HCENTER);
            g.setFont(UI.F_SMALL);
            g.setColor(0xAAAAAA);
            g.drawString(UI.cut(error == null ? "" : error, 30), w / 2, h / 2 + 8,
                    Graphics.TOP | Graphics.HCENTER);
        } else if (!videoHint) {
            g.setFont(UI.F_MED);
            g.setColor(0xEEEEEE);
            String status = state == STATE_PLAYING ? "正在播放" : (state == STATE_ENDED ? "播放结束" : "已停止");
            g.drawString("♪ " + status, w / 2, h / 2 - 8, Graphics.TOP | Graphics.HCENTER);
            g.setFont(UI.F_SMALL);
            g.setColor(0xAAAAAA);
            g.drawString(UI.cut(title + " · 音频", 28), w / 2, h / 2 + 18,
                    Graphics.TOP | Graphics.HCENTER);
        } else if (state == STATE_STOPPED || state == STATE_ENDED) {
            g.setFont(UI.F_MED);
            g.setColor(0xDDDDDD);
            g.drawString(state == STATE_ENDED ? "播放结束" : "已停止", w / 2, h / 2,
                    Graphics.TOP | Graphics.HCENTER);
        }

        if (state == STATE_PLAYING || state == STATE_STOPPED || state == STATE_ENDED) {
            drawControl(g);
        }
    }

    private void drawControl(Graphics g) {
        int bw = 76;
        int bh = 34;
        int bx = w / 2 - bw / 2;
        int by = h - bh - 15;
        g.setColor(UI.C_ACCENT);
        g.fillRoundRect(bx, by, bw, bh, 8, 8);
        String label = state == STATE_PLAYING ? "停止" : (state == STATE_ENDED ? "重播" : "播放");
        g.setFont(UI.F_MED);
        g.setColor(0xFFFFFF);
        g.drawString(label, bx + bw / 2, by + (bh - UI.F_MED.getHeight()) / 2,
                Graphics.TOP | Graphics.HCENTER);
    }

    private boolean hitBack(int px, int py) {
        return px < 92 && py < TOP_BAR;
    }

    private boolean hitControl(int px, int py) {
        return px >= w / 2 - 50 && px <= w / 2 + 50 && py >= h - 56 && py < h - 8;
    }

    public void pointerPressed(int px, int py) {
        if (hitBack(px, py)) {
            ui.back();
            return;
        }
        if (hitControl(px, py)) {
            if (state == STATE_PLAYING) {
                stopPlayback();
            } else if (state == STATE_STOPPED || state == STATE_ENDED) {
                startPlayback();
            }
        }
    }

    public boolean onBack() {
        return false;
    }

    private void postUi(final Runnable r) {
        try {
            ui.getMidlet().getDisplay().callSerially(new Runnable() {
                public void run() {
                    if (active) {
                        r.run();
                    }
                }
            });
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
        if (m.length() > 100) {
            m = m.substring(0, 100);
        }
        return m;
    }
}
