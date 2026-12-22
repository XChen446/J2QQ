package com.qq.client.ui.screens;

import java.io.InputStream;
import java.util.Vector;

import javax.microedition.io.Connector;
import javax.microedition.io.file.FileConnection;
import javax.microedition.lcdui.Graphics;
import javax.microedition.media.Manager;
import javax.microedition.media.Player;
import javax.microedition.media.PlayerListener;
import javax.microedition.media.control.RateControl;
import javax.microedition.media.control.VideoControl;

import com.qq.client.model.Message;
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

    /** 当前消息上下文相关的动作交给聊天页;播放页不直接持有聊天页引用 */
    public interface Callback {
        void onForward(Message m);
        void onFavorite(Message m);
        void onLocate(Message m);
    }

    private static final int STATE_LOADING = 0;
    private static final int STATE_PLAYING = 1;
    private static final int STATE_STOPPED = 2;
    private static final int STATE_ENDED = 3;
    private static final int STATE_ERROR = 4;

    private static final int TOP_BAR = 36;
    private static final int BOTTOM_BAR = 112;
    private static final int[] RATE_OPTIONS = { 50000, 100000, 150000, 200000 };
    private static final String[] RATE_LABELS = { "0.5x", "1x", "1.5x", "2x" };

    private final Vector playlist;
    private final Callback callback;
    private int currentIndex;
    private String title;
    private String sourceUrl;
    private boolean videoHint;
    private Message context;

    private volatile boolean active;
    private volatile int sourceSeq;
    private boolean menuOpen;
    private int state = STATE_LOADING;
    private String error;
    private String fileUrl;
    private boolean ownedTemp;

    private Player player;
    private VideoControl video;
    private RateControl rateControl;
    private int rateIndex = 1;
    private int rateMilli = 100000;
    private long duration = -1;
    private long position;
    private long pendingSeekMs = -1;
    private boolean dragging;
    private Thread progressThread;
    private FileConnection fileFc;
    private InputStream fileIn;

    public MediaPlayerScreen(Vector playlist, int index, Callback callback) {
        this.playlist = playlist;
        this.currentIndex = index;
        this.callback = callback;
        if (playlist != null && index >= 0 && index < playlist.size()) {
            Message m = (Message) playlist.elementAt(index);
            this.context = m;
            this.videoHint = m.media == Message.MEDIA_VIDEO;
            this.sourceUrl = m.mediaUrl;
            this.title = this.videoHint ? "视频" : "音频";
        }
    }

    public void init(UIManager u) {
        super.init(u);
    }

    public void onShow() {
        active = true;
        menuOpen = false;
        startProgressThread();
        startSource();
    }

    public void onHide() {
        active = false;
        sourceSeq++;
        menuOpen = false;
        dragging = false;
        closePlayback();
        deleteIfOwned();
    }

    private void startProgressThread() {
        if (progressThread != null && progressThread.isAlive()) {
            return;
        }
        progressThread = new Thread(new Runnable() {
            public void run() {
                while (active) {
                    try {
                        Thread.sleep(200);
                    } catch (Throwable t) {
                        return;
                    }
                    if (!active) {
                        return;
                    }
                    postUi(new Runnable() {
                        public void run() {
                            pollProgress();
                        }
                    });
                }
            }
        });
        progressThread.start();
    }

    private void pollProgress() {
        if (player == null || dragging) {
            return;
        }
        try {
            long d = player.getDuration();
            if (d > 0) {
                duration = d;
            }
            long p = player.getMediaTime();
            if (p >= 0) {
                position = p;
            }
            repaint();
        } catch (Throwable ignored) {
        }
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
        duration = -1;
        position = 0;
        pendingSeekMs = -1;
        dragging = false;
        repaint();
        if (sourceUrl == null || sourceUrl.length() == 0) {
            showError("没有可播放的链接");
            return;
        }
        if (isLocalFile()) {
            fileUrl = sourceUrl;
            ownedTemp = false;
            startPlayback();
            return;
        }
        final int seq = ++sourceSeq;
        final String temp = FileUtil.createTempFile("j2qq_media_" + seq + "_", "bin");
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
                    if (!active || seq != sourceSeq) {
                        FileUtil.deleteQuietly(temp);
                        return;
                    }
                    if (n <= 0) {
                        throw new RuntimeException("空媒体文件");
                    }
                    postUi(new Runnable() {
                        public void run() {
                            if (active && seq == sourceSeq) {
                                startPlayback();
                            }
                        }
                    });
                } catch (Throwable t) {
                    FileUtil.deleteQuietly(temp);
                    final String why = describe(t);
                    postUi(new Runnable() {
                        public void run() {
                            if (active && seq == sourceSeq) {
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
        long seek = pendingSeekMs >= 0 ? pendingSeekMs : 0;
        pendingSeekMs = -1;
        try {
            fc = (FileConnection) Connector.open(fileUrl);
            if (!fc.exists() || fc.isDirectory()) {
                throw new RuntimeException("文件不存在");
            }
            in = fc.openInputStream();
            p = Manager.createPlayer(in, type);
            p.realize();
            try {
                long d = p.getDuration();
                if (d > 0) {
                    duration = d;
                }
            } catch (Throwable ignored) {
            }
            try {
                Object c = p.getControl("RateControl");
                if (c instanceof RateControl) {
                    rateControl = (RateControl) c;
                    try {
                        rateControl.setRate(rateMilli);
                    } catch (Throwable rt) {
                        rateControl = null;
                    }
                } else {
                    rateControl = null;
                }
            } catch (Throwable ignored) {
                rateControl = null;
            }
            if (seek > 0) {
                try {
                    p.setMediaTime(seek);
                    position = seek;
                } catch (Throwable ignored) {
                }
            }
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
            rateControl = null;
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
        if (player != null) {
            try {
                long pos = player.getMediaTime();
                if (pos >= 0) {
                    position = pos;
                }
            } catch (Throwable ignored) {
            }
        }
        pendingSeekMs = position;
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
        rateControl = null;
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
                    if (duration > 0) {
                        position = duration;
                    }
                    pendingSeekMs = 0;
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
        g.setFont(UI.F_MED);
        g.setColor(0xFFFFFF);
        g.drawString("···", w - 10, (TOP_BAR - UI.F_MED.getHeight()) / 2,
                Graphics.TOP | Graphics.RIGHT);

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

        if (state == STATE_PLAYING || state == STATE_STOPPED
                || state == STATE_ENDED || state == STATE_ERROR) {
            drawBottom(g);
        }
        if (menuOpen) {
            drawMenu(g);
        }
    }

    private int bottomTop() {
        return h - BOTTOM_BAR;
    }

    private int sliderLeft() {
        return 20;
    }

    private int sliderRight() {
        return w - 20;
    }

    private int sliderY() {
        return bottomTop() + 34;
    }

    private int playButtonY() {
        return bottomTop() + 52;
    }

    private void drawBottom(Graphics g) {
        int top = bottomTop();
        int sy = sliderY();
        g.setFont(UI.F_SMALL);
        g.setColor(0xDDDDDD);
        g.drawString(formatTime(position), sliderLeft(), top + 4, Graphics.TOP | Graphics.LEFT);
        g.drawString(duration > 0 ? formatTime(duration) : "--:--",
                sliderRight(), top + 4, Graphics.TOP | Graphics.RIGHT);
        g.setColor(0x3A4654);
        g.fillRect(sliderLeft(), sy, sliderRight() - sliderLeft(), 4);
        if (duration > 0) {
            long p = position < 0 ? 0 : position;
            if (p > duration) {
                p = duration;
            }
            int sw = (int) ((sliderRight() - sliderLeft()) * p / duration);
            g.setColor(UI.C_ACCENT);
            g.fillRect(sliderLeft(), sy, sw, 4);
            int tx = sliderLeft() + sw;
            g.fillArc(tx - 7, sy - 5, 14, 14, 0, 360);
        }
        int by = playButtonY();
        drawSmallButton(g, w * 15 / 100, by, "上一", hasPrev());
        String playLabel = state == STATE_PLAYING ? "停止"
                : (state == STATE_ENDED ? "重播" : "播放");
        drawSmallButton(g, w * 38 / 100, by, playLabel, state != STATE_ERROR);
        drawSmallButton(g, w * 62 / 100, by, "下一", hasNext());
        if (rateControl != null && player != null) {
            drawSmallButton(g, w * 85 / 100, by, RATE_LABELS[rateIndex], true);
        }
    }

    private void drawSmallButton(Graphics g, int cx, int y, String label, boolean enabled) {
        int bw = 62;
        int bh = 38;
        int bx = cx - bw / 2;
        g.setColor(state == STATE_PLAYING && "停止".equals(label) ? UI.C_ACCENT : 0x263442);
        g.fillRoundRect(bx, y, bw, bh, 7, 7);
        g.setFont(UI.F_SMALL);
        g.setColor(enabled ? 0xFFFFFF : 0x6B7785);
        g.drawString(label, cx, y + (bh - UI.F_SMALL.getHeight()) / 2,
                Graphics.TOP | Graphics.HCENTER);
    }

    private static String formatTime(long ms) {
        if (ms < 0) {
            return "--:--";
        }
        long sec = ms / 1000;
        long m = sec / 60;
        long s = sec % 60;
        StringBuffer sb = new StringBuffer();
        sb.append(m);
        sb.append(':');
        if (s < 10) {
            sb.append('0');
        }
        sb.append(s);
        return sb.toString();
    }

    private boolean hasPrev() {
        return playlist != null && currentIndex > 0;
    }

    private boolean hasNext() {
        return playlist != null && currentIndex + 1 < playlist.size();
    }

    private void prevMedia() {
        if (hasPrev()) {
            switchTo(currentIndex - 1);
        }
    }

    private void nextMedia() {
        if (hasNext()) {
            switchTo(currentIndex + 1);
        }
    }

    private void switchTo(int index) {
        if (playlist == null || index < 0 || index >= playlist.size()) {
            return;
        }
        sourceSeq++;
        closePlayback();
        deleteIfOwned();
        duration = -1;
        position = 0;
        pendingSeekMs = -1;
        dragging = false;
        currentIndex = index;
        Message m = (Message) playlist.elementAt(index);
        context = m;
        videoHint = m.media == Message.MEDIA_VIDEO;
        sourceUrl = m.mediaUrl;
        title = videoHint ? "视频" : "音频";
        menuOpen = false;
        startSource();
    }

    private void cycleRate() {
        if (rateControl == null) {
            return;
        }
        int next = (rateIndex + 1) % RATE_OPTIONS.length;
        try {
            rateControl.setRate(RATE_OPTIONS[next]);
            rateIndex = next;
            rateMilli = RATE_OPTIONS[next];
        } catch (Throwable t) {
            rateControl = null;
            ui.alert("本机不支持倍速");
        }
        repaint();
    }

    private void updateDrag(int px) {
        if (duration <= 0) {
            return;
        }
        int left = sliderLeft();
        int right = sliderRight();
        if (px < left) {
            px = left;
        }
        if (px > right) {
            px = right;
        }
        position = (long) (right - left == 0 ? 0 : (px - left)) * duration / (right - left);
        repaint();
    }

    private void seekTo(long ms) {
        if (duration > 0) {
            if (ms < 0) {
                ms = 0;
            }
            if (ms > duration) {
                ms = duration;
            }
        }
        position = ms;
        if (player != null) {
            try {
                player.setMediaTime(ms);
            } catch (Throwable t) {
                ui.alert("当前位置不支持跳转");
            }
        } else {
            pendingSeekMs = ms;
        }
        repaint();
    }

    private static final String[] MENU_LABELS = {
            "转发给好友/群", "收藏", "保存到手机",
            "其他应用打开", "定位聊天", "取消"
    };

    private int sheetHeight() {
        return 34 + 3 * 44 + 8;
    }

    private int sheetTop() {
        return h - sheetHeight();
    }

    private int cellWidth() {
        return (w - 24 - 8) / 2;
    }

    private int itemX(int col) {
        return 12 + col * (cellWidth() + 8);
    }

    private int itemY(int row) {
        return sheetTop() + 34 + row * 44;
    }

    private void drawMenu(Graphics g) {
        int top = sheetTop();
        g.setColor(0xF5F7FA);
        g.fillRect(0, top, w, h - top);
        g.setColor(0x101820);
        g.fillRect(0, top, w, 1);
        g.setFont(UI.F_MED);
        g.setColor(0x222222);
        g.drawString("更多", 14, top + 9, Graphics.TOP | Graphics.LEFT);
        g.setColor(0x666666);
        g.drawString("×", w - 22, top + 8, Graphics.TOP | Graphics.HCENTER);
        for (int i = 0; i < MENU_LABELS.length; i++) {
            int col = i % 2;
            int row = i / 2;
            int x = itemX(col);
            int y = itemY(row);
            int cw = cellWidth();
            g.setColor(0xFFFFFF);
            g.fillRoundRect(x, y, cw, 36, 6, 6);
            g.setColor(0xDDE3EA);
            g.drawRoundRect(x, y, cw - 1, 35, 6, 6);
            g.setFont(UI.F_SMALL);
            g.setColor(UI.C_TEXT);
            g.drawString(MENU_LABELS[i], x + cw / 2,
                    y + (36 - UI.F_SMALL.getHeight()) / 2,
                    Graphics.TOP | Graphics.HCENTER);
        }
    }

    private void setMenu(boolean open) {
        menuOpen = open;
        if (video != null) {
            try {
                video.setVisible(!open && state == STATE_PLAYING);
            } catch (Throwable ignored) {
            }
        }
        repaint();
    }

    private boolean hitMore(int px, int py) {
        return px >= w - 64 && py < TOP_BAR;
    }

    private boolean hitMenuClose(int px, int py) {
        return menuOpen && px >= w - 46 && py >= sheetTop() && py < sheetTop() + 34;
    }

    private int hitMenuItem(int px, int py) {
        if (!menuOpen) {
            return -1;
        }
        int top = sheetTop();
        if (py < top + 34) {
            return -1;
        }
        int row = (py - top - 34) / 44;
        if (row < 0 || row >= 3) {
            return -1;
        }
        int relY = py - (top + 34) - row * 44;
        if (relY > 36) {
            return -1;
        }
        for (int i = 0; i < MENU_LABELS.length; i++) {
            if (i / 2 == row) {
                int x = itemX(i % 2);
                if (px >= x && px < x + cellWidth()) {
                    return i;
                }
            }
        }
        return -1;
    }

    private void performMenu(int index) {
        setMenu(false);
        if (index == 5) {
            return;
        }
        if (index == 0) {
            if (context == null || callback == null) {
                ui.alert("没有可转发的消息上下文");
                return;
            }
            ui.back();
            callback.onForward(context);
        } else if (index == 1) {
            if (context == null || callback == null) {
                ui.alert("没有可收藏的消息上下文");
                return;
            }
            callback.onFavorite(context);
        } else if (index == 2) {
            saveToPhone();
        } else if (index == 3) {
            openExternalSource();
        } else if (index == 4) {
            if (context != null && callback != null) {
                ui.back();
                callback.onLocate(context);
            } else {
                ui.back();
            }
        }
    }

    private String savedExt() {
        String t = MediaType.sniffFile(fileUrl, videoHint);
        if ("video/3gpp".equals(t)) {
            return "3gp";
        }
        if ("video/webm".equals(t)) {
            return "webm";
        }
        if ("video/x-msvideo".equals(t)) {
            return "avi";
        }
        if ("video/x-matroska".equals(t)) {
            return "mkv";
        }
        if ("audio/amr".equals(t)) {
            return "amr";
        }
        if ("audio/x-wav".equals(t)) {
            return "wav";
        }
        if ("audio/mp4".equals(t)) {
            return "m4a";
        }
        if ("audio/ogg".equals(t)) {
            return "ogg";
        }
        if ("audio/flac".equals(t)) {
            return "flac";
        }
        if ("audio/midi".equals(t)) {
            return "mid";
        }
        if ("audio/aac".equals(t)) {
            return "aac";
        }
        return videoHint ? "mp4" : "mp3";
    }

    private void saveToPhone() {
        if (fileUrl == null || fileUrl.length() == 0) {
            ui.alert("媒体尚未下载完成");
            return;
        }
        final String src = fileUrl;
        final String ext = savedExt();
        final boolean videoSave = videoHint;
        new Thread(new Runnable() {
            public void run() {
                final String saved = FileUtil.copyToSaved(src, ext, videoSave);
                postUi(new Runnable() {
                    public void run() {
                        if (saved == null) {
                            ui.alert("保存到手机失败");
                        } else {
                            ui.alert("已保存到手机");
                        }
                    }
                });
            }
        }).start();
    }

    private void openExternalSource() {
        if (sourceUrl == null || sourceUrl.length() == 0) {
            ui.alert("没有可打开的链接");
            return;
        }
        try {
            ui.getMidlet().platformRequest(sourceUrl);
        } catch (Throwable e) {
            ui.alert("无法用其他应用打开");
        }
    }

    private boolean hitBack(int px, int py) {
        return px < 92 && py < TOP_BAR;
    }

    private boolean hitSlider(int px, int py) {
        if (state != STATE_PLAYING && state != STATE_STOPPED && state != STATE_ENDED) {
            return false;
        }
        return px >= sliderLeft() - 12 && px <= sliderRight() + 12
                && py >= sliderY() - 18 && py <= sliderY() + 18;
    }

    private boolean hitButton(int px, int py, int cx) {
        return px >= cx - 31 && px <= cx + 31
                && py >= playButtonY() && py <= playButtonY() + 38;
    }

    private boolean hitPrev(int px, int py) {
        return hitButton(px, py, w * 15 / 100);
    }

    private boolean hitPlay(int px, int py) {
        return hitButton(px, py, w * 38 / 100);
    }

    private boolean hitNext(int px, int py) {
        return hitButton(px, py, w * 62 / 100);
    }

    private boolean hitSpeed(int px, int py) {
        return hitButton(px, py, w * 85 / 100);
    }

    public void pointerPressed(int px, int py) {
        if (menuOpen) {
            if (hitMore(px, py) || hitMenuClose(px, py)) {
                setMenu(false);
                return;
            }
            int item = hitMenuItem(px, py);
            if (item >= 0) {
                performMenu(item);
                return;
            }
            if (py < sheetTop()) {
                setMenu(false);
            }
            return;
        }
        if (hitMore(px, py)) {
            setMenu(true);
            return;
        }
        if (hitBack(px, py)) {
            ui.back();
            return;
        }
        if (hitSlider(px, py)) {
            dragging = true;
            updateDrag(px);
            return;
        }
        if (hitPrev(px, py)) {
            prevMedia();
            return;
        }
        if (hitNext(px, py)) {
            nextMedia();
            return;
        }
        if (hitPlay(px, py) && state != STATE_ERROR) {
            if (state == STATE_PLAYING) {
                stopPlayback();
            } else if (state == STATE_STOPPED || state == STATE_ENDED) {
                startPlayback();
            }
            return;
        }
        if (rateControl != null && player != null && hitSpeed(px, py)) {
            cycleRate();
        }
    }

    public void pointerDragged(int px, int py) {
        if (dragging) {
            updateDrag(px);
        }
    }

    public void pointerReleased(int px, int py) {
        if (dragging) {
            updateDrag(px);
            dragging = false;
            seekTo(position);
        }
    }

    public boolean onBack() {
        if (menuOpen) {
            setMenu(false);
            return true;
        }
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
