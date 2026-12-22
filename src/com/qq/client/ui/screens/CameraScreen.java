package com.qq.client.ui.screens;

import java.io.InputStream;
import java.io.OutputStream;

import javax.microedition.io.Connector;
import javax.microedition.io.file.FileConnection;
import javax.microedition.lcdui.Graphics;
import javax.microedition.lcdui.Image;
import javax.microedition.media.Manager;
import javax.microedition.media.Player;
import javax.microedition.media.control.RecordControl;
import javax.microedition.media.control.VideoControl;

import com.qq.client.net.FileUtil;
import com.qq.client.ui.Screen;
import com.qq.client.ui.UI;
import com.qq.client.ui.UIManager;

/**
 * 相机页:实时取景,轻点拍一张,长按录像松手停止。
 * 拍照/录像都有确认页:展示照片或循环回放视频,左上返回(回相机),右下发送。
 * 不直接无预览抓拍;相机不可用/取景失败时显示错误页。
 */
public class CameraScreen extends Screen {

    public interface Listener {
        void onPhoto(byte[] data);
        /** 录像临时文件 URL;所有权交给 ChatScreen/Session,由发送层关闭并删除 */
        void onVideo(String fileUrl, String contentType);
    }

    private static final int STATE_LOADING = 0;
    private static final int STATE_PREVIEW = 1;
    private static final int STATE_PHOTO_CONFIRM = 2;
    private static final int STATE_VIDEO_CONFIRM = 3;
    private static final int STATE_ERROR = 4;

    private static final int TOP_BAR = 36;
    private static final int BOTTOM_BAR = 88;
    private static final long LONG_PRESS_MS = 350;
    private static final long MAX_VIDEO_MS = 60000;

    private final Listener listener;

    private volatile boolean active;
    private volatile boolean pressed;
    private volatile boolean recording;
    private volatile int pressToken;
    private volatile int recordToken;

    private int state = STATE_LOADING;
    private String error;

    private Player cameraPlayer;
    private VideoControl cameraVideo;
    private RecordControl cameraRecord;
    private boolean videoSupported;

    private Player confirmPlayer;
    private VideoControl confirmVideo;
    private FileConnection confirmFc;
    private InputStream confirmIn;

    private FileConnection recordFc;
    private OutputStream recordOut;
    private String recordUrl;
    private byte[] photoData;
    private Image photoImg;
    private String videoUrl;
    private String videoType;
    private String videoPlaybackError;
    private boolean longPressFired;

    public CameraScreen(Listener listener) {
        this.listener = listener;
        title = "拍摄";
    }

    public void init(UIManager u) {
        super.init(u);
    }

    public void onShow() {
        active = true;
        if (state == STATE_PREVIEW) {
            return;
        }
        startCamera();
    }

    public void onHide() {
        active = false;
        pressed = false;
        pressToken++;
        recordToken++;
        stopConfirmPlayback();
        if (recording) {
            abortRecording();
        }
        stopCamera();
        discardVideoFile();
    }

    private int previewHeight() {
        int ph = h - TOP_BAR - BOTTOM_BAR;
        return ph > 1 ? ph : 1;
    }

    // ---------------- 相机取景 ----------------

    private void startCamera() {
        stopCamera();
        state = STATE_LOADING;
        error = null;
        photoData = null;
        photoImg = null;
        discardVideoFile();
        videoPlaybackError = null;
        recording = false;
        pressed = false;
        longPressFired = false;
        repaint();

        Player p = null;
        VideoControl vc = null;
        RecordControl rc = null;
        boolean video = false;
        try {
            p = Manager.createPlayer("capture://video");
            p.realize();
            vc = (VideoControl) p.getControl("VideoControl");
            rc = (RecordControl) p.getControl("RecordControl");
            if (vc == null) {
                throw new RuntimeException("没有取景控制");
            }
            vc.initDisplayMode(VideoControl.USE_DIRECT_VIDEO, ui);
            vc.setDisplayLocation(0, TOP_BAR);
            vc.setDisplaySize(w, previewHeight());
            p.start();
            vc.setVisible(true);
            video = rc != null;
        } catch (Throwable tv) {
            closePlayer(p, vc);
            p = null;
            vc = null;
            rc = null;
            video = false;
            try {
                // 只支持拍照的设备:退回 capture://image,禁用录像
                p = Manager.createPlayer("capture://image");
                p.realize();
                vc = (VideoControl) p.getControl("VideoControl");
                if (vc == null) {
                    throw new RuntimeException("没有取景控制");
                }
                vc.initDisplayMode(VideoControl.USE_DIRECT_VIDEO, ui);
                vc.setDisplayLocation(0, TOP_BAR);
                vc.setDisplaySize(w, previewHeight());
                p.start();
                vc.setVisible(true);
            } catch (Throwable ti) {
                closePlayer(p, vc);
                p = null;
                vc = null;
                cameraPlayer = null;
                cameraVideo = null;
                cameraRecord = null;
                videoSupported = false;
                state = STATE_ERROR;
                error = describe(ti);
                repaint();
                return;
            }
        }
        cameraPlayer = p;
        cameraVideo = vc;
        cameraRecord = rc;
        videoSupported = video;
        state = STATE_PREVIEW;
        repaint();
    }

    private void stopCamera() {
        if (cameraVideo != null) {
            try {
                cameraVideo.setVisible(false);
            } catch (Throwable ignored) {
            }
        }
        closePlayer(cameraPlayer, cameraVideo);
        cameraPlayer = null;
        cameraVideo = null;
        cameraRecord = null;
        videoSupported = false;
    }

    private static void closePlayer(Player p, VideoControl vc) {
        if (vc != null) {
            try {
                vc.setVisible(false);
            } catch (Throwable ignored) {
            }
        }
        if (p != null) {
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
    }

    // ---------------- 拍照 / 录像 ----------------

    private void takePhoto() {
        if (cameraVideo == null || state != STATE_PREVIEW) {
            return;
        }
        try {
            byte[] data = cameraVideo.getSnapshot("encoding=jpeg&width=320&height=240");
            if (data == null || data.length == 0) {
                throw new RuntimeException("相机没有返回照片");
            }
            stopCamera();
            photoData = data;
            try {
                photoImg = Image.createImage(data, 0, data.length);
            } catch (Throwable t) {
                photoImg = null;
            }
            state = STATE_PHOTO_CONFIRM;
            repaint();
        } catch (Throwable t) {
            ui.alert("拍照失败\n" + describe(t));
        }
    }

    private void startRecording() {
        if (recording || state != STATE_PREVIEW || !videoSupported || cameraRecord == null) {
            ui.alert("本机不支持录像");
            return;
        }
        String url = null;
        try {
            url = FileUtil.createTempFile("j2qq_", "3gp");
            if (url == null) {
                throw new RuntimeException("无法创建临时文件");
            }
            FileConnection fc = (FileConnection) Connector.open(url);
            OutputStream os = fc.openOutputStream();
            recordUrl = url;
            recordFc = fc;
            recordOut = os;
            cameraRecord.setRecordStream(os);
            cameraRecord.startRecord();
            recording = true;
            final int token = ++recordToken;
            new Thread(new Runnable() {
                public void run() {
                    try {
                        Thread.sleep(MAX_VIDEO_MS);
                    } catch (Throwable ignored) {
                        return;
                    }
                    postUi(new Runnable() {
                        public void run() {
                            if (recording && token == recordToken) {
                                stopRecording();
                            }
                        }
                    });
                }
            }).start();
            repaint();
        } catch (Throwable t) {
            recording = false;
            closeRecordStream();
            recordUrl = null;
            if (url != null) {
                FileUtil.deleteQuietly(url);
            }
            ui.alert("录像失败\n" + describe(t));
        }
    }

    private void closeRecordStream() {
        if (recordOut != null) {
            try {
                recordOut.close();
            } catch (Throwable ignored) {
            }
            recordOut = null;
        }
        if (recordFc != null) {
            try {
                recordFc.close();
            } catch (Throwable ignored) {
            }
            recordFc = null;
        }
    }

    private void discardRecordFile() {
        String url = recordUrl;
        recordUrl = null;
        if (url != null) {
            FileUtil.deleteQuietly(url);
        }
    }

    /** 丢弃正在录制的文件(离页/返回时用),不进入确认页 */
    private void abortRecording() {
        recording = false;
        recordToken++;
        if (cameraRecord != null) {
            try {
                cameraRecord.stopRecord();
            } catch (Throwable ignored) {
            }
        }
        closeRecordStream();
        discardRecordFile();
    }

    private void stopRecording() {
        if (!recording) {
            return;
        }
        recording = false;
        recordToken++;
        pressed = false;
        pressToken++;
        String type = "";
        try {
            cameraRecord.stopRecord();
            cameraRecord.commit();
            type = cameraRecord.getContentType();
        } catch (Throwable t) {
            ui.alert("录像失败\n" + describe(t));
            closeRecordStream();
            discardRecordFile();
            stopCamera();
            startCamera();
            return;
        }
        closeRecordStream();
        stopCamera();
        String url = recordUrl;
        recordUrl = null;
        if (url == null) {
            ui.alert("录像为空");
            startCamera();
            return;
        }
        long size = 0;
        FileConnection fc = null;
        try {
            fc = (FileConnection) Connector.open(url);
            if (fc.exists() && !fc.isDirectory()) {
                size = fc.fileSize();
            }
        } catch (Throwable ignored) {
        } finally {
            if (fc != null) {
                try {
                    fc.close();
                } catch (Throwable ignored) {
                }
            }
        }
        if (size <= 0) {
            ui.alert("录像为空");
            FileUtil.deleteQuietly(url);
            startCamera();
            return;
        }
        videoUrl = url;
        videoType = (type == null || type.length() == 0) ? "video/3gpp" : type;
        state = STATE_VIDEO_CONFIRM;
        startVideoPlayback();
    }

    private void startVideoPlayback() {
        stopConfirmPlayback();
        videoPlaybackError = null;
        if (videoUrl == null) {
            return;
        }
        Player p = null;
        VideoControl vc = null;
        FileConnection fc = null;
        InputStream in = null;
        try {
            fc = (FileConnection) Connector.open(videoUrl);
            if (!fc.exists() || fc.isDirectory()) {
                throw new RuntimeException("录像文件不存在");
            }
            in = fc.openInputStream();
            p = Manager.createPlayer(in, videoType);
            p.realize();
            vc = (VideoControl) p.getControl("VideoControl");
            if (vc == null) {
                throw new RuntimeException("没有视频控制");
            }
            vc.initDisplayMode(VideoControl.USE_DIRECT_VIDEO, ui);
            vc.setDisplayLocation(0, TOP_BAR);
            vc.setDisplaySize(w, previewHeight());
            p.setLoopCount(-1);
            p.start();
            vc.setVisible(true);
            confirmPlayer = p;
            confirmVideo = vc;
            confirmFc = fc;
            confirmIn = in;
        } catch (Throwable t) {
            closePlayer(p, vc);
            closeQuietly(in, fc);
            confirmPlayer = null;
            confirmVideo = null;
            confirmFc = null;
            confirmIn = null;
            videoPlaybackError = "本机不支持视频回放";
        }
        repaint();
    }

    private static void closeQuietly(InputStream in, FileConnection fc) {
        if (in != null) {
            try {
                in.close();
            } catch (Throwable ignored) {
            }
        }
        if (fc != null) {
            try {
                fc.close();
            } catch (Throwable ignored) {
            }
        }
    }

    private void stopConfirmPlayback() {
        closePlayer(confirmPlayer, confirmVideo);
        confirmPlayer = null;
        confirmVideo = null;
        closeQuietly(confirmIn, confirmFc);
        confirmIn = null;
        confirmFc = null;
    }

    private void returnToPreview() {
        stopConfirmPlayback();
        discardVideoFile();
        startCamera();
    }

    private void discardVideoFile() {
        String url = videoUrl;
        videoUrl = null;
        videoType = null;
        if (url != null) {
            FileUtil.deleteQuietly(url);
        }
    }

    private void sendAndFinish() {
        if (state == STATE_PHOTO_CONFIRM && photoData != null) {
            byte[] data = photoData;
            stopConfirmPlayback();
            stopCamera();
            ui.back();
            if (listener != null) {
                listener.onPhoto(data);
            }
        } else if (state == STATE_VIDEO_CONFIRM && videoUrl != null) {
            String url = videoUrl;
            String type = videoType;
            videoUrl = null;
            videoType = null;
            stopConfirmPlayback();
            stopCamera();
            ui.back();
            if (listener != null) {
                listener.onVideo(url, type);
            }
        }
    }

    // ---------------- UI ----------------

    public void paint(Graphics g) {
        g.setColor(0x000000);
        g.fillRect(0, 0, w, h);
        String titleText = (state == STATE_PHOTO_CONFIRM || state == STATE_VIDEO_CONFIRM)
                ? "确认" : "拍摄";
        g.setColor(0x101820);
        g.fillRect(0, 0, w, TOP_BAR);
        g.setFont(UI.F_MED);
        g.setColor(0xFFFFFF);
        if (state != STATE_PREVIEW) {
            g.drawString("< 返回", 12, (TOP_BAR - UI.F_MED.getHeight()) / 2,
                    Graphics.TOP | Graphics.LEFT);
        }
        g.setFont(UI.F_SMALL);
        g.drawString(titleText, w / 2, (TOP_BAR - UI.F_SMALL.getHeight()) / 2,
                Graphics.TOP | Graphics.HCENTER);

        g.setColor(0x101820);
        g.fillRect(0, h - BOTTOM_BAR, w, BOTTOM_BAR);

        if (state == STATE_PREVIEW) {
            drawPreviewControls(g);
        } else if (state == STATE_LOADING) {
            g.setFont(UI.F_MED);
            g.setColor(0xDDDDDD);
            g.drawString("正在打开相机…", w / 2, h / 2, Graphics.TOP | Graphics.HCENTER);
        } else if (state == STATE_ERROR) {
            g.setFont(UI.F_MED);
            g.setColor(0xFFFFFF);
            g.drawString("相机不可用", w / 2, h / 2 - 14, Graphics.TOP | Graphics.HCENTER);
            g.setFont(UI.F_SMALL);
            g.setColor(0xAAAAAA);
            g.drawString(UI.cut(error == null ? "" : error, 28), w / 2, h / 2 + 8,
                    Graphics.TOP | Graphics.HCENTER);
        } else if (state == STATE_PHOTO_CONFIRM) {
            int areaY = TOP_BAR;
            int areaH = h - TOP_BAR - BOTTOM_BAR;
            if (photoImg != null) {
                int iw = photoImg.getWidth();
                int ih = photoImg.getHeight();
                int drawW = iw;
                int drawH = ih;
                if (drawW > w) {
                    drawH = drawH * w / drawW;
                    drawW = w;
                }
                if (drawH > areaH) {
                    drawW = drawW * areaH / drawH;
                    drawH = areaH;
                }
                g.drawImage(photoImg, w / 2, areaY + (areaH - drawH) / 2,
                        Graphics.TOP | Graphics.HCENTER);
            } else {
                g.setFont(UI.F_MED);
                g.setColor(0xDDDDDD);
                g.drawString("照片预览不可用", w / 2, areaY + areaH / 2,
                        Graphics.TOP | Graphics.HCENTER);
            }
            drawSendButton(g);
        } else if (state == STATE_VIDEO_CONFIRM) {
            if (videoPlaybackError != null) {
                g.setFont(UI.F_MED);
                g.setColor(0xDDDDDD);
                g.drawString(videoPlaybackError, w / 2, h / 2, Graphics.TOP | Graphics.HCENTER);
            }
            drawSendButton(g);
        }
    }

    private void drawPreviewControls(Graphics g) {
        String hint;
        if (recording) {
            g.setColor(UI.C_ERR);
            hint = "● 录制中  松手停止";
        } else if (videoSupported) {
            g.setColor(0xDDDDDD);
            hint = "轻点拍照 · 长按录像";
        } else {
            g.setColor(0xDDDDDD);
            hint = "轻点拍照（本机不支持录像）";
        }
        g.setFont(UI.F_SMALL);
        g.drawString(hint, w / 2, h - BOTTOM_BAR + 2, Graphics.TOP | Graphics.HCENTER);

        // 左下角取消
        int cxc = 38;
        int cyc = h - 42;
        g.setColor(0xFFFFFF);
        g.drawLine(cxc - 8, cyc - 8, cxc + 8, cyc + 8);
        g.drawLine(cxc - 8, cyc + 8, cxc + 8, cyc - 8);

        // 居中圆形快门:点按照片,长按录像
        int scx = w / 2;
        int scy = h - 42;
        g.setColor(0xFFFFFF);
        g.fillArc(scx - 26, scy - 26, 52, 52, 0, 360);
        g.setColor(0x101820);
        g.fillArc(scx - 21, scy - 21, 42, 42, 0, 360);
        g.setColor(recording ? 0xE53935 : UI.C_ACCENT);
        g.fillArc(scx - 17, scy - 17, 34, 34, 0, 360);
    }

    private void drawSendButton(Graphics g) {
        int bw = 68;
        int bh = 32;
        int bx = w - bw - 12;
        int by = h - bh - 16;
        g.setColor(UI.C_ACCENT);
        g.fillRoundRect(bx, by, bw, bh, 8, 8);
        g.setFont(UI.F_MED);
        g.setColor(0xFFFFFF);
        g.drawString("发送", bx + bw / 2, by + (bh - UI.F_MED.getHeight()) / 2,
                Graphics.TOP | Graphics.HCENTER);
    }

    private boolean hitBack(int px, int py) {
        return px < 92 && py < TOP_BAR;
    }

    private boolean hitCancel(int px, int py) {
        return px >= 0 && px < 76 && py >= h - BOTTOM_BAR && py < h;
    }

    private boolean hitShutter(int px, int py) {
        int scx = w / 2;
        int scy = h - 42;
        int dx = px - scx;
        int dy = py - scy;
        return dx * dx + dy * dy <= 32 * 32;
    }

    private boolean hitSend(int px, int py) {
        return px >= w - 94 && py >= h - 56;
    }

    // ---------------- 输入 ----------------

    public void pointerPressed(int px, int py) {
        if (hitBack(px, py)) {
            if (state == STATE_PHOTO_CONFIRM || state == STATE_VIDEO_CONFIRM) {
                returnToPreview();
            } else if (state != STATE_PREVIEW) {
                ui.back();
            }
            return;
        }
        if (state == STATE_PHOTO_CONFIRM || state == STATE_VIDEO_CONFIRM) {
            if (hitSend(px, py)) {
                sendAndFinish();
            }
            return;
        }
        if (state != STATE_PREVIEW) {
            return;
        }
        if (hitCancel(px, py)) {
            ui.back();
            return;
        }
        boolean shutter = hitShutter(px, py);
        if (!shutter && (py < TOP_BAR || py >= h - BOTTOM_BAR)) {
            return;
        }
        beginPressGesture();
    }

    private void beginPressGesture() {
        pressed = true;
        longPressFired = false;
        final int token = ++pressToken;
        new Thread(new Runnable() {
            public void run() {
                try {
                    Thread.sleep(LONG_PRESS_MS);
                } catch (Throwable ignored) {
                    return;
                }
                postUi(new Runnable() {
                    public void run() {
                        if (active && pressed && token == pressToken && state == STATE_PREVIEW
                                && !recording) {
                            longPressFired = true;
                            startRecording();
                        }
                    }
                });
            }
        }).start();
    }

    public void pointerReleased(int px, int py) {
        if (state == STATE_PREVIEW && pressed) {
            pressed = false;
            pressToken++;
            if (recording) {
                stopRecording();
            } else if (!longPressFired) {
                takePhoto();
            }
        }
    }

    public void pointerDragged(int px, int py) {
        // 取景区拖动不做事;长按录像/松手停止只由按下/松开决定
    }

    public boolean onBack() {
        if (state == STATE_PHOTO_CONFIRM || state == STATE_VIDEO_CONFIRM) {
            returnToPreview();
            return true;
        }
        if (state == STATE_PREVIEW && recording) {
            pressed = false;
            pressToken++;
            abortRecording();
            stopCamera();
            return false;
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
        if (m.length() > 120) {
            m = m.substring(0, 120);
        }
        return m;
    }
}
