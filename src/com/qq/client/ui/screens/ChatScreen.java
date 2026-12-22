package com.qq.client.ui.screens;

import java.util.Calendar;
import java.util.Date;
import java.util.Hashtable;
import java.util.Vector;

import javax.microedition.lcdui.Graphics;
import javax.microedition.lcdui.Image;

import com.qq.client.Session;
import com.qq.client.model.Friend;
import com.qq.client.model.Message;
import com.qq.client.net.FileUtil;
import com.qq.client.net.ImageLoader;
import com.qq.client.net.Json;
import com.qq.client.net.NativeGifPlayer;
import com.qq.client.net.VoicePlayer;
import com.qq.client.net.VoiceRecorder;
import com.qq.client.onebot.Api;
import com.qq.client.onebot.EventParser;
import com.qq.client.onebot.Segment;
import com.qq.client.ui.AvatarView;
import com.qq.client.ui.Button;
import com.qq.client.ui.Field;
import com.qq.client.ui.Screen;
import com.qq.client.ui.UI;
import com.qq.client.ui.UIManager;

/**
 * 聊天界面。
 *
 * 绘制逻辑(气泡、时间戳、表情面板、拖动翻页、图片缩放)整套保留 ——
 * 这部分是上一轮攒下来的资产,重写只会更慢更容易出兼容问题。
 * 换掉的是数据来源:消息不再是私有行协议的 "MSG|a|b|c" 字符串,
 * 而是 OneBot 事件解析出来的 model.Message,自带 message_id 与发送状态。
 *
 * 相比旧版多出来的:群聊里显示发言者名字。旧版把群消息当成"群发来的",
 * 一个群里所有人共用同一个气泡来源,分不清谁说的。
 */
public class ChatScreen extends Screen {

    /** 会话键 "u123" / "g456" */
    private final String friend;
    private final Vector msgs = new Vector();      // Message
    private final Vector msgLines = new Vector();  // 每条消息对应 Vector(String) 换行结果
    private final Field input = new Field("");
    private final Button btnSend = new Button("发送");
    private final Button btnEmoji = new Button("收藏");
    private final Button btnAttach = new Button("+");
    /** 输入栏最右的 +:打开图库/拍摄的小抽屉 */
    private final Button btnPlus = new Button("+");
    private final Button btnGallery = new Button("图库");
    private final Button btnCamera = new Button("拍摄");
    private boolean attachDrawerOpen;

    private boolean emojiOpen = false;
    /** 收藏表情缩略图 URL -> Image(UI 线程读写) */
    private final Hashtable favImgs = new Hashtable();
    private static final int FAV_COLS = 6;
    private static final int FAV_ROWS = 2;
    private static final int FAV_KH = 44;
    private int scrollPx = 0;      // 0 = 底部
    private boolean atBottom = true;
    private int totalH = 0;
    private int msgAreaY = UI.TITLE_H + 2;
    private int msgAreaH = 0;
    private int inputY = 0;

    private boolean msgDragging = false;
    private int msgLastY = 0;
    private int pressStartY = 0;
    private Message tapCandidate = null;
    private Message tapAny = null;
    /** 按下时命中的他人头像:长按松手后插入 @ */
    private Message tapAvatar = null;
    private int pressStartX = 0;
    private Message selMsg = null;
    private int[] menuActions;
    private long pressMs = 0;
    /** 引用回复的目标;非 null 时在输入栏上方显示预览条 */
    private Message replyTo;
    private static final int REPLY_BAR_H = 28;

    private static final int MA_NONE = 0;
    private static final int MA_RECALL = 1;
    private static final int MA_SAVE = 2;
    private static final int MA_OPEN = 3;
    private static final int MA_RESEND = 4;
    private static final int MA_QUOTE = 5;
    private static final int MA_MULTI = 6;
    private static final int MA_FAV = 7;
    private static final int MA_ESSENCE = 8;

    /** 多选模式:输入栏换成底部操作栏;选中集保存 Message 引用 */
    private boolean selectionMode;
    private final Vector selectedMsgs = new Vector();
    private boolean openingForward;
    private int mediaGeneration;

    private static final String[] SELECTION_ACTIONS = { "逐条转发", "合并转发", "保存到手机", "收藏", "退出" };
    private static final int FORWARD_SEQ = 1;
    private static final int FORWARD_MERGE = 2;
    private static final class ForwardState {
        int mode;
        String target;
        Vector items;
        Vector nodes;
        int index;
        int ok;
        int epoch;
        final Vector errors = new Vector();
    }
    private ForwardState forwarding;
    private interface FileSaveDone {
        void saved(String path);
    }
    private static final class SaveTask {
        String url;
        String label;
    }
    private static final class SaveState {
        Vector tasks;
        int index;
        int ok;
        final Vector errors = new Vector();
    }
    private SaveState saving;
    private static final class CollectState {
        Vector items;
        int index;
        int ok;
        int epoch;
        final Vector errors = new Vector();
    }
    private CollectState collecting;
    /** 输入框里由长按头像插入的 @ 目标;发送时组装成 at 段 */
    private final Vector pendingMentions = new Vector();
    private boolean loadingOlder;
    private boolean noMoreOlder;
    /** 首批历史:每个 ChatScreen 只请求一次;失败/离开后允许重试 */
    private boolean initialHistoryLoaded;
    private boolean initialHistoryPending;
    /** 请求标识:同键的新旧 ChatScreen 不会收对方的迟到回调 */
    private int initialHistoryTicket = -1;
    private int olderTicket = -1;
    /** 首批 20 条;往上翻一页 50 条(少发几次请求,文本几十条对 CLDC 不算大) */
    private static final int HISTORY_FIRST = 20;
    private static final int HISTORY_PAGE = 50;
    /** 松手后安静 250ms 才发请求,避免快速滚动连续打历史接口 */
    private static final long OLDER_SETTLE_MS = 250;
    private long lastScrollMs;
    private long olderToken;

    /** 全屏看图(非空即处于看图模式):黑底、按屏幕等比缩放、单击退出 */
    private Image viewerImg;
    private int viewerSeq;
    /** 全屏看图的 MMAPI 原生 GIF 播放(可选,设备不支持就退回静态首帧) */
    private NativeGifPlayer nativeGif;
    /** 半透明 GIF 角标的缓存图(第一次画时生成) */
    private Image gifBadge;
    /** 全屏看图底部的单行提示(空=不显示);不能用会盖住图片的弹窗 */
    private String viewerHint;

    /** 语音模式:输入框换成「按住 说话」条 */
    private boolean voiceMode;
    /** 从语音条按下的这一手还没松(用来吞掉相应的 move/release) */
    private boolean voiceGesture;
    private boolean voiceCancel;
    private boolean voiceStarted;
    private int voiceSeconds;
    private int voicePressY;
    private VoiceRecorder voiceRecorder;
    private int voiceSeq;

    /** 收到的语音:0 空闲 / 1 加载中 / 2 播放中;voicePlayMsg 为 UI 当前标出的那条 */
    private VoicePlayer voicePlayer;
    private Message voicePlayMsg;
    private int voicePlayState;
    private int voicePlaySeq;
    private boolean voiceDirectTried;
    private String voiceExpectedType;

    /** 麦克风按钮:短按切语音,长按开相册 */
    private boolean attachPressed;
    private int attachPressX;
    private int attachPressY;
    private long attachPressMs;
    private static final long LONG_PRESS_MS = 500;

    public ChatScreen(String friend) {
        this.friend = friend;
    }

    public String getFriend() {
        return friend;
    }

    public boolean hasMessages() {
        return msgs.size() > 0;
    }

    public boolean hasPendingSend() {
        for (int i = 0; i < msgs.size(); i++) {
            if (((Message) msgs.elementAt(i)).state == Message.ST_SENDING) {
                return true;
            }
        }
        return false;
    }

    /** 最后一条消息预览(会话列表用);群聊按 QQ 习惯带发送者前缀 */
    public String getLastPreview() {
        for (int i = msgs.size() - 1; i >= 0; i--) {
            Message m = (Message) msgs.elementAt(i);
            if (m.countable()) {
                if (session.isGroup(friend)) {
                    String who = m.sender;
                    if (who == null || who.length() == 0) {
                        who = m.me ? session.user : "成员";
                    }
                    return who + ": " + m.text;
                }
                return m.text;
            }
        }
        return "";
    }

    /** 最后一条消息时间(秒),无则 0 */
    public long getLastTime() {
        for (int i = msgs.size() - 1; i >= 0; i--) {
            Message m = (Message) msgs.elementAt(i);
            if (m.time > 0) {
                return m.time;
            }
        }
        return 0;
    }

    public void init(UIManager u) {
        super.init(u);
        if (laidOut) {
            return;
        }
        laidOut = true;
        title = session.displayName(friend);
        inputY = h - 40;
        msgAreaY = UI.TITLE_H + 2;
        msgAreaH = inputY - msgAreaY - 2;
        input.showLabel = false;
        input.maxLen = 200;
        input.openNativeOnFire = false;
        input.onEnter = new Runnable() {
            public void run() {
                doSend();
            }
        };
        btnEmoji.x = 4; btnEmoji.y = inputY + 3; btnEmoji.width = 40; btnEmoji.height = 34;
        btnEmoji.primary = false;
        btnAttach.x = 46; btnAttach.y = inputY + 3; btnAttach.width = 32; btnAttach.height = 34;
        btnAttach.primary = false;
        btnAttach.label = ""; // 图标由 paintMicIcon 画,避免字体没有麦克风字形
        input.x = 82; input.y = inputY + 3; input.width = w - 166; input.height = 34;
        btnSend.x = w - 82; btnSend.y = inputY + 3; btnSend.width = 46; btnSend.height = 34;
        btnPlus.x = w - 32; btnPlus.y = inputY + 3; btnPlus.width = 28; btnPlus.height = 34;
        btnPlus.primary = false;
        int drawerX = w - 140;
        int drawerY = inputY - 96;
        btnGallery.x = drawerX + 8; btnGallery.y = drawerY + 8;
        btnGallery.width = 116; btnGallery.height = 34; btnGallery.primary = false;
        btnGallery.visible = false;
        btnCamera.x = drawerX + 8; btnCamera.y = drawerY + 48;
        btnCamera.width = 116; btnCamera.height = 34; btnCamera.primary = false;
        btnCamera.visible = false;
        btnEmoji.action = new Runnable() {
            public void run() {
                if (voiceMode) {
                    setVoiceMode(false);
                    return;
                }
                emojiOpen = !emojiOpen;
                if (emojiOpen && !session.favoritesLoaded) {
                    session.requestFavoriteFaces();
                }
                repaint();
            }
        };
        btnSend.action = new Runnable() {
            public void run() {
                doSend();
            }
        };
        btnAttach.action = new Runnable() {
            public void run() {
                openPicker();
            }
        };
        btnPlus.action = new Runnable() {
            public void run() {
                toggleAttachDrawer();
            }
        };
        btnGallery.action = new Runnable() {
            public void run() {
                closeAttachDrawer();
                openPicker();
            }
        };
        btnCamera.action = new Runnable() {
            public void run() {
                openCamera();
            }
        };
        add(btnEmoji);
        add(btnAttach);
        add(input);
        add(btnSend);
        add(btnPlus);
        add(btnGallery);
        add(btnCamera);
        setFocus(input);
    }

    private void toggleAttachDrawer() {
        if (voiceMode || selectionMode) {
            return;
        }
        attachDrawerOpen = !attachDrawerOpen;
        btnGallery.visible = attachDrawerOpen;
        btnCamera.visible = attachDrawerOpen;
        emojiOpen = false;
        repaint();
    }

    private void closeAttachDrawer() {
        if (!attachDrawerOpen && !btnGallery.visible && !btnCamera.visible) {
            return;
        }
        attachDrawerOpen = false;
        btnGallery.visible = false;
        btnCamera.visible = false;
        repaint();
    }

    private boolean hitAttachDrawer(int px, int py) {
        return px >= w - 140 && px < w - 8 && py >= inputY - 96 && py < inputY - 6;
    }

    private void paintAttachDrawer(Graphics g) {
        int x = w - 140;
        int y = inputY - 96;
        g.setColor(UI.C_CARD);
        g.fillRoundRect(x, y, 132, 90, 10, 10);
        g.setColor(UI.C_CARD_BD);
        g.drawRoundRect(x, y, 131, 89, 10, 10);
        btnGallery.paint(g);
        btnCamera.paint(g);
    }

    private void openCamera() {
        closeAttachDrawer();
        ui.push(new CameraScreen(new CameraScreen.Listener() {
            public void onPhoto(byte[] data) {
                sendPickedImage(data, "camera.jpg");
            }

            public void onVideo(String fileUrl, String contentType) {
                sendPickedVideoFile(fileUrl, contentType);
            }
        }));
    }

    /** 聊天媒体播放:远程 url 由播放页流式落盘,本地 file:/// 直接播放 */
    private void openMediaPlayer(Message m) {
        String url = m.mediaUrl;
        if (url == null || url.length() == 0) {
            ui.alert("该媒体没有可用链接");
            return;
        }
        Vector playlist = new Vector();
        int index = -1;
        for (int i = 0; i < msgs.size(); i++) {
            Message x = (Message) msgs.elementAt(i);
            if ((x.media == Message.MEDIA_VIDEO || x.media == Message.MEDIA_AUDIO)
                    && x.mediaUrl != null && x.mediaUrl.length() > 0) {
                if (x == m) {
                    index = playlist.size();
                }
                playlist.addElement(x);
            }
        }
        if (index < 0) {
            playlist.removeAllElements();
            playlist.addElement(m);
            index = 0;
        }
        ui.push(new MediaPlayerScreen(playlist, index,
                new MediaPlayerScreen.Callback() {
                    public void onForward(Message msg) {
                        if (!selectable(msg)) {
                            ui.alert("该消息无法转发");
                            return;
                        }
                        enterSelection(msg);
                        startForward(FORWARD_SEQ);
                    }

                    public void onFavorite(Message msg) {
                        session.createCollection(collectRawData(msg), collectBrief(msg));
                    }

                    public void onLocate(Message msg) {
                        // 播放页已经返回聊天页
                    }
                }));
    }

    private void paintMediaCard(Graphics g, Message m, int bx, int contentTop, int bw, int bh) {
        int left = bx + 6;
        int top = contentTop + 4;
        int cardW = Math.max(1, bw - 12);
        int cardH = Math.max(1, bh - 8);
        g.setColor(0xEEF2F6);
        g.fillRoundRect(left, top, cardW, cardH, 6, 6);
        g.setColor(UI.C_ACCENT);
        int cx = left + 16;
        int cy = top + cardH / 2;
        g.fillTriangle(cx - 4, cy - 6, cx - 4, cy + 6, cx + 6, cy);
        g.setFont(UI.F_SMALL);
        g.setColor(UI.C_TEXT);
        g.drawString(m.media == Message.MEDIA_VIDEO ? "视频" : "音频",
                left + 28, top + (cardH - UI.F_SMALL.getHeight()) / 2,
                Graphics.TOP | Graphics.LEFT);
    }

    /** 打开相册选择图片并发送 */
    private void openPicker() {
        ui.push(new PickerScreen(new PickerScreen.Callback() {
            public void onPicked(byte[] data, String name) {
                sendPickedImage(data, name);
            }
        }));
    }

    private void sendPickedImage(byte[] data, String name) {
        String localId = newLocalId();
        if (!session.sendImage(friend, data, name, localId)) {
            ui.alert("图片过大或读取失败\n(上限 400KB)");
            return;
        }
        addLocalImage(data, localId);
    }

    private void sendPickedVideoFile(String fileUrl, String contentType) {
        String localId = newLocalId();
        if (!session.sendVideoFile(friend, fileUrl, localId)) {
            FileUtil.deleteQuietly(fileUrl);
            ui.alert("视频发送失败");
            return;
        }
        Message m = new Message("[视频]", true);
        m.time = System.currentTimeMillis() / 1000;
        m.localId = localId;
        m.state = Message.ST_SENDING;
        m.media = Message.MEDIA_VIDEO;
        m.mediaUrl = fileUrl;
        addMessage(m);
        session.touchConversation(friend);
    }

    /** 本地回显自己发出的图片 */
    private void addLocalImage(byte[] data, String localId) {
        Message m = new Message("[图片]", true);
        m.time = System.currentTimeMillis() / 1000;
        m.localId = localId;
        m.state = Message.ST_SENDING;
        m.media = Message.MEDIA_IMAGE;
        m.mediaUrl = "local";
        m.gif = ImageLoader.isGifData(data);
        try {
            Image src = ImageLoader.decodeImage(data);
            if (src == null) {
                throw new RuntimeException("image too large");
            }
            int iw = src.getWidth();
            int ih = src.getHeight();
            int maxW = maxBubbleW() - 16;
            if (maxW > 150) {
                maxW = 150;
            }
            int sw = iw;
            int sh = ih;
            if (sw > maxW) {
                sh = sh * maxW / sw;
                sw = maxW;
            }
            if (sh > 150) {
                sw = sw * 150 / sh;
                sh = 150;
            }
            if (sw < 1) {
                sw = 1;
            }
            if (sh < 1) {
                sh = 1;
            }
            m.img = scaleNearest(src, sw, sh);
            m.imgW = sw;
            m.imgH = sh;
            m.imgState = 2;
        } catch (Throwable e) {
            m.imgState = 3;
        }
        addMessage(m);
        session.touchConversation(friend);
    }

    /**
     * 点收藏表情:客户端先下载(自己的 TLS 能取到 qpic),再走 base64 发送。
     * 不把 URL 直接交给协议端 —— 实测当前 SnowLuma 的 fetch 对 qpic/qlogo
     * 都 fetch failed,URL 直发必败;base64 是跨协议端最稳的路。
     */
    private void sendFavorite(final String url) {
        emojiOpen = false;
        setFocus(input);
        repaint();
        ImageLoader.loadRaw(url, new ImageLoader.RawListener() {
            public void bytesLoaded(String u, final byte[] data) {
                try {
                    ui.getMidlet().getDisplay().callSerially(new Runnable() {
                        public void run() {
                            if (data == null || data.length == 0) {
                                ui.alert("收藏表情下载失败");
                                return;
                            }
                            String localId = newLocalId();
                            if (!session.sendImage(friend, data, "face", localId)) {
                                ui.alert("图片过大或发送失败");
                                return;
                            }
                            addLocalImage(data, localId);
                            session.touchConversation(friend);
                            repaint();
                        }
                    });
                } catch (Throwable ignored) {
                }
            }
        });
    }

    public void onShow() {
        Friend f = session.getFriend(friend);
        if (f != null) {
            f.unread = 0;
        }
        session.clearUnread(friend);
        if (!session.demoMode && !initialHistoryLoaded && !initialHistoryPending) {
            // 不要只在空列表时请求:打开前收到的实时消息/系统行也算已有内容,
            // 首批历史仍应回填,否则这个会话在整个进程生命周期里都没有上下文。
            initialHistoryPending = true;
            loadingOlder = false;
            noMoreOlder = false;
            initialHistoryTicket = session.requestHistory(friend, HISTORY_FIRST);
        }
        repaint();
    }

    public void onHide() {
        cancelVoice(); // 离开聊天页时把还没说完的录音丢掉
        closeAttachDrawer();
        stopVoicePlayback();
        stopNativeGif();
        mediaGeneration++;
        releaseMediaThumbs();
        if (!initialHistoryLoaded) {
            initialHistoryPending = false; // 回填没回来就离开:下次打开再试
        }
    }

    /** 首批历史请求失败:下次打开可以重试。只接受当前请求的结果。 */
    public void historyFailed(int ticket) {
        if (ticket != initialHistoryTicket) {
            return;
        }
        initialHistoryTicket = -1;
        initialHistoryPending = false;
    }

    /** 断线/切连接:取消页面上的在途状态,恢复后再按需重取。 */
    public void onConnectionLost() {
        loadingOlder = false;
        initialHistoryPending = false;
        olderTicket = -1;
        stopVoicePlayback();
        if (forwarding != null) {
            abortForward(forwarding, "连接已断开");
        }
        if (collecting != null) {
            abortCollect(collecting, "连接已断开");
        }
    }

    private void abortForward(ForwardState st, String why) {
        if (forwarding != st) {
            return;
        }
        forwarding = null;
        repaint();
        StringBuffer b = new StringBuffer();
        b.append("转发已中止: ").append(why == null ? "失败" : why);
        b.append((char) 10).append("已成功 ").append(st.ok).append('/').append(st.items.size());
        if (st.errors.size() > 0) {
            b.append("，失败 ").append(st.errors.size()).append(" 条");
        }
        ui.alert(b.toString());
    }

    private void abortCollect(CollectState st, String why) {
        if (collecting != st) {
            return;
        }
        collecting = null;
        repaint();
        StringBuffer b = new StringBuffer();
        b.append("收藏已中止: ").append(why == null ? "失败" : why);
        b.append((char) 10).append("已成功 ").append(st.ok).append('/').append(st.items.size());
        if (st.errors.size() > 0) {
            b.append("，失败 ").append(st.errors.size()).append(" 条");
        }
        ui.alert(b.toString());
    }

    // ---------------- 消息追加 ----------------

    /**
     * 追加一条消息。Session 在 UI 线程调用它,这里不做任何线程假设。
     *
     * 去重:协议端打开「上报自身消息」时,我们自己发出去的消息会被推回来一条
     * message_sent。本地已经画过乐观气泡了,不去重就会每条消息显示两遍 ——
     * 用户看到的"重复消息"就是这么来的。
     */
    public boolean addMessage(Message m) {
        // 相同协议编号:入站去重;自己的回显则补齐本地气泡的协议字段。
        if (m.id != null && m.id.length() > 0) {
            for (int i = msgs.size() - 1; i >= 0; i--) {
                Message old = (Message) msgs.elementAt(i);
                if (m.id.equals(old.id)) {
                    if (m.me) {
                        mergeEcho(old, m);
                    } else {
                        old.fillMetaFrom(m);
                    }
                    recalcTotals();
                    if (ui != null) {
                        ui.repaint();
                    }
                    return false;
                }
            }
        }
        // 回显没有 localId,不按文案猜归属:先作为独立消息,等发送回执的
        // localId 到达后由 markSent 按 message_id 合并并删掉重复气泡。
        Vector wl = new Vector();
        UI.wrap(m.text, UI.F_MED, maxBubbleW(), wl);
        msgs.addElement(m);
        msgLines.addElement(wl);
        int delta = msgHeight(m, wl) + 8;
        if (atBottom) {
            scrollPx = 0;
        } else {
            scrollPx += delta; // 保持视口锚定
        }
        totalH += delta;
        trimToWindow();
        if (ui != null) {
            ui.repaint();
        }
        return true;
    }

    /** 回显补齐协议字段,但不要覆盖已经显示的内容。 */
    private void mergeEcho(Message old, Message m) {
        if (old.state == Message.ST_RECALLED) {
            return;
        }
        old.fillMetaFrom(m);
        old.state = Message.ST_NORMAL;
        if (old.time == 0) {
            old.time = m.time;
        }
        if (m.seq > 0) {
            old.seq = m.seq;
        }
        if ((old.mediaUrl == null || old.mediaUrl.length() == 0
                || old.mediaUrl.startsWith("local"))
                && m.mediaUrl != null && m.mediaUrl.length() > 0) {
            old.mediaUrl = m.mediaUrl;
        }
        if ((old.sender == null || old.sender.length() == 0)
                && m.sender != null && m.sender.length() > 0) {
            old.sender = m.sender;
            old.senderId = m.senderId;
        }
    }

    /** 每会话最多保留 500 条;旧消息可以靠历史接口重新取,内存不能无限涨。 */
    private static final int MAX_MESSAGES = 500;

    private void trimToWindow() {
        while (msgs.size() > MAX_MESSAGES) {
            int h = msgHeight((Message) msgs.elementAt(0),
                    (Vector) msgLines.elementAt(0)) + 8;
            msgs.removeElementAt(0);
            msgLines.removeElementAt(0);
            totalH -= h;
            if (totalH < 0) {
                totalH = 0;
            }
        }
        pruneSelection();
        clampScroll();
    }

    /**
     * 把已去重/排序的一页更早消息前插到列表头。只对新增页做 UI.wrap,
     * 现有消息的换行结果直接复用,避免每翻一页都重排/重折所有消息。
     */
    private int prependWrapped(Vector batch) {
        if (batch == null || batch.size() == 0) {
            return 0;
        }
        Vector newMsgs = new Vector();
        Vector newLines = new Vector();
        int addH = 0;
        for (int i = 0; i < batch.size(); i++) {
            Message m = (Message) batch.elementAt(i);
            Vector wl = new Vector();
            UI.wrap(m.text, UI.F_MED, maxBubbleW(), wl);
            newMsgs.addElement(m);
            newLines.addElement(wl);
            addH += msgHeight(m, wl) + 8;
        }
        for (int i = 0; i < msgs.size(); i++) {
            newMsgs.addElement(msgs.elementAt(i));
            newLines.addElement(msgLines.elementAt(i));
        }
        msgs.removeAllElements();
        msgLines.removeAllElements();
        for (int i = 0; i < newMsgs.size(); i++) {
            msgs.addElement(newMsgs.elementAt(i));
            msgLines.addElement(newLines.elementAt(i));
        }
        totalH += addH;
        return addH;
    }

    /**
     * 回填首批历史(从旧到新)。即使打开前已经收到实时消息,也要把历史并进来,
     * 否则有未读的会话会永远缺上下文。
     *
     * 不能简单把整页插到最前面:实时先到 B、历史返回 A/B/C 时,那会得到
     * A/C/B。这里按时间把新条目逐个插到正确位置,已有消息(含系统行)的
     * 相对位置不变。
     */
    public void prependHistory(Vector older, int ticket) {
        if (ticket != initialHistoryTicket) {
            return;
        }
        initialHistoryTicket = -1;
        initialHistoryPending = false;
        initialHistoryLoaded = true;
        if (older == null) {
            older = new Vector();
        }
        boolean hadMessages = msgs.size() > 0;
        boolean wasBottom = scrollPx <= 0;
        int oldTotal = totalH;
        int oldScroll = scrollPx;
        Message oldFirst = hadMessages ? (Message) msgs.elementAt(0) : null;

        Vector batch = new Vector();
        addUnique(batch, older);
        sortByTime(batch);
        for (int i = 0; i < batch.size(); i++) {
            Message m = (Message) batch.elementAt(i);
            if (containsMessage(msgs, m)) {
                continue;
            }
            Vector wl = new Vector();
            UI.wrap(m.text, UI.F_MED, maxBubbleW(), wl);
            int at = msgs.size();
            for (int j = 0; j < msgs.size(); j++) {
                Message e = (Message) msgs.elementAt(j);
                if (e.state == Message.ST_SYSTEM) {
                    continue;
                }
                if (e.time > m.time) {
                    at = j;
                    break;
                }
            }
            msgs.insertElementAt(m, at);
            msgLines.insertElementAt(wl, at);
            totalH += msgHeight(m, wl) + 8;
        }

        if (hadMessages) {
            if (wasBottom) {
                scrollPx = 0;
            } else {
                // 只补"插在旧首条之前"的高度,视口仍锚定旧首条。
                int before = 0;
                for (int i = 0; i < msgs.size(); i++) {
                    if (msgs.elementAt(i) == oldFirst) {
                        break;
                    }
                    before += msgHeight((Message) msgs.elementAt(i),
                            (Vector) msgLines.elementAt(i)) + 8;
                }
                scrollPx = oldScroll + (totalH - oldTotal) - before;
            }
            clampScroll();
        } else {
            scrollPx = 0;
            atBottom = true;
        }

        noMoreOlder = older.size() < HISTORY_FIRST;
        trimToWindow();
        if (msgs.size() >= MAX_MESSAGES) {
            noMoreOlder = true; // 500 条窗口已满:明确停止,不再请求同一页
        }
        if (ui != null) {
            ui.repaint();
        }
    }

    /** 往上翻一页:保留视口锚点,去重后按时间重排;无新增消息则停止继续请求。 */
    public void prependOlder(Vector older, boolean hasMore, int ticket) {
        if (ticket != olderTicket) {
            return;
        }
        olderTicket = -1;
        loadingOlder = false;
        noMoreOlder = !hasMore;
        if (older == null || older.size() == 0) {
            if (ui != null) {
                ui.repaint();
            }
            return;
        }
        int oldTotal = totalH;
        int oldScroll = scrollPx;
        // 只对"新拿到的更早一页"排序/去重;现有列表(含系统行)保持原顺序
        Vector batch = new Vector();
        addUnique(batch, older);
        sortByTime(batch);
        Vector fresh = new Vector();
        for (int i = 0; i < batch.size(); i++) {
            Message m = (Message) batch.elementAt(i);
            if (!containsMessage(msgs, m)) {
                fresh.addElement(m);
            }
        }
        boolean progress = fresh.size() > 0;
        prependWrapped(fresh);
        if (oldTotal > 0) {
            // 不把新增页高度加进 scrollPx:视口留在旧首条,不跳到新页顶部。
            scrollPx = oldScroll;
            clampScroll();
        } else {
            scrollPx = 0;
            atBottom = true;
        }
        if (!progress) {
            noMoreOlder = true; // 满页但全是重复:游标没有前进,停止打转
        }
        trimToWindow();
        if (msgs.size() >= MAX_MESSAGES) {
            noMoreOlder = true; // 窗口满:不继续请求会被立刻裁掉的更早页
        }
        if (ui != null) {
            ui.repaint();
        }
    }

    private static void addUnique(Vector dst, Vector src) {
        for (int i = 0; i < src.size(); i++) {
            Message m = (Message) src.elementAt(i);
            if (m == null || containsMessage(dst, m)) {
                continue;
            }
            dst.addElement(m);
        }
    }

    private static boolean containsMessage(Vector v, Message m) {
        for (int i = 0; i < v.size(); i++) {
            Message o = (Message) v.elementAt(i);
            if (m.id != null && m.id.length() > 0
                    && o.id != null && m.id.equals(o.id)) {
                return true;
            }
            if ((m.id == null || m.id.length() == 0)
                    && m.time == o.time && m.text != null
                    && m.text.equals(o.text) && m.me == o.me
                    && m.senderId == o.senderId
                    && (m.sender == null ? o.sender == null
                            : m.sender.equals(o.sender))) {
                return true;
            }
        }
        return false;
    }

    private static void sortByTime(Vector v) {
        for (int i = 1; i < v.size(); i++) {
            Message cur = (Message) v.elementAt(i);
            long key = cur.time;
            int j = i - 1;
            while (j >= 0 && ((Message) v.elementAt(j)).time > key) {
                v.setElementAt(v.elementAt(j), j + 1);
                j--;
            }
            v.setElementAt(cur, j + 1);
        }
    }

    /** 当前最旧一条的翻页锚点(本地临时 id 不算) */
    private Message oldestPageAnchor() {
        for (int i = 0; i < msgs.size(); i++) {
            Message m = (Message) msgs.elementAt(i);
            boolean realId = m.id != null && m.id.length() > 0 && m.id.charAt(0) != 'L';
            if (realId || m.seq > 0) {
                return m;
            }
        }
        return null;
    }

    private boolean atTop() {
        return totalH > msgAreaH && scrollPx >= totalH - msgAreaH;
    }

    /**
     * 松手后不立刻请求;250ms 内用户又滚动,就作废这一次。
     * 只在"已经到顶且真的拖动过"时调用,一次手势最多排一次。
     */
    private void scheduleOlderCheck() {
        lastScrollMs = System.currentTimeMillis();
        final long token = ++olderToken;
        Thread t = new Thread(new Runnable() {
            public void run() {
                try {
                    Thread.sleep(OLDER_SETTLE_MS);
                } catch (InterruptedException e) {
                    return;
                }
                try {
                    ui.getMidlet().getDisplay().callSerially(new Runnable() {
                        public void run() {
                            if (token != olderToken) {
                                return;
                            }
                            if (System.currentTimeMillis() - lastScrollMs < OLDER_SETTLE_MS) {
                                return;
                            }
                            if (!atTop()) {
                                return;
                            }
                            maybeLoadOlder();
                        }
                    });
                } catch (Throwable ignored) {
                }
            }
        });
        t.start();
    }

    private void maybeLoadOlder() {
        if (loadingOlder || noMoreOlder || msgs.size() == 0) {
            return;
        }
        if (msgs.size() >= MAX_MESSAGES) {
            noMoreOlder = true; // 满窗后明确停止,避免取回一页又被 trim 掉
            return;
        }
        Message anchor = oldestPageAnchor();
        if (anchor == null) {
            noMoreOlder = true;
            return;
        }
        String beforeId = anchor.id != null && anchor.id.length() > 0
                && anchor.id.charAt(0) != 'L' ? anchor.id : null;
        long beforeSeq = anchor.seq;
        if (beforeSeq <= 0 && beforeId != null) {
            try {
                beforeSeq = Long.parseLong(beforeId);
            } catch (NumberFormatException ignored) {
            }
        }
        if (beforeId == null && beforeSeq <= 0) {
            noMoreOlder = true;
            return;
        }
        loadingOlder = true;
        olderTicket = session.requestHistoryBefore(friend, HISTORY_PAGE, beforeId, beforeSeq);
    }

    /** 追加系统行(戳一戳、入群通知等) */
    public void addSystemLine(String text) {
        Message m = new Message(text, false);
        m.state = Message.ST_SYSTEM;
        Vector wl = new Vector();
        wl.addElement("");
        msgs.addElement(m);
        msgLines.addElement(wl);
        totalH += msgHeight(m, wl) + 8;
        trimToWindow();
        if (ui != null) {
            ui.repaint();
        }
    }

    private static long localSeq;

    private static synchronized String newLocalId() {
        localSeq++;
        return "L" + System.currentTimeMillis() + "-" + localSeq;
    }

    /** 发送成功:把"发送中"改成正常,并写入协议端 message_id(本地标识保留到回显合完) */
    public void markSent(String localId, String messageId) {
        if (localId == null || localId.length() == 0) {
            return;
        }
        int target = -1;
        for (int i = msgs.size() - 1; i >= 0; i--) {
            Message m = (Message) msgs.elementAt(i);
            if (localId.equals(m.localId) && m.state != Message.ST_RECALLED) {
                target = i;
                break;
            }
        }
        if (target < 0) {
            return;
        }
        Message m = (Message) msgs.elementAt(target);
        m.state = Message.ST_NORMAL;
        boolean removed = false;
        if (messageId != null && messageId.length() > 0) {
            m.id = messageId;
            // 回显可能比发送响应先到,已作为独立气泡存在:按协议编号合并,
            // 不能按 "[图片]" 之类占位文案认领(连续两张图会认错)。
            for (int i = msgs.size() - 1; i >= 0; i--) {
                if (i == target) {
                    continue;
                }
                Message o = (Message) msgs.elementAt(i);
                if (messageId.equals(o.id)) {
                    mergeEcho(m, o);
                    msgs.removeElementAt(i);
                    msgLines.removeElementAt(i);
                    if (i < target) {
                        target--;
                    }
                    removed = true;
                    break;
                }
            }
        }
        if (removed) {
            recalcTotals();
        }
        if (ui != null) {
            ui.repaint();
        }
    }

    /** 把指定 localId 的气泡标为发送失败 */
    public void markSendFailed(String localId, String why) {
        if (localId == null || localId.length() == 0) {
            return;
        }
        for (int i = msgs.size() - 1; i >= 0; i--) {
            Message m = (Message) msgs.elementAt(i);
            if (localId.equals(m.localId) && m.state == Message.ST_SENDING) {
                m.state = Message.ST_FAILED;
                m.failWhy = why;
                if (ui != null) {
                    ui.repaint();
                }
                return;
            }
        }
    }

    /** 把所有"发送中"的气泡标为失败(断线时用) */
    public void markAllPendingFailed() {
        boolean changed = false;
        for (int i = 0; i < msgs.size(); i++) {
            Message m = (Message) msgs.elementAt(i);
            if (m.state == Message.ST_SENDING) {
                m.state = Message.ST_FAILED;
                m.failWhy = "连接已断开";
                changed = true;
            }
        }
        if (changed && ui != null) {
            ui.repaint();
        }
    }

    /** 重发一条失败的消息 */
    private void resend(Message m) {
        if (m == null || m.text == null || m.text.length() == 0) {
            return;
        }
        if (m.media != Message.MEDIA_TEXT) {
            ui.alert("图片/语音暂不支持重发");
            return;
        }
        String localId = newLocalId();
        Vector reuse = (m.rawSegments != null && !m.rawSegmentsTruncated
                && m.rawSegments.size() > 0) ? m.rawSegments
                : Segment.textSegments(m.text);
        session.sendMsgSegments(friend, reuse, localId);
        m.localId = localId;
        m.id = null;
        m.state = Message.ST_SENDING;
        m.failWhy = null;
        setFocus(input);
        repaint();
    }

    /** 协议端撤回:按 message_id 标记"已撤回" */
    public void markRecalled(String id) {
        if (id == null) {
            return;
        }
        for (int i = msgs.size() - 1; i >= 0; i--) {
            Message m = (Message) msgs.elementAt(i);
            if (id.equals(m.id)) {
                if (m.state == Message.ST_RECALLED) {
                    return;
                }
                m.state = Message.ST_RECALLED;
                pruneSelection();
                recalcTotals(); // 气泡变短,滚动范围必须跟着缩
                if (ui != null) {
                    ui.repaint();
                }
                return;
            }
        }
    }

    /** 群聊里发言者名字/头衔/等级占一行;私聊为空 */
    private static String senderDisplay(Message m) {
        if (m.sender != null && m.sender.length() > 0) {
            return m.sender;
        }
        if (m.anonymousName != null && m.anonymousName.length() > 0) {
            return "匿名:" + m.anonymousName;
        }
        return "";
    }

    private static int senderLineH(Message m) {
        return senderDisplay(m).length() > 0 ? UI.F_SMALL.getHeight() : 0;
    }

    private static String senderRoleLabel(String role) {
        if ("owner".equals(role)) {
            return "群主";
        }
        if ("admin".equals(role)) {
            return "管理员";
        }
        return "";
    }

    private static int senderRoleColor(String role) {
        if ("owner".equals(role)) {
            return 0xD97706;
        }
        if ("admin".equals(role)) {
            return 0x2563EB;
        }
        return UI.C_DIM;
    }

    private static int senderLevelColor(String level) {
        int v = 0;
        try {
            v = Integer.parseInt(level);
        } catch (Throwable ignored) {
        }
        if (v >= 100) {
            return 0xC026D3;
        }
        if (v >= 50) {
            return 0xDC2626;
        }
        if (v >= 20) {
            return 0x059669;
        }
        return 0x64748B;
    }

    private void paintSenderLine(Graphics g, Message m, int x, int y) {
        String name = senderDisplay(m);
        if (name.length() == 0) {
            return;
        }
        g.setFont(UI.F_SMALL);
        g.setColor(UI.C_DIM);
        String nm = UI.cut(name, 10);
        g.drawString(nm, x, y, Graphics.TOP | Graphics.LEFT);
        int px = x + UI.F_SMALL.stringWidth(nm) + 4;
        if (m.anonymousName != null && m.anonymousName.length() > 0) {
            return;
        }
        String role = senderRoleLabel(m.senderRole);
        if (role.length() > 0) {
            int tw = UI.F_SMALL.stringWidth(role);
            if (px + tw > w - 6) {
                return;
            }
            g.setColor(senderRoleColor(m.senderRole));
            g.drawString(role, px, y, Graphics.TOP | Graphics.LEFT);
            px += tw + 4;
        }
        if (m.senderTitle != null && m.senderTitle.length() > 0) {
            String title = UI.cut("「" + m.senderTitle + "」", 10);
            int tw = UI.F_SMALL.stringWidth(title);
            if (px + tw > w - 6) {
                return;
            }
            g.setColor(0x7C3AED);
            g.drawString(title, px, y, Graphics.TOP | Graphics.LEFT);
            px += tw + 4;
        }
        if (m.senderLevel != null && m.senderLevel.length() > 0) {
            String lv = "Lv" + UI.cut(m.senderLevel, 5);
            int tw = UI.F_SMALL.stringWidth(lv);
            if (px + tw > w - 6) {
                return;
            }
            g.setColor(senderLevelColor(m.senderLevel));
            g.drawString(lv, px, y, Graphics.TOP | Graphics.LEFT);
        }
    }

    private int msgHeight(Message m, Vector wl) {
        if (m.state == Message.ST_RECALLED || m.state == Message.ST_SYSTEM) {
            return UI.F_SMALL.getHeight() + 8;
        }
        int h;
        if (hasForwardCard(m)) {
            h = 56;
        } else if (hasMediaParts(m)) {
            Vector cap = mediaCaptionLines(m);
            h = mediaPartsH(m) + 8 + (cap.size() > 0
                    ? cap.size() * (UI.F_MED.getHeight() + 2) + 4 : 0);
        } else if (m.media == Message.MEDIA_IMAGE && m.imgState == 2 && m.imgH > 0) {
            h = m.imgH + 12;
        } else if (m.media == Message.MEDIA_IMAGE) {
            h = 74;
        } else {
            h = wl.size() * (UI.F_MED.getHeight() + 2) + 8;
        }
        if (m.time > 0 || m.state == Message.ST_SENDING || m.state == Message.ST_FAILED) {
            h += UI.F_SMALL.getHeight() + 1;
        }
        if (hasReply(m)) {
            h += replyExtraH();
        }
        return h + senderLineH(m);
    }

    private static long messageReplyId(Message m) {
        if (m == null) {
            return 0L;
        }
        if (m.replyId != 0L) {
            return m.replyId;
        }
        return m.rawSegments == null ? 0L : Segment.replyId(m.rawSegments);
    }

    private static String messageForwardId(Message m) {
        if (m == null) {
            return null;
        }
        if (m.forwardId != null && m.forwardId.length() > 0) {
            return m.forwardId;
        }
        return Segment.forwardId(m.rawSegments);
    }

    private static boolean hasReply(Message m) {
        return messageReplyId(m) != 0L;
    }

    private static boolean hasForwardCard(Message m) {
        return messageForwardId(m) != null;
    }

    private static int replyExtraH() {
        return UI.F_SMALL.getHeight() + 6;
    }

    private Message findMessageById(long id) {
        String s = Long.toString(id);
        for (int i = msgs.size() - 1; i >= 0; i--) {
            Message m = (Message) msgs.elementAt(i);
            if (s.equals(m.id)) {
                return m;
            }
        }
        return null;
    }

    private Message replyTarget(Message m) {
        if (!hasReply(m)) {
            return null;
        }
        return findMessageById(messageReplyId(m));
    }

    private String replyText(Message m) {
        Message t = replyTarget(m);
        if (t == null) {
            return "引用消息(已不在窗口)";
        }
        String name = replyName(t);
        String s = t.text == null ? "" : t.text;
        return "回复 " + name + ": " + s;
    }

    private Message hitReplyTarget(int px, int py) {
        int y = msgAreaY + msgAreaH - 4 - totalH + scrollPx;
        for (int i = 0; i < msgs.size(); i++) {
            Message m = (Message) msgs.elementAt(i);
            Vector wl = (Vector) msgLines.elementAt(i);
            int mh = msgHeight(m, wl);
            if (py >= y && py < y + mh) {
                if (hasReply(m)) {
                    int top = y + senderLineH(m);
                    if (py >= top && py < top + replyExtraH()) {
                        return replyTarget(m);
                    }
                }
                return null;
            }
            y += mh + 8;
        }
        return null;
    }

    private void scrollToMessage(Message target) {
        if (target == null) {
            return;
        }
        int idx = msgs.indexOf(target);
        if (idx < 0) {
            ui.alert("原消息不在当前窗口");
            return;
        }
        int above = 0;
        for (int i = 0; i < idx; i++) {
            above += msgHeight((Message) msgs.elementAt(i),
                    (Vector) msgLines.elementAt(i)) + 8;
        }
        int mh = msgHeight(target, (Vector) msgLines.elementAt(idx));
        int base = msgAreaY + msgAreaH - 4 - totalH + above;
        int desired = msgAreaY + Math.max(0, (msgAreaH - mh) / 2);
        scrollPx = desired - base;
        clampScroll();
        repaint();
    }

    private int maxBubbleW() {
        return w - 42 - (selectionMode ? 24 : 0);
    }

    private static boolean hasMediaParts(Message m) {
        return m != null && m.mediaParts != null && m.mediaParts.size() > 1;
    }

    private static int mediaPartW(Message.MediaPart p) {
        return p.width > 0 ? p.width : 132;
    }

    private static int mediaPartH(Message.MediaPart p) {
        return p.height > 0 ? p.height : 74;
    }

    private static int mediaPartsH(Message m) {
        int h = 0;
        for (int i = 0; i < m.mediaParts.size(); i++) {
            h += mediaPartH((Message.MediaPart) m.mediaParts.elementAt(i)) + 4;
        }
        return h;
    }

    private static int mediaPartsW(Message m) {
        int w = 0;
        for (int i = 0; i < m.mediaParts.size(); i++) {
            w = Math.max(w, mediaPartW((Message.MediaPart) m.mediaParts.elementAt(i)));
        }
        return w;
    }

    /** 命中多图气泡中的第几个槽;只按当前列表布局的纵坐标判断。 */
    private int messageTop(Message target) {
        int idx = msgs.indexOf(target);
        if (idx < 0) {
            return -1;
        }
        int y = msgAreaY + msgAreaH - 4 - totalH + scrollPx;
        for (int i = 0; i < idx; i++) {
            y += msgHeight((Message) msgs.elementAt(i),
                    (Vector) msgLines.elementAt(i)) + 8;
        }
        return y + senderLineH(target);
    }

    private boolean hitForwardCard(Message m, int px, int py) {
        if (m == null || m.state != Message.ST_NORMAL || !hasForwardCard(m)) {
            return false;
        }
        int top = messageTop(m);
        if (top < 0) {
            return false;
        }
        int bw = Math.min(maxBubbleW(), 180);
        int bx = m.me ? w - 8 - bw - (selectionMode ? 24 : 0) : 26;
        int bh = 56 + (hasReply(m) ? replyExtraH() : 0);
        return px >= bx && px < bx + bw && py >= top && py < top + bh;
    }

    private int mediaPartIndexAt(Message target, int py) {
        int idx = msgs.indexOf(target);
        if (idx < 0) {
            return -1;
        }
        int y = msgAreaY + msgAreaH - 4 - totalH + scrollPx;
        for (int i = 0; i < idx; i++) {
            y += msgHeight((Message) msgs.elementAt(i),
                    (Vector) msgLines.elementAt(i)) + 8;
        }
        Vector cap = mediaCaptionLines(target);
        int capH = cap.size() > 0 ? cap.size() * (UI.F_MED.getHeight() + 2) + 4 : 0;
        int top = y + senderLineH(target) + (hasReply(target) ? replyExtraH() : 0) + 4 + capH;
        if (target.mediaParts == null) {
            return -1;
        }
        for (int i = 0; i < target.mediaParts.size(); i++) {
            Message.MediaPart part = (Message.MediaPart) target.mediaParts.elementAt(i);
            int ph = mediaPartH(part);
            if (py >= top && py < top + ph) {
                return i;
            }
            top += ph + 4;
        }
        return -1;
    }

    private Vector mediaCaptionLines(Message m) {
        Vector out = new Vector();
        if (!hasMediaParts(m) || m.rawSegments == null) {
            return out;
        }
        String cap = m.mediaCaption;
        if (cap == null || cap.length() == 0) {
            cap = Segment.textWithoutImages(m.rawSegments);
        }
        if (cap == null || cap.trim().length() == 0) {
            return out;
        }
        int maxW = maxBubbleW() - 16;
        if (maxW < 1) {
            maxW = 1;
        }
        UI.wrap(cap, UI.F_MED, maxW, out);
        return out;
    }

    private void releaseMediaThumbs() {
        for (int i = 0; i < msgs.size(); i++) {
            Message m = (Message) msgs.elementAt(i);
            if (m == null || m.mediaParts == null) {
                continue;
            }
            for (int j = 0; j < m.mediaParts.size(); j++) {
                Message.MediaPart part = (Message.MediaPart) m.mediaParts.elementAt(j);
                if (part.state == 1 || part.state == 2) {
                    part.image = null;
                    part.state = 0;
                }
            }
        }
    }

    private void loadMediaPart(final Message m, final int index) {
        final Message.MediaPart part = (Message.MediaPart) m.mediaParts.elementAt(index);
        if (part.state != 0 || part.url == null || part.url.length() == 0) {
            return;
        }
        part.state = 1;
        final int gen = mediaGeneration;
        ImageLoader.load(part.url, new ImageLoader.Listener() {
            public void imageLoaded(String url, Image img) {
                final Image scaled;
                int maxW = maxBubbleW() - 16;
                if (maxW > 150) {
                    maxW = 150;
                }
                if (img != null) {
                    scaled = scaleToBox(img, maxW, 120);
                } else {
                    scaled = null;
                }
                postToUi(new Runnable() {
                    public void run() {
                        if (gen != mediaGeneration) {
                            return;
                        }
                        if (scaled == null) {
                            part.state = 3;
                        } else {
                            part.image = scaled;
                            part.width = scaled.getWidth();
                            part.height = scaled.getHeight();
                            part.gif = ImageLoader.isGifUrl(url);
                            part.state = 2;
                        }
                        if (msgs.indexOf(m) >= 0) {
                            recalcTotals();
                            repaint();
                        }
                    }
                });
            }
        });
    }

    /** 选择态要为右侧勾选框留出固定一列,现有折行也要跟着重排。 */
    private void rewrapMessages() {
        for (int i = 0; i < msgs.size(); i++) {
            Message m = (Message) msgs.elementAt(i);
            Vector wl = new Vector();
            UI.wrap(m.text, UI.F_MED, maxBubbleW(), wl);
            msgLines.setElementAt(wl, i);
        }
        recalcTotals();
    }

    private static String fmtTime(long t) {
        if (t <= 0) {
            return "";
        }
        Calendar cal = Calendar.getInstance();
        cal.setTime(new Date(t * 1000L));
        int h = cal.get(Calendar.HOUR_OF_DAY);
        int m = cal.get(Calendar.MINUTE);
        StringBuffer b = new StringBuffer();
        if (h < 10) {
            b.append('0');
        }
        b.append(h).append(':');
        if (m < 10) {
            b.append('0');
        }
        b.append(m);
        return b.toString();
    }

    private void clampScroll() {
        int maxS = Math.max(0, totalH - msgAreaH);
        scrollPx = Math.max(0, Math.min(scrollPx, maxS));
        atBottom = scrollPx <= 0;
    }

    private void doSend() {
        String raw = input.getValue();
        String text = raw.trim();
        if (text.length() == 0) {
            return;
        }
        Vector segs = Segment.textWithMentions(raw, pendingMentions);
        if (replyTo != null && replyTo.id != null && replyTo.id.length() > 0) {
            Vector withReply = new Vector();
            withReply.addElement(Segment.replySegment(replyTo.id));
            for (int i = 0; i < segs.size(); i++) {
                withReply.addElement(segs.elementAt(i));
            }
            segs = withReply;
        }
        if (replyTo != null) {
            clearReplyState();
        }
        input.clear();
        pendingMentions.removeAllElements();
        String localId = newLocalId();
        Message m = new Message(text, true);
        m.time = System.currentTimeMillis() / 1000;
        m.localId = localId;
        m.state = Message.ST_SENDING;
        m.rawSegments = segs;
        addMessage(m);
        session.sendMsgSegments(friend, segs, localId);
        emojiOpen = false;
        // 焦点必须还给输入框:否则点过「发送」之后键盘输入不再进来,
        // 用户会以为"发不出去"(模拟器里尤其致命,因为点输入框会弹 TextBox)
        setFocus(input);
        repaint();
    }

    private void beginReply(Message m) {
        if (m == null || m.id == null || m.id.length() == 0) {
            return;
        }
        if (voiceMode) {
            setVoiceMode(false);
        }
        emojiOpen = false;
        replyTo = m;
        updateMessageArea();
        setFocus(input);
        repaint();
    }

    private void clearReplyState() {
        replyTo = null;
        updateMessageArea();
        repaint();
    }

    private void updateMessageArea() {
        msgAreaH = inputY - (replyTo == null ? 0 : REPLY_BAR_H) - msgAreaY - 2;
        clampScroll();
    }

    private String replyName(Message m) {
        if (m.me) {
            return "我";
        }
        if (session.isGroup(friend)) {
            return m.sender != null && m.sender.length() > 0 ? m.sender : "成员";
        }
        String n = session.displayName(friend);
        return n == null ? "" : n;
    }

    /** 输入栏上方的引用预览条;右侧 × 取消。 */
    private void paintReplyBar(Graphics g) {
        int y = inputY - REPLY_BAR_H;
        g.setColor(UI.C_CARD);
        g.fillRect(0, y, w, REPLY_BAR_H);
        g.setColor(UI.C_LINE);
        g.drawLine(0, y, w, y);
        g.setColor(UI.C_ACCENT_D);
        g.fillRect(4, y + 4, 3, REPLY_BAR_H - 8);
        g.setFont(UI.F_SMALL);
        g.setColor(UI.C_DIM);
        String preview = replyTo.text == null ? "" : replyTo.text;
        g.drawString(UI.cut("回复 " + replyName(replyTo) + ": " + preview, 28),
                12, y + (REPLY_BAR_H - UI.F_SMALL.getHeight()) / 2,
                Graphics.TOP | Graphics.LEFT);
        g.setFont(UI.F_MED);
        g.setColor(UI.C_TEXT);
        g.drawString("×", w - 16, y + (REPLY_BAR_H - UI.F_MED.getHeight()) / 2,
                Graphics.TOP | Graphics.HCENTER);
    }

    // ---------------- 绘制 ----------------

    public void paint(Graphics g) {
        if (viewerImg != null) {
            g.setColor(0x000000);
            g.fillRect(0, 0, w, h);
            g.drawImage(viewerImg, (w - viewerImg.getWidth()) / 2,
                    (h - viewerImg.getHeight()) / 2, Graphics.TOP | Graphics.LEFT);
            paintViewerHint(g);
            return;
        }
        String headTitle = selectionMode
                ? ("已选 " + selectedMsgs.size() + " 项") : session.displayName(friend);
        UI.drawHeader(g, w, headTitle, ui.canGoBack(), selectionMode ? "多选" : subText());
        paintMessages(g);
        if (replyTo != null) {
            paintReplyBar(g);
        }
        g.setColor(UI.C_LINE);
        g.drawLine(0, inputY, w, inputY);
        g.setColor(UI.C_CARD);
        g.fillRect(0, inputY + 1, w, h - inputY - 1);
        if (selectionMode) {
            paintSelectionBar(g);
            return;
        }
        btnEmoji.paint(g);
        if (voiceMode) {
            paintVoiceBar(g);
        } else {
            btnAttach.paint(g);
            paintMicIcon(g);
            input.paint(g);
            btnSend.paint(g);
            btnPlus.paint(g);
            if (attachDrawerOpen) {
                paintAttachDrawer(g);
            }
            if (emojiOpen) {
                paintFavorites(g);
            }
        }
    }

    private String subText() {
        if (forwarding != null) {
            return "转发 " + (forwarding.index + 1) + "/" + forwarding.items.size();
        }
        if (saving != null) {
            return "保存 " + (saving.index + 1) + "/" + saving.tasks.size();
        }
        if (collecting != null) {
            return "收藏 " + (collecting.index + 1) + "/" + collecting.items.size();
        }
        if (voiceMode) {
            return "语音";
        }
        if (session.isGroup(friend)) {
            return "群聊";
        }
        Friend f = session.getFriend(friend);
        if (f != null && f.category != null && f.category.length() > 0) {
            return f.category;
        }
        return "好友";
    }

    private void paintMessages(Graphics g) {
        g.clipRect(0, msgAreaY, w, msgAreaH);
        int y = msgAreaY + msgAreaH - 4 - totalH + scrollPx;
        for (int i = 0; i < msgs.size(); i++) {
            Message m = (Message) msgs.elementAt(i);
            Vector wl = (Vector) msgLines.elementAt(i);
            int mh = msgHeight(m, wl);
            if (y + mh < msgAreaY) {
                y += mh + 8;
                continue;
            }
            if (y > msgAreaY + msgAreaH) {
                break;
            }
            paintBubble(g, m, wl, y);
            y += mh + 8;
        }
        g.setClip(0, 0, w, h);
    }

    private void paintBubble(Graphics g, Message m, Vector wl, int y) {
        // 系统行 / 已撤回:居中灰字
        if (m.state == Message.ST_SYSTEM || m.state == Message.ST_RECALLED) {
            g.setFont(UI.F_SMALL);
            g.setColor(UI.C_DIM);
            String t = m.state == Message.ST_SYSTEM
                    ? m.text
                    : (m.me ? "你撤回了一条消息" : "对方撤回了一条消息");
            g.drawString(t, w / 2, y + 4, Graphics.TOP | Graphics.HCENTER);
            return;
        }
        int slh = senderLineH(m);
        int top = y + slh;
        int lh = UI.F_MED.getHeight() + 2;
        boolean quote = hasReply(m);
        int rh = quote ? replyExtraH() : 0;
        String quoteText = quote ? replyText(m) : "";
        Vector capLines = null;
        int capH = 0;
        int capW = 0;
        if (hasMediaParts(m)) {
            capLines = mediaCaptionLines(m);
            for (int i = 0; i < capLines.size(); i++) {
                capW = Math.max(capW, UI.F_MED.stringWidth((String) capLines.elementAt(i)));
            }
            if (capLines.size() > 0) {
                capH = capLines.size() * lh + 4;
            }
        }
        int bw;
        int bh;
        if (hasForwardCard(m)) {
            bw = Math.min(maxBubbleW(), 180);
            bh = 56 + rh;
        } else if (hasMediaParts(m)) {
            bw = Math.min(maxBubbleW(), Math.max(mediaPartsW(m) + 12, capW + 16));
            bh = mediaPartsH(m) + 8 + rh + capH;
        } else if (m.media == Message.MEDIA_IMAGE && m.imgState == 2 && m.imgW > 0) {
            bw = m.imgW + 12;
            bh = m.imgH + 12 + rh;
        } else if (m.media == Message.MEDIA_IMAGE) {
            bw = Math.min(132, maxBubbleW());
            bh = 74 + rh;
        } else {
            int maxLineW = 0;
            for (int i = 0; i < wl.size(); i++) {
                maxLineW = Math.max(maxLineW, UI.F_MED.stringWidth((String) wl.elementAt(i)));
            }
            bw = Math.min(maxLineW + 16, maxBubbleW());
            bh = wl.size() * lh + 8 + rh;
            if (m.media == Message.MEDIA_VOICE) {
                bw = Math.min(maxBubbleW(), 112); // 图标 + 波形 + 短标签的固定语音条
            } else if (m.media == Message.MEDIA_VIDEO || m.media == Message.MEDIA_AUDIO) {
                bw = Math.min(maxBubbleW(), 132);
                bh = 48 + rh;
            }
        }
        if (rh > 0) {
            int qw = UI.F_SMALL.stringWidth(UI.cut(quoteText, 22)) + 24;
            if (bw < qw) {
                bw = Math.min(maxBubbleW(), qw);
            }
        }
        int bx;
        if (m.me) {
            bx = w - 8 - bw - (selectionMode ? 24 : 0);
            g.setColor(UI.C_BUBBLE_ME);
            g.fillRoundRect(bx, top, bw, bh, 8, 8);
            g.setColor(m.state == Message.ST_FAILED ? UI.C_ERR : UI.C_BUBBLE_ME_BD);
            g.drawRoundRect(bx, top, bw - 1, bh - 1, 8, 8);
        } else {
            int ac = session.isGroup(friend)
                    ? UI.C_QQ : UI.nameColor(session.displayName(friend));
            if (session.isGroup(friend)) {
                AvatarView.drawRound(g, 4, top + 2, 18, ac,
                        m.sender != null && m.sender.length() > 0
                                ? m.sender : "成员",
                        m.senderId); // 0 -> 首字兜底,绝不能拿群号当 QQ 头像
            } else {
                AvatarView.draw(g, 4, top + 2, 18, ac,
                        session.displayName(friend), Friend.idOf(friend));
            }
            bx = 26;
            g.setColor(UI.C_BUBBLE_OTHER);
            g.fillRoundRect(bx, top, bw, bh, 8, 8);
            g.setColor(UI.C_BUBBLE_OTHER_BD);
            g.drawRoundRect(bx, top, bw - 1, bh - 1, 8, 8);
        }
        // 群聊:在气泡上方标出发言者 + 角色/头衔/等级
        if (slh > 0) {
            paintSenderLine(g, m, bx + 2, y + 1);
        }
        if (rh > 0) {
            g.setColor(0xDDEBF7);
            g.fillRoundRect(bx + 4, top + 2, bw - 8, rh - 4, 4, 4);
            g.setFont(UI.F_SMALL);
            g.setColor(UI.C_DIM);
            g.drawString(UI.cut(quoteText, 22), bx + 8, top + 3,
                    Graphics.TOP | Graphics.LEFT);
        }
        int contentTop = top + rh;
        if (hasForwardCard(m)) {
            g.setColor(0xE8F0F7);
            g.fillRoundRect(bx + 8, contentTop + 8, 20, 26, 3, 3);
            g.setColor(UI.C_ACCENT);
            g.drawRect(bx + 8, contentTop + 8, 19, 25);
            g.drawLine(bx + 11, contentTop + 14, bx + 24, contentTop + 14);
            g.drawLine(bx + 11, contentTop + 19, bx + 24, contentTop + 19);
            g.drawLine(bx + 11, contentTop + 24, bx + 21, contentTop + 24);
            g.setFont(UI.F_SMALL);
            g.setColor(UI.C_TEXT);
            g.drawString("聊天记录", bx + 34, contentTop + 8, Graphics.TOP | Graphics.LEFT);
            g.setColor(UI.C_DIM);
            g.drawString("点击查看", bx + 34, contentTop + 27, Graphics.TOP | Graphics.LEFT);
        } else if (hasMediaParts(m)) {
            int py = contentTop + 4;
            if (capLines != null && capLines.size() > 0) {
                g.setFont(UI.F_MED);
                g.setColor(UI.C_TEXT);
                for (int i = 0; i < capLines.size(); i++) {
                    g.drawString((String) capLines.elementAt(i), bx + 8,
                            contentTop + 4 + i * lh, Graphics.TOP | Graphics.LEFT);
                }
                py = contentTop + 4 + capH;
            }
            for (int i = 0; i < m.mediaParts.size(); i++) {
                Message.MediaPart part = (Message.MediaPart) m.mediaParts.elementAt(i);
                int pw = mediaPartW(part);
                int ph = mediaPartH(part);
                if (py + ph >= msgAreaY - 20 && py <= msgAreaY + msgAreaH + 20) {
                    loadMediaPart(m, i);
                }
                if (part.state == 2 && part.image != null) {
                    g.drawImage((Image) part.image, bx + 6, py, Graphics.TOP | Graphics.LEFT);
                    if (part.gif) {
                        paintGifBadge(g, bx + 6, py, pw, ph);
                    }
                } else {
                    g.setColor(0xEEF2F6);
                    g.fillRoundRect(bx + 6, py, Math.max(1, bw - 12), ph, 6, 6);
                    g.setColor(UI.C_DIM);
                    g.drawString(part.state == 3 ? "图片加载失败"
                                    : ("图片 " + (i + 1) + "/" + m.mediaParts.size()),
                            bx + 6 + Math.max(1, bw - 12) / 2,
                            py + ph / 2 - UI.F_SMALL.getHeight() / 2,
                            Graphics.TOP | Graphics.HCENTER);
                }
                py += ph + 4;
            }
        } else if (m.media == Message.MEDIA_IMAGE) {
            if (m.imgState == 2 && m.imgW > 0) {
                if (m.mediaUrl != null && m.mediaUrl.startsWith("demo")) {
                    paintDemoImage(g, bx + 6, contentTop + 6, m.imgW, m.imgH);
                } else if (m.img != null) {
                    g.drawImage((Image) m.img, bx + 6, contentTop + 6, Graphics.TOP | Graphics.LEFT);
                }
                if (m.gif) {
                    paintGifBadge(g, bx + 6, contentTop + 6, m.imgW, m.imgH);
                }
            } else {
                g.setFont(UI.F_SMALL);
                g.setColor(UI.C_DIM);
                String t = m.imgState == 3 ? "加载失败,点击重试"
                        : (m.imgState == 1 ? "正在加载..." : "图片 · 点击加载");
                g.drawString(t, bx + bw / 2, contentTop + (bh - rh) / 2 - UI.F_SMALL.getHeight() / 2,
                        Graphics.TOP | Graphics.HCENTER);
            }
        } else if (m.media == Message.MEDIA_VOICE) {
            paintVoiceBar(g, m, bx, contentTop, bw, bh - rh);
        } else if (m.media == Message.MEDIA_VIDEO || m.media == Message.MEDIA_AUDIO) {
            paintMediaCard(g, m, bx, contentTop, bw, bh - rh);
        } else if (m.media == Message.MEDIA_FILE) {
            g.setFont(UI.F_SMALL);
            g.setColor(UI.C_TEXT);
            g.drawString(UI.cut(m.text, 18), bx + bw / 2,
                    contentTop + (bh - rh - UI.F_SMALL.getHeight()) / 2,
                    Graphics.TOP | Graphics.HCENTER);
        } else {
            g.setFont(UI.F_MED);
            g.setColor(UI.C_TEXT);
            for (int i = 0; i < wl.size(); i++) {
                g.drawString((String) wl.elementAt(i), bx + 8, contentTop + 4 + i * lh,
                        Graphics.TOP | Graphics.LEFT);
            }
        }
        // 时间戳 / 发送状态
        if (m.state == Message.ST_SENDING) {
            g.setFont(UI.F_SMALL);
            g.setColor(UI.C_WARN);
            g.drawString("发送中...", bx + bw - 6, top + bh + 1, Graphics.TOP | Graphics.RIGHT);
        } else if (m.state == Message.ST_FAILED) {
            g.setFont(UI.F_SMALL);
            g.setColor(UI.C_ERR);
            g.drawString(m.media == Message.MEDIA_TEXT
                            ? "发送失败 · 点击重发" : "发送失败", bx + bw - 6, top + bh + 1,
                    Graphics.TOP | Graphics.RIGHT);
        } else if (m.time > 0) {
            g.setFont(UI.F_SMALL);
            g.setColor(UI.C_DIM);
            g.drawString(fmtTime(m.time), bx + bw - 6, top + bh + 1, Graphics.TOP | Graphics.RIGHT);
        }
        if (selectionMode && m.state == Message.ST_NORMAL) {
            int cbx = w - 26;
            int cby = top + 2;
            boolean on = isSelectedMessage(m);
            g.setColor(on ? UI.C_ACCENT : 0xFFFFFF);
            g.fillRoundRect(cbx, cby, 18, 18, 5, 5);
            g.setColor(on ? UI.C_ACCENT_D : UI.C_ACCENT);
            g.drawRoundRect(cbx, cby, 17, 17, 5, 5);
            if (on) {
                g.setColor(0xFFFFFF);
                g.drawLine(cbx + 4, cby + 9, cbx + 8, cby + 13);
                g.drawLine(cbx + 8, cby + 13, cbx + 14, cby + 5);
            }
        }
    }

    /** 演示模式图片:本地绘制一张示例图 */
    private void paintDemoImage(Graphics g, int x, int y, int iw, int ih) {
        UI.fillVGradient(g, x, y, iw, ih, 0x9AD8F8, 0x2C8CE0);
        g.setColor(0xFFFFFF);
        g.drawRect(x + 4, y + 4, iw - 9, ih - 9);
        g.setFont(UI.F_SMALL_B);
        g.drawString("示例图片", x + iw / 2, y + ih / 2 - UI.F_SMALL_B.getHeight() / 2,
                Graphics.TOP | Graphics.HCENTER);
    }

    // ---------------- 语音 ----------------

    /** 麦克风图标:胶囊麦克风 + 下方半圆托架 + 立杆 */
    private void paintMicIcon(Graphics g) {
        int cx = btnAttach.x + btnAttach.width / 2;
        int cy = btnAttach.y + btnAttach.height / 2;
        g.setColor(UI.C_ACCENT_D);
        g.fillRoundRect(cx - 4, cy - 10, 8, 14, 8, 8);
        g.drawArc(cx - 8, cy - 10, 16, 18, 180, 180);
        g.drawLine(cx, cy + 8, cx, cy + 12);
        g.drawLine(cx - 5, cy + 12, cx + 5, cy + 12);
    }

    private boolean voiceBarHit(int px, int py) {
        return px >= input.x && px < w - 6
                && py >= input.y && py < input.y + input.height;
    }

    /** 切换语音模式(输入框换成「按住 说话」条);由麦克风短按/键盘按钮触发 */
    private void setVoiceMode(boolean on) {
        if (voiceMode == on) {
            return;
        }
        voiceMode = on;
        emojiOpen = false;
        attachDrawerOpen = false;
        btnGallery.visible = false;
        btnCamera.visible = false;
        if (on && replyTo != null) {
            clearReplyState();
        }
        if (on) {
            input.visible = false;
            btnAttach.visible = false;
            btnSend.visible = false;
            btnPlus.visible = false;
            btnEmoji.label = "键盘";
            setFocus(btnEmoji);
        } else {
            cancelVoice();
            input.visible = true;
            btnAttach.visible = true;
            btnSend.visible = true;
            btnPlus.visible = true;
            btnEmoji.label = "收藏";
            setFocus(input);
        }
        repaint();
    }

    private void cancelVoice() {
        if (voiceRecorder != null) {
            voiceRecorder.stop(true);
        }
        voiceSeq++;
        voiceRecorder = null;
        voiceGesture = false;
        voiceCancel = false;
        voiceStarted = false;
        voiceSeconds = 0;
    }

    /** 语音条:按住录音、松开发送、上滑取消 */
    private void paintVoiceBar(Graphics g) {
        int x = input.x;
        int y = inputY + 3;
        int bw = w - x - 6;
        int bh = 34;
        boolean active = voiceGesture && voiceRecorder != null;
        String text;
        if (active) {
            if (voiceCancel) {
                g.setColor(UI.C_RED);
                text = "松开 取消";
            } else {
                g.setColor(UI.C_ACCENT_D);
                text = voiceStarted ? ("松开发送 " + voiceSeconds + "s") : "正在启动录音…";
            }
            g.fillRoundRect(x, y, bw, bh, 8, 8);
            g.setColor(0xFFFFFF);
        } else {
            g.setColor(UI.C_CARD);
            g.fillRoundRect(x, y, bw, bh, 8, 8);
            g.setColor(UI.C_ACCENT);
            g.drawRoundRect(x, y, bw - 1, bh - 1, 8, 8);
            text = "按住 说话";
        }
        g.setFont(UI.F_MED);
        g.drawString(text, x + bw / 2, y + (bh - UI.F_MED.getHeight()) / 2,
                Graphics.TOP | Graphics.HCENTER);
    }

    /** 按住语音条:起录音线程。松手在 pointerReleased 里 stop。 */
    private void startVoiceRecording(int py) {
        if (voiceRecorder != null) {
            return;
        }
        voiceGesture = true;
        voiceCancel = false;
        voiceStarted = false;
        voiceSeconds = 0;
        voicePressY = py;
        msgDragging = false;
        tapCandidate = null;
        tapAny = null;
        final int seq = ++voiceSeq;
        voiceRecorder = new VoiceRecorder(new VoiceRecorder.Listener() {
            public void onStarted() {
                postVoiceUi(seq, new Runnable() {
                    public void run() {
                        voiceStarted = true;
                        repaint();
                    }
                });
            }

            public void onTick(final int seconds) {
                postVoiceUi(seq, new Runnable() {
                    public void run() {
                        voiceSeconds = seconds;
                        repaint();
                    }
                });
            }

            public void onDone(final byte[] data, final String contentType) {
                postVoiceUi(seq, new Runnable() {
                    public void run() {
                        onVoiceDone(data);
                    }
                });
            }

            public void onCancelled() {
                postVoiceUi(seq, new Runnable() {
                    public void run() {
                        resetVoiceAfterCallback();
                    }
                });
            }

            public void onFailed(final String message) {
                postVoiceUi(seq, new Runnable() {
                    public void run() {
                        resetVoiceAfterCallback();
                        ui.alert("录音失败:\n" + message);
                    }
                });
            }
        });
        voiceRecorder.start();
        repaint();
    }

    private void postVoiceUi(final int seq, final Runnable r) {
        try {
            ui.getMidlet().getDisplay().callSerially(new Runnable() {
                public void run() {
                    if (seq != voiceSeq) {
                        return;
                    }
                    r.run();
                }
            });
        } catch (Throwable ignored) {
        }
    }

    private void resetVoiceAfterCallback() {
        voiceRecorder = null;
        voiceStarted = false;
        voiceSeconds = 0;
        voiceCancel = false;
        repaint();
    }

    private void onVoiceDone(byte[] data) {
        if (voiceRecorder == null) {
            return; // 已经被退出/取消
        }
        voiceRecorder = null;
        voiceStarted = false;
        voiceSeconds = 0;
        if (data == null || data.length == 0) {
            ui.alert("录音为空");
            return;
        }
        String localId = newLocalId();
        if (!session.sendRecord(friend, data, localId)) {
            ui.alert("语音过大或发送失败");
            return;
        }
        Message m = new Message("[语音]", true);
        m.time = System.currentTimeMillis() / 1000;
        m.localId = localId;
        m.state = Message.ST_SENDING;
        m.media = Message.MEDIA_VOICE;
        addMessage(m);
        session.touchConversation(friend);
    }


    // ---------------- 收到的语音播放 ----------------


    /** 气泡内的语音条:左侧播放/停止图标 + 波形 + 状态短标签。 */
    private void paintVoiceBar(Graphics g, Message m, int bx, int contentTop, int bw, int contentH) {
        boolean loading = m == voicePlayMsg && voicePlayState == 1;
        boolean playing = m == voicePlayMsg && voicePlayState == 2;
        int cy = contentTop + contentH / 2;
        int accent = loading ? UI.C_DIM : UI.C_ACCENT;
        g.setColor(accent);
        if (playing) {
            g.fillRect(bx + 13, cy - 4, 8, 8); // 方形停止图标
        } else {
            g.fillTriangle(bx + 12, cy - 5, bx + 12, cy + 5, bx + 21, cy);
        }
        int[] hs = { 5, 9, 6, 11 };
        for (int i = 0; i < hs.length; i++) {
            g.fillRect(bx + 28 + i * 5, cy - hs[i] / 2, 2, hs[i]);
        }
        g.setFont(UI.F_SMALL);
        g.setColor(loading ? UI.C_DIM : UI.C_TEXT);
        String label = loading ? "加载中" : (playing ? "播放中" : "语音");
        g.drawString(label, bx + 56, cy - UI.F_SMALL.getHeight() / 2,
                Graphics.TOP | Graphics.LEFT);
    }

    /** 点语音气泡:第一次开始加载/播放,播放中再点停止。 */
    private void onVoiceTap(Message m) {
        if (m == voicePlayMsg && voicePlayState != 0) {
            stopVoicePlayback();
            return;
        }
        stopVoicePlayback();
        voicePlayMsg = m;
        voicePlayState = 1;
        voiceDirectTried = false;
        voiceExpectedType = null;
        final int token = voicePlaySeq; // stopVoicePlayback 已递增
        String fmt = "amr";
        try {
            fmt = VoicePlayer.chooseOutFormat();
            voiceExpectedType = VoicePlayer.contentTypeForFormat(fmt);
        } catch (Throwable t) {
            // 没有 MMAPI 也先把直链拿回来;真正播放时会给出明确失败
            voiceExpectedType = null;
        }
        repaint();
        String ref = m.recordRef == null ? "" : m.recordRef;
        if (!session.demoMode && ref.length() > 0) {
            try {
                session.requestVoiceAudio(friend, ref, token, fmt);
                return;
            } catch (Throwable t) {
                // 请求入口异常时继续尝试直链
            }
        }
        if (m.mediaUrl != null && m.mediaUrl.length() > 0) {
            loadVoiceUrl(m.mediaUrl, token);
        } else {
            failVoice(token, "没有可播放的语音来源");
        }
    }

    /** Session 转回 UI 线程的 get_record 结果。 */
    public void onVoiceAudio(int token, byte[] data, String err, String url) {
        if (token != voicePlaySeq || voicePlayMsg == null) {
            return;
        }
        if (data != null && data.length > 0) {
            playVoiceBytes(token, data, voiceExpectedType);
            return;
        }
        if (!voiceDirectTried) {
            voiceDirectTried = true;
            String fallback = voicePlayMsg.mediaUrl;
            if ((fallback == null || fallback.length() == 0) && url != null) {
                fallback = url;
            }
            if (fallback != null && fallback.length() > 0) {
                loadVoiceUrl(fallback, token);
                return;
            }
        }
        failVoice(token, err == null || err.length() == 0 ? "语音加载失败" : err);
    }

    private void loadVoiceUrl(final String url, final int token) {
        try {
            ImageLoader.loadRaw(url, new ImageLoader.RawListener() {
                public void bytesLoaded(String u, final byte[] data) {
                    postVoicePlayUi(token, new Runnable() {
                        public void run() {
                            if (voicePlayMsg == null) {
                                return;
                            }
                            if (data == null || data.length == 0) {
                                failVoice(token, "语音下载失败");
                            } else {
                                playVoiceBytes(token, data, null);
                            }
                        }
                    });
                }
            });
        } catch (Throwable t) {
            failVoice(token, "语音下载失败");
        }
    }

    private void playVoiceBytes(final int token, byte[] data, String expectedType) {
        if (token != voicePlaySeq || voicePlayMsg == null) {
            return;
        }
        String type = null;
        try {
            type = VoicePlayer.sniffContentType(data);
        } catch (Throwable t) {
            type = null;
        }
        if (type == null) {
            type = expectedType;
        }
        if (type == null) {
            failVoice(token, "语音格式不支持（可能是未转码的 SILK）");
            return;
        }
        try {
            final VoicePlayer p = new VoicePlayer();
            voicePlayer = p;
            p.play(data, type, new VoicePlayer.Listener() {
                public void onStarted() {
                    postVoicePlayUi(token, new Runnable() {
                        public void run() {
                            if (voicePlayMsg != null) {
                                voicePlayState = 2;
                                repaint();
                            }
                        }
                    });
                }

                public void onFinished() {
                    postVoicePlayUi(token, new Runnable() {
                        public void run() {
                            if (voicePlayMsg == null) {
                                return;
                            }
                            voicePlayer = null;
                            voicePlayMsg = null;
                            voicePlayState = 0;
                            voiceDirectTried = false;
                            voiceExpectedType = null;
                            repaint();
                        }
                    });
                }

                public void onFailed(final String why) {
                    postVoicePlayUi(token, new Runnable() {
                        public void run() {
                            failVoice(token, why);
                        }
                    });
                }
            });
        } catch (Throwable t) {
            voicePlayer = null;
            failVoice(token, "本机 MMAPI 不支持语音播放");
        }
    }

    private void postVoicePlayUi(final int token, final Runnable r) {
        try {
            ui.getMidlet().getDisplay().callSerially(new Runnable() {
                public void run() {
                    if (token != voicePlaySeq) {
                        return;
                    }
                    r.run();
                }
            });
        } catch (Throwable ignored) {
        }
    }

    /** 停止并作废当前播放/加载;可重复调用。 */
    private void stopVoicePlayback() {
        voicePlaySeq++;
        VoicePlayer p = voicePlayer;
        voicePlayer = null;
        if (p != null) {
            try {
                p.stop();
            } catch (Throwable ignored) {
            }
        }
        voicePlayMsg = null;
        voicePlayState = 0;
        voiceDirectTried = false;
        voiceExpectedType = null;
        repaint();
    }

    private void failVoice(int token, String why) {
        if (token != voicePlaySeq || voicePlayMsg == null) {
            return;
        }
        stopVoicePlayback();
        String msg = why == null || why.length() == 0 ? "语音播放失败" : why;
        if (msg.length() > 80) {
            msg = msg.substring(0, 80);
        }
        ui.alert("语音播放失败\n" + msg);
    }

    private void paintFavorites(Graphics g) {
        int kw = w / FAV_COLS;
        int panelY = inputY - FAV_ROWS * FAV_KH - 4;
        g.setColor(0xFFFFFF);
        g.fillRoundRect(4, panelY, w - 8, FAV_ROWS * FAV_KH + 4, 10, 10);
        g.setColor(UI.C_CARD_BD);
        g.drawRoundRect(4, panelY, w - 9, FAV_ROWS * FAV_KH + 3, 10, 10);
        Vector faces = session.favoriteFaces;
        if (faces.size() == 0) {
            g.setFont(UI.F_SMALL);
            g.setColor(UI.C_DIM);
            String t = session.favoritesLoaded ? "没有收藏表情" : "正在同步收藏表情...";
            g.drawString(t, w / 2, panelY + (FAV_ROWS * FAV_KH) / 2
                    - UI.F_SMALL.getHeight() / 2, Graphics.TOP | Graphics.HCENTER);
            return;
        }
        for (int i = 0; i < faces.size() && i < FAV_ROWS * FAV_COLS; i++) {
            int r = i / FAV_COLS;
            int c = i % FAV_COLS;
            int cx = c * kw + kw / 2;
            int cy = panelY + 2 + r * FAV_KH;
            String url = (String) faces.elementAt(i);
            Image img = (Image) favImgs.get(url);
            if (img == null) {
                Image cached = ImageLoader.cached(url);
                if (cached != null) {
                    img = scaleToBox(cached, 36, 36);
                    favImgs.put(url, img);
                }
            }
            if (img != null) {
                g.drawImage(img, cx, cy + (FAV_KH - img.getHeight()) / 2,
                        Graphics.TOP | Graphics.HCENTER);
            } else {
                ensureFavImage(url);
                g.setColor(0xEEF2F7);
                g.fillRoundRect(cx - 18, cy + 4, 36, 36, 6, 6);
                g.setColor(UI.C_CARD_BD);
                g.drawRoundRect(cx - 18, cy + 4, 35, 35, 6, 6);
            }
        }
    }

    private void ensureFavImage(final String url) {
        if (favImgs.containsKey(url)) {
            return;
        }
        Image cached = ImageLoader.cached(url);
        if (cached != null) {
            favImgs.put(url, scaleToBox(cached, 36, 36));
            return;
        }
        if (ImageLoader.isFailed(url) || ImageLoader.isLoading(url)) {
            return;
        }
        ImageLoader.load(url, new ImageLoader.Listener() {
            public void imageLoaded(String u, Image img) {
                if (img != null) {
                    favImgs.put(u, scaleToBox(img, 36, 36));
                }
                ChatScreen.this.repaint();
            }
        });
    }

    /** 等比缩进 36x36 格子 */
    private static Image scaleToBox(Image src, int maxW, int maxH) {
        int iw = src.getWidth();
        int ih = src.getHeight();
        if (iw <= 0 || ih <= 0) {
            return src;
        }
        int tw = iw;
        int th = ih;
        if (tw > maxW) {
            th = th * maxW / tw;
            tw = maxW;
        }
        if (th > maxH) {
            tw = tw * maxH / th;
            th = maxH;
        }
        if (tw < 1) {
            tw = 1;
        }
        if (th < 1) {
            th = 1;
        }
        return scaleNearest(src, tw, th);
    }

    // ---------------- 全屏看图 ----------------

    /** 当前是否为全屏看图 */
    public boolean isViewing() {
        return viewerImg != null;
    }

    /**
     * 单击图片进入全屏:黑底、按屏幕等比缩放,再次单击退出。
     *
     * 缩略图只有 150px 宽,直接放大只会看到马赛克,所以优先用已经下过的原图字节解码。
     * 原图没下过就先显示缩略图,再去取原图,取到后原地替换。
     */
    private void openViewer(final Message m) {
        openViewer(m.mediaUrl, (Image) m.img);
    }

    private void openViewer(final String url, final Image thumb) {
        Image src = thumb;
        if (src == null) {
            return;
        }
        stopNativeGif();
        viewerHint = null;
        byte[] raw = ImageLoader.cachedRaw(url);
        Image full = null;
        if (raw != null) {
            try {
                full = ImageLoader.decodeImage(raw);
            } catch (Throwable ignored) {
            }
        }
        viewerSeq++;
        viewerImg = fitScreen(full != null ? full : src);
        repaint();
        if (raw != null) {
            if (ImageLoader.isGifData(raw)) {
                tryNativeGif(raw);
            }
            return;
        }
        if (url == null || url.length() == 0
                || url.startsWith("local") || url.startsWith("demo")) {
            return;
        }
        final int token = viewerSeq;
        ImageLoader.loadRaw(url, new ImageLoader.RawListener() {
            public void bytesLoaded(String u, final byte[] data) {
                if (data == null || data.length == 0) {
                    return;
                }
                try {
                    ui.getMidlet().getDisplay().callSerially(new Runnable() {
                        public void run() {
                            if (token != viewerSeq || viewerImg == null) {
                                return; // 已经退出看图 / 换了另一张
                            }
                            Image big = null;
                            try {
                                big = ImageLoader.decodeImage(data);
                            } catch (Throwable ignored) {
                            }
                            if (big != null) {
                                viewerImg = fitScreen(big);
                                repaint();
                            }
                            if (ImageLoader.isGifData(data)) {
                                tryNativeGif(data);
                            }
                        }
                    });
                } catch (Throwable ignored) {
                }
            }
        });
    }

    /** 气泡左下角的小 GIF 角标:半透明灰底 + 浅色小字,不含动画。 */
    private void paintGifBadge(Graphics g, int imgX, int imgY, int imgW, int imgH) {
        Image badge = gifBadge;
        if (badge == null) {
            badge = createGifBadge();
            if (badge == null) {
                return;
            }
            gifBadge = badge;
        }
        int bw = badge.getWidth();
        int bh = badge.getHeight();
        int bx = imgX + 2;
        int by = imgY + imgH - bh - 2;
        if (by < imgY + 1) {
            by = imgY + 1;
        }
        if (bx + bw > imgX + imgW - 1) {
            bx = imgX + Math.max(1, imgW - bw - 1);
        }
        g.drawImage(badge, bx, by, Graphics.TOP | Graphics.LEFT);
    }

    /** 生成半透明灰色 GIF 小角标(黑色不透明 fillRect 做不到 alpha,只能先做成 ARGB 图)。 */
    private Image createGifBadge() {
        try {
            int tw = UI.F_SMALL.stringWidth("GIF");
            int fh = UI.F_SMALL.getHeight();
            int bw = tw + 4;
            int bh = fh + 1;
            Image tmp = Image.createImage(bw, bh);
            Graphics bg = tmp.getGraphics();
            bg.setColor(0x606060);
            bg.fillRect(0, 0, bw, bh);
            bg.setColor(0xFFFFFF);
            bg.setFont(UI.F_SMALL);
            bg.drawString("GIF", 2, 0, Graphics.TOP | Graphics.LEFT);
            int[] pix = new int[bw * bh];
            tmp.getRGB(pix, 0, bw, 0, 0, bw, bh);
            for (int i = 0; i < pix.length; i++) {
                int rgb = pix[i] & 0xFFFFFF;
                if (rgb == 0x606060) {
                    pix[i] = 0x80606060; // 50% 透明灰底
                } else {
                    pix[i] = 0xCC000000 | rgb; // 浅色文字 80% 不透明
                }
            }
            return Image.createRGBImage(pix, bw, bh, true);
        } catch (Throwable t) {
            return null;
        }
    }

    /** 全屏看图底部单行灰字提示:小黑底,不弹窗、不遮住图片中央 */
    private void paintViewerHint(Graphics g) {
        if (viewerHint == null || viewerHint.length() == 0) {
            return;
        }
        int lh = UI.F_SMALL.getHeight() + 8;
        int y = h - lh;
        if (y < 0) {
            y = 0;
        }
        g.setColor(0x000000);
        g.fillRect(0, y, w, lh);
        g.setFont(UI.F_SMALL);
        g.setColor(0xB0B0B0);
        g.drawString(viewerHint, w / 2, y + 4, Graphics.TOP | Graphics.HCENTER);
    }

    private void closeViewer() {
        stopNativeGif();
        viewerImg = null;
        viewerHint = null;
        viewerSeq++;
        repaint();
    }

    /** 全屏 GIF:优先试设备原生 MMAPI image/gif 播放,不行就保留静态首帧。 */
    private void tryNativeGif(byte[] data) {
        if (data == null || !ImageLoader.isGifData(data)) {
            return;
        }
        viewerHint = null;
        boolean started = false;
        try {
            if (nativeGif == null) {
                nativeGif = new NativeGifPlayer();
            }
            started = nativeGif.start(data, ui.getMidlet().getDisplay(), w, h);
        } catch (Throwable ignored) {
            started = false; // 没有 VideoControl 类 / 旧机 MMAPI 也能安全退回首帧
        }
        if (started) {
            return;
        }
        viewerHint = "本机不支持 GIF 动画，显示首帧";
        repaint();
    }

    private void stopNativeGif() {
        if (nativeGif != null) {
            nativeGif.stop();
        }
    }

    /** 等比缩放到屏幕内,绝不放大(放大只会糊) */
    private Image fitScreen(Image src) {
        int iw = src.getWidth();
        int ih = src.getHeight();
        if (iw <= 0 || ih <= 0) {
            return src;
        }
        if (w <= 0 || h <= 0) {
            return src;
        }
        if (iw <= w && ih <= h) {
            return src;
        }
        int tw = iw;
        int th = ih;
        if (tw > w) {
            th = th * w / tw;
            tw = w;
        }
        if (th > h) {
            tw = tw * h / th;
            th = h;
        }
        return scaleNearest(src, Math.max(1, tw), Math.max(1, th));
    }

    // ---------------- 触屏与菜单 ----------------

    private Message hitMsg(int px, int py) {
        int y = msgAreaY + msgAreaH - 4 - totalH + scrollPx;
        for (int i = 0; i < msgs.size(); i++) {
            Message m = (Message) msgs.elementAt(i);
            Vector wl = (Vector) msgLines.elementAt(i);
            int mh = msgHeight(m, wl);
            if (py >= y && py < y + mh) {
                // 已发送的按协议 id;发送失败的按本地 id(还没有协议 id)
                if (m.me && ((m.state == Message.ST_NORMAL
                        && m.id != null && m.id.length() > 0)
                        || (m.state == Message.ST_FAILED
                        && m.media == Message.MEDIA_TEXT
                        && m.localId != null && m.localId.length() > 0))) {
                    return m;
                }
                return null;
            }
            y += mh + 8;
        }
        return null;
    }

    /** 点按到任意一条消息(用于图片/文件交互) */
    private Message hitAny(int px, int py) {
        int y = msgAreaY + msgAreaH - 4 - totalH + scrollPx;
        for (int i = 0; i < msgs.size(); i++) {
            Message m = (Message) msgs.elementAt(i);
            Vector wl = (Vector) msgLines.elementAt(i);
            int mh = msgHeight(m, wl);
            if (py >= y && py < y + mh) {
                return m;
            }
            y += mh + 8;
        }
        return null;
    }

    /** 命中群聊/私聊的气泡左侧头像(只有别人发的消息才有头像) */
    private Message hitAvatar(int px, int py) {
        if (px < 4 || px >= 22) {
            return null;
        }
        int y = msgAreaY + msgAreaH - 4 - totalH + scrollPx;
        for (int i = 0; i < msgs.size(); i++) {
            Message m = (Message) msgs.elementAt(i);
            Vector wl = (Vector) msgLines.elementAt(i);
            int mh = msgHeight(m, wl);
            if (py >= y && py < y + mh) {
                if (m.me || m.state == Message.ST_SYSTEM
                        || m.state == Message.ST_RECALLED) {
                    return null;
                }
                int top = y + senderLineH(m) + 2;
                return py >= top && py < top + 18 ? m : null;
            }
            y += mh + 8;
        }
        return null;
    }

    /** 长按他人头像:把 @昵称 放进输入框;有有效 id 时发送会变成 at 段。 */
    private void mentionFromAvatar(Message target) {
        if (target == null || target.me) {
            return;
        }
        String name;
        long id;
        if (session.isGroup(friend)) {
            name = target.sender;
            if (name == null || name.length() == 0) {
                name = "成员";
            }
            id = target.senderId;
        } else {
            name = session.displayName(friend);
            if (name == null || name.length() == 0) {
                name = "好友";
            }
            id = Friend.idOf(friend);
        }
        String token = "@" + name;
        if (input.getValue().length() + token.length() + 1 > input.maxLen) {
            ui.alert("输入框已满");
            return;
        }
        if (voiceMode) {
            setVoiceMode(false);
        }
        emojiOpen = false;
        input.insert(token + " ");
        if (id > 0) {
            pendingMentions.addElement(new Segment.Mention(token, id));
        }
        setFocus(input);
        repaint();
    }

    /** 下载并缩放图片,完成后刷新消息高度 */
    private void loadImage(final Message m) {
        if (m.media != Message.MEDIA_IMAGE || m.imgState == 1 || m.imgState == 2) {
            return;
        }
        if (m.mediaUrl == null || m.mediaUrl.startsWith("demo")
                || m.mediaUrl.startsWith("local")) {
            return;
        }
        m.imgState = 1;
        repaint();
        ImageLoader.load(m.mediaUrl, new ImageLoader.Listener() {
            public void imageLoaded(String url, final Image img) {
                // 回调在下载 worker 线程:图片状态/尺寸/重排必须回 UI 线程。
                try {
                    ui.getMidlet().getDisplay().callSerially(new Runnable() {
                        public void run() {
                            applyLoadedImage(m, img);
                        }
                    });
                } catch (Throwable ignored) {
                }
            }
        });
    }

    private void applyLoadedImage(Message m, Image img) {
        m.gif = ImageLoader.isGifUrl(m.mediaUrl);
        if (img == null) {
            m.imgState = 3;
        } else {
            int iw = img.getWidth();
            int ih = img.getHeight();
            if (iw <= 0 || ih <= 0 || (long) iw * ih > 512L * 1024L) {
                m.imgState = 3; // 大图 decode 后的原图会瞬间吃掉 CLDC 堆
            } else {
                int maxW = maxBubbleW() - 16;
                if (maxW > 150) {
                    maxW = 150;
                }
                int maxH = 150;
                int sw = iw;
                int sh = ih;
                if (sw > maxW) {
                    sh = sh * maxW / sw;
                    sw = maxW;
                }
                if (sh > maxH) {
                    sw = sw * maxH / sh;
                    sh = maxH;
                }
                if (sw < 1) {
                    sw = 1;
                }
                if (sh < 1) {
                    sh = 1;
                }
                m.img = scaleNearest(img, sw, sh);
                m.imgW = sw;
                m.imgH = sh;
                m.imgState = 2;
            }
        }
        recalcTotals();
        repaint();
    }

    /** 最近邻缩放(MIDP 没有 drawImage 缩放,用 getRGB/createRGBImage 实现) */
    private static Image scaleNearest(Image src, int tw, int th) {
        int w0 = src.getWidth();
        int h0 = src.getHeight();
        if (w0 <= 0 || h0 <= 0) {
            return src;
        }
        int[] srcPix = new int[w0 * h0];
        src.getRGB(srcPix, 0, w0, 0, 0, w0, h0);
        int[] dst = new int[tw * th];
        for (int y = 0; y < th; y++) {
            int sy = y * h0 / th;
            for (int x = 0; x < tw; x++) {
                dst[y * tw + x] = srcPix[sy * w0 + x * w0 / tw];
            }
        }
        try {
            return Image.createRGBImage(dst, tw, th, true);
        } catch (Throwable e) {
            return src;
        }
    }

    /** 图片加载后高度变化,重算总高度 */
    private void recalcTotals() {
        totalH = 0;
        for (int i = 0; i < msgs.size(); i++) {
            totalH += msgHeight((Message) msgs.elementAt(i),
                    (Vector) msgLines.elementAt(i)) + 8;
        }
        clampScroll();
    }

    private void paintSelectionBar(Graphics g) {
        g.setColor(UI.C_ACCENT);
        g.fillRect(0, inputY + 1, w, h - inputY - 1);
        int n = SELECTION_ACTIONS.length;
        g.setFont(UI.F_SMALL);
        g.setColor(0xFFFFFF);
        for (int i = 0; i < n; i++) {
            int x0 = (i * w + n - 1) / n;
            int x1 = ((i + 1) * w + n - 1) / n;
            g.drawString(SELECTION_ACTIONS[i], (x0 + x1) / 2,
                    inputY + (h - inputY - UI.F_SMALL.getHeight()) / 2,
                    Graphics.TOP | Graphics.HCENTER);
        }
    }

    private void selectionBarClicked(int px, int py) {
        int n = SELECTION_ACTIONS.length;
        int i = Math.min(n - 1, Math.max(0, px * n / w));
        if (i == 0) {
            startForward(FORWARD_SEQ);
        } else if (i == 1) {
            startForward(FORWARD_MERGE);
        } else if (i == 2) {
            startMultiSave();
        } else if (i == 3) {
            startMultiCollect();
        } else if (i == 4) {
            exitSelection();
        }
    }

    private static boolean selectable(Message m) {
        return m != null && m.state == Message.ST_NORMAL;
    }

    private void pruneSelection() {
        for (int i = selectedMsgs.size() - 1; i >= 0; i--) {
            Message m = (Message) selectedMsgs.elementAt(i);
            if (msgs.indexOf(m) < 0 || !selectable(m)) {
                selectedMsgs.removeElementAt(i);
            }
        }
    }

    private boolean isSelectedMessage(Message m) {
        for (int i = 0; i < selectedMsgs.size(); i++) {
            if (selectedMsgs.elementAt(i) == m) {
                return true;
            }
        }
        return false;
    }

    private void toggleSelection(Message m) {
        if (!selectable(m)) {
            return;
        }
        for (int i = 0; i < selectedMsgs.size(); i++) {
            if (selectedMsgs.elementAt(i) == m) {
                selectedMsgs.removeElementAt(i);
                repaint();
                return;
            }
        }
        selectedMsgs.addElement(m);
        repaint();
    }

    private void enterSelection(Message m) {
        if (!selectable(m)) {
            return;
        }
        if (voiceMode) {
            setVoiceMode(false);
        }
        emojiOpen = false;
        if (replyTo != null) {
            clearReplyState();
        }
        selectionMode = true;
        selectedMsgs.removeAllElements();
        selectedMsgs.addElement(m);
        rewrapMessages();
        setFocus(null);
        repaint();
    }

    private void exitSelection() {
        selectionMode = false;
        selectedMsgs.removeAllElements();
        rewrapMessages();
        if (!voiceMode) {
            setFocus(input);
        }
        repaint();
    }

    private Vector selectedInOrder() {
        pruneSelection();
        Vector out = new Vector();
        for (int i = 0; i < msgs.size(); i++) {
            Message m = (Message) msgs.elementAt(i);
            if (selectable(m) && isSelectedMessage(m)) {
                out.addElement(m);
            }
        }
        return out;
    }

    private void startForward(final int mode) {
        if (forwarding != null) {
            ui.alert("正在转发中,请稍候");
            return;
        }
        final Vector items = selectedInOrder();
        if (items.size() == 0) {
            ui.alert("请先选择消息");
            return;
        }
        if (mode == FORWARD_MERGE && items.size() > 50) {
            ui.alert("合并转发最多 50 条");
            return;
        }
        final int epoch = session.connectionEpoch();
        ui.push(new ForwardPickerScreen(new ForwardPickerScreen.Listener() {
            public void onPick(String key) {
                if (epoch != session.connectionEpoch() || !allForwardItemsUsable(items)) {
                    ui.alert("消息已撤回、已不在窗口或连接已变更，转发已取消");
                    return;
                }
                beginForward(items, key, mode, epoch);
            }
        }));
    }

    private boolean forwardItemUsable(Message m) {
        return m != null && msgs.indexOf(m) >= 0 && m.state == Message.ST_NORMAL;
    }

    private boolean allForwardItemsUsable(Vector items) {
        if (items == null || items.size() == 0) {
            return false;
        }
        for (int i = 0; i < items.size(); i++) {
            if (!forwardItemUsable((Message) items.elementAt(i))) {
                return false;
            }
        }
        return true;
    }

    private void beginForward(Vector items, String key, int mode, int epoch) {
        if (items == null || items.size() == 0
                || epoch != session.connectionEpoch() || !allForwardItemsUsable(items)
                || (mode == FORWARD_MERGE && items.size() > 50)) {
            ui.alert(mode == FORWARD_MERGE && items != null && items.size() > 50
                    ? "合并转发最多 50 条" : "消息已失效，转发已取消");
            return;
        }
        ForwardState st = new ForwardState();
        st.mode = mode;
        st.target = key;
        st.items = items;
        st.epoch = epoch;
        if (mode == FORWARD_MERGE) {
            st.nodes = new Vector();
        }
        forwarding = st;
        exitSelection();
        sendNextForward(st);
    }

    private void sendNextForward(final ForwardState st) {
        if (forwarding != st) {
            return;
        }
        if (st.epoch != session.connectionEpoch()) {
            abortForward(st, "连接已变更");
            return;
        }
        if (!session.connected()) {
            abortForward(st, "连接已断开");
            return;
        }
        if (st.index >= st.items.size()) {
            if (st.mode == FORWARD_MERGE) {
                sendMergedForward(st);
            } else {
                finishForward(st);
            }
            return;
        }
        final Message m = (Message) st.items.elementAt(st.index);
        if (!forwardItemUsable(m)) {
            abortForward(st, "消息已撤回或已不在当前窗口");
            return;
        }
        Vector segs = m.rawSegments;
        if (segs != null && segs.size() > 0 && !m.rawSegmentsTruncated) {
            handleForwardSegments(st, segs);
            return;
        }
        if (m.id != null && m.id.length() > 0) {
            session.requestMessageById(m.id, new Api.Result() {
                public void onResult(final Object data, final boolean ok, final String message) {
                    postToUi(new Runnable() {
                        public void run() {
                            if (forwarding != st) {
                                return;
                            }
                            if (st.epoch != session.connectionEpoch()) {
                                abortForward(st, "连接已变更");
                                return;
                            }
                            Vector segs = null;
                            if (ok) {
                                segs = EventParser.rawMessageSegments(data);
                                if (segs == null || segs.size() == 0) {
                                    EventParser.Parsed p = EventParser.parse(Json.map(data), session.qq);
                                    if (p.kind == EventParser.KIND_MESSAGE) {
                                        segs = p.message == null ? null : p.message.rawSegments;
                                    }
                                }
                            }
                            if (segs == null || segs.size() == 0) {
                                failForward(st, ok ? "get_msg 没有原始消息段"
                                        : (message == null ? "get_msg 失败" : message));
                                return;
                            }
                            handleForwardSegments(st, segs);
                        }
                    });
                }
            });
            return;
        }
        failForward(st, "没有原始消息段");
    }

    /** 逐条:立即发当前消息;合并:先收集 node 内容,最后一次性发。 */
    private void handleForwardSegments(ForwardState st, Vector segs) {
        if (!forwardItemUsable((Message) st.items.elementAt(st.index))) {
            abortForward(st, "消息已撤回或已不在当前窗口");
            return;
        }
        if (st.mode == FORWARD_MERGE) {
            Message m = (Message) st.items.elementAt(st.index);
            if (m.anonymousName != null && m.anonymousName.length() > 0) {
                failForward(st, "匿名消息不支持合并转发");
                return;
            }
            st.nodes.addElement(buildForwardNode(m, segs));
            st.index++;
            sendNextForward(st);
            return;
        }
        sendForwardSegs(st, segs);
    }

    private Hashtable buildForwardNode(Message m, Vector segs) {
        long uid = m.me ? session.qq : m.senderId;
        if (uid <= 0L && !session.isGroup(friend)) {
            uid = Friend.idOf(friend);
        }
        String nick = m.me ? (session.user == null ? "我" : session.user)
                : (m.senderNickname != null && m.senderNickname.length() > 0
                        ? m.senderNickname : m.sender);
        if (nick == null || nick.length() == 0) {
            nick = session.isGroup(friend) ? "成员" : session.displayName(friend);
        }
        return Segment.nodeSegment(uid, nick, segs);
    }

    private void sendMergedForward(final ForwardState st) {
        if (forwarding != st) {
            return;
        }
        if (st.epoch != session.connectionEpoch() || !session.connected()) {
            abortForward(st, st.epoch != session.connectionEpoch() ? "连接已变更" : "连接已断开");
            return;
        }
        if (st.nodes.size() > 50) {
            abortForward(st, "合并转发最多 50 条");
            return;
        }
        if (!allForwardItemsUsable(st.items)) {
            abortForward(st, "有消息已撤回或已不在当前窗口");
            return;
        }
        session.sendRawSegments(st.target, st.nodes, new Api.Result() {
            public void onResult(Object data, final boolean ok, final String message) {
                postToUi(new Runnable() {
                    public void run() {
                        if (forwarding != st) {
                            return;
                        }
                        if (st.epoch != session.connectionEpoch()) {
                            abortForward(st, "连接已变更");
                            return;
                        }
                        forwarding = null;
                        repaint();
                        if (ok) {
                            ui.alert("合并转发已发送");
                        } else {
                            ui.alert("合并转发失败: " + (message == null ? "" : message));
                        }
                    }
                });
            }
        });
    }

    private void sendForwardSegs(final ForwardState st, Vector segs) {
        if (st.epoch != session.connectionEpoch() || !session.connected()) {
            abortForward(st, st.epoch != session.connectionEpoch() ? "连接已变更" : "连接已断开");
            return;
        }
        session.sendRawSegments(st.target, segs, new Api.Result() {
            public void onResult(Object data, final boolean ok, final String message) {
                postToUi(new Runnable() {
                    public void run() {
                        if (forwarding != st) {
                            return;
                        }
                        if (st.epoch != session.connectionEpoch()
                                || (!ok && !session.connected())) {
                            abortForward(st, st.epoch != session.connectionEpoch()
                                    ? "连接已变更" : "连接已断开");
                            return;
                        }
                        if (ok) {
                            st.ok++;
                        } else {
                            st.errors.addElement(forwardItemLabel(st) + ": "
                                    + (message == null ? "失败" : message));
                        }
                        st.index++;
                        sendNextForward(st);
                    }
                });
            }
        });
    }

    private String forwardItemLabel(ForwardState st) {
        Message m = (Message) st.items.elementAt(st.index);
        return "第 " + (st.index + 1) + " 条(" + UI.cut(m.text, 8) + ")";
    }

    private void failForward(ForwardState st, String why) {
        if (forwarding != st) {
            return;
        }
        if (st.mode == FORWARD_MERGE) {
            forwarding = null;
            repaint();
            ui.alert("合并转发失败:\n" + forwardItemLabel(st) + ": "
                    + (why == null ? "失败" : why));
            return;
        }
        st.errors.addElement(forwardItemLabel(st) + ": " + (why == null ? "失败" : why));
        st.index++;
        sendNextForward(st);
    }

    private void finishForward(ForwardState st) {
        if (forwarding != st) {
            return;
        }
        StringBuffer b = new StringBuffer();
        b.append("逐条转发完成: 成功 ").append(st.ok).append('/').append(st.items.size());
        if (st.errors.size() > 0) {
            b.append("\n失败 ").append(st.errors.size()).append(" 条:");
            int n = Math.min(3, st.errors.size());
            for (int i = 0; i < n; i++) {
                b.append('\n').append(st.errors.elementAt(i));
            }
            if (st.errors.size() > n) {
                b.append("\n...");
            }
        }
        forwarding = null;
        repaint();
        ui.alert(b.toString());
    }

    private void startMultiSave() {
        if (saving != null) {
            ui.alert("正在保存中,请稍候");
            return;
        }
        Vector items = selectedInOrder();
        if (items.size() == 0) {
            ui.alert("请先选择消息");
            return;
        }
        SaveState st = new SaveState();
        st.tasks = new Vector();
        for (int i = 0; i < items.size(); i++) {
            Message m = (Message) items.elementAt(i);
            if (hasMediaParts(m)) {
                for (int j = 0; j < m.mediaParts.size(); j++) {
                    Message.MediaPart part = (Message.MediaPart) m.mediaParts.elementAt(j);
                    SaveTask task = new SaveTask();
                    task.url = part.url;
                    task.label = "第 " + (i + 1) + " 条(" + UI.cut(m.text, 6)
                            + ") 图 " + (j + 1) + "/" + m.mediaParts.size();
                    st.tasks.addElement(task);
                }
            } else {
                SaveTask task = new SaveTask();
                task.url = m.mediaUrl;
                task.label = "第 " + (i + 1) + " 条(" + UI.cut(m.text, 8) + ")";
                st.tasks.addElement(task);
            }
        }
        saving = st;
        exitSelection();
        nextSave(st);
    }

    private void nextSave(final SaveState st) {
        if (saving != st) {
            return;
        }
        if (st.index >= st.tasks.size()) {
            finishSave(st);
            return;
        }
        SaveTask task = (SaveTask) st.tasks.elementAt(st.index);
        String url = task.url;
        if (url == null || url.length() == 0
                || url.startsWith("demo") || url.startsWith("local")) {
            saveFail(st, "没有可下载的媒体");
            return;
        }
        final String u = url;
        ImageLoader.loadRaw(u, new ImageLoader.RawListener() {
            public void bytesLoaded(String loadedUrl, final byte[] data) {
                if (data == null || data.length == 0) {
                    postToUi(new Runnable() {
                        public void run() {
                            saveFail(st, "下载失败");
                        }
                    });
                    return;
                }
                saveBytesAsync(data, saveExtForUrl(u), new FileSaveDone() {
                    public void saved(String path) {
                        if (saving != st) {
                            return;
                        }
                        if (path == null) {
                            saveFail(st, "保存失败:没有存储权限或磁盘已满");
                            return;
                        }
                        st.ok++;
                        st.index++;
                        nextSave(st);
                    }
                });
            }
        });
    }

    private void saveBytesAsync(final byte[] data, final String ext,
                                final FileSaveDone done) {
        Thread t = new Thread(new Runnable() {
            public void run() {
                String saved;
                try {
                    saved = FileUtil.saveImage(data, ext);
                } catch (Throwable t) {
                    saved = null;
                }
                final String path = saved;
                postToUi(new Runnable() {
                    public void run() {
                        if (done != null) {
                            done.saved(path);
                        }
                    }
                });
            }
        });
        t.start();
    }

    private void saveMessageParts(Message m) {
        if (saving != null) {
            ui.alert("正在保存中,请稍候");
            return;
        }
        SaveState st = new SaveState();
        st.tasks = new Vector();
        for (int i = 0; i < m.mediaParts.size(); i++) {
            Message.MediaPart part = (Message.MediaPart) m.mediaParts.elementAt(i);
            SaveTask task = new SaveTask();
            task.url = part.url;
            task.label = "图片 " + (i + 1) + "/" + m.mediaParts.size();
            st.tasks.addElement(task);
        }
        saving = st;
        nextSave(st);
    }

    private static String saveExtForUrl(String url) {
        String lower = url.toLowerCase();
        if (lower.indexOf(".png") >= 0) {
            return "png";
        }
        if (lower.indexOf(".gif") >= 0) {
            return "gif";
        }
        if (lower.indexOf(".mp4") >= 0) {
            return "mp4";
        }
        if (lower.indexOf(".3gp") >= 0) {
            return "3gp";
        }
        return "jpg";
    }

    private void saveFail(SaveState st, String why) {
        if (saving != st) {
            return;
        }
        SaveTask task = (SaveTask) st.tasks.elementAt(st.index);
        st.errors.addElement(task.label + ": " + (why == null ? "失败" : why));
        st.index++;
        nextSave(st);
    }

    private void finishSave(SaveState st) {
        if (saving != st) {
            return;
        }
        StringBuffer b = new StringBuffer();
        b.append("保存完成: 成功 ").append(st.ok).append('/').append(st.tasks.size())
                .append(" 个文件");
        if (st.errors.size() > 0) {
            b.append("\n失败 ").append(st.errors.size()).append(" 条:");
            int n = Math.min(3, st.errors.size());
            for (int i = 0; i < n; i++) {
                b.append('\n').append(st.errors.elementAt(i));
            }
            if (st.errors.size() > n) {
                b.append("\n...");
            }
        }
        saving = null;
        repaint();
        ui.alert(b.toString());
    }

    private static String collectRawData(Message m) {
        if (m.rawMessage != null && m.rawMessage.length() > 0) {
            return m.rawMessage;
        }
        return m.text == null ? "" : m.text;
    }

    private static String collectBrief(Message m) {
        return UI.cut(m.text == null ? "" : m.text, 24);
    }

    private void startMultiCollect() {
        if (collecting != null) {
            ui.alert("正在收藏中,请稍候");
            return;
        }
        Vector items = selectedInOrder();
        if (items.size() == 0) {
            ui.alert("请先选择消息");
            return;
        }
        CollectState st = new CollectState();
        st.items = items;
        st.epoch = session.connectionEpoch();
        collecting = st;
        exitSelection();
        nextCollect(st);
    }

    private void nextCollect(final CollectState st) {
        if (collecting != st) {
            return;
        }
        if (st.epoch != session.connectionEpoch()) {
            abortCollect(st, "连接已变更");
            return;
        }
        if (!session.connected()) {
            abortCollect(st, "连接已断开");
            return;
        }
        if (st.index >= st.items.size()) {
            finishCollect(st);
            return;
        }
        Message m = (Message) st.items.elementAt(st.index);
        session.createCollection(collectRawData(m), collectBrief(m), new Api.Result() {
            public void onResult(Object data, final boolean ok, final String message) {
                postToUi(new Runnable() {
                    public void run() {
                        if (collecting != st) {
                            return;
                        }
                        if (st.epoch != session.connectionEpoch()
                                || (!ok && !session.connected())) {
                            abortCollect(st, st.epoch != session.connectionEpoch()
                                    ? "连接已变更" : "连接已断开");
                            return;
                        }
                        if (ok) {
                            st.ok++;
                        } else {
                            Message m = (Message) st.items.elementAt(st.index);
                            st.errors.addElement("第 " + (st.index + 1) + " 条("
                                    + UI.cut(m.text, 8) + "): "
                                    + (message == null ? "失败" : message));
                        }
                        st.index++;
                        nextCollect(st);
                    }
                });
            }
        });
    }

    private void finishCollect(CollectState st) {
        if (collecting != st) {
            return;
        }
        StringBuffer b = new StringBuffer();
        b.append("收藏完成: 成功 ").append(st.ok).append('/').append(st.items.size());
        if (st.errors.size() > 0) {
            b.append("\n失败 ").append(st.errors.size()).append(" 条:");
            int n = Math.min(3, st.errors.size());
            for (int i = 0; i < n; i++) {
                b.append('\n').append(st.errors.elementAt(i));
            }
            if (st.errors.size() > n) {
                b.append("\n...");
            }
        }
        collecting = null;
        repaint();
        ui.alert(b.toString());
    }

    private void postToUi(final Runnable r) {
        try {
            ui.getMidlet().getDisplay().callSerially(r);
        } catch (Throwable ignored) {
        }
    }

    private void openForward(Message m) {
        if (openingForward) {
            return;
        }
        final String id = messageForwardId(m);
        if (id == null || id.length() == 0) {
            ui.alert("没有合并转发 id");
            return;
        }
        openingForward = true;
        session.requestForwardMsg(id, new Api.Result() {
            public void onResult(Object data, final boolean ok, final String message) {
                postToUi(new Runnable() {
                    public void run() {
                        boolean current = ui != null && ui.getCurrent() == ChatScreen.this;
                        openingForward = false;
                        if (!current) {
                            return;
                        }
                        if (!ok) {
                            ui.alert("读取聊天记录失败: " + (message == null ? "" : message));
                            return;
                        }
                        final Vector entries = EventParser.forwardEntries(data, 50);
                        if (entries.size() == 0) {
                            ui.alert("聊天记录为空");
                            return;
                        }
                        ui.push(new ForwardViewScreen(entries, EventParser.forwardTitle(data, 50)));
                    }
                });
            }
        });
    }

    public void keyPressed(int keyCode) {
        if (viewerImg != null) {
            closeViewer(); // 看图时任意键退出;软键也不再弹栈(否则退得太深)
            return;
        }
        super.keyPressed(keyCode);
    }

    /** 语音模式下返回键先回键盘模式,不直接退出聊天页 */
    public boolean onBack() {
        if (viewerImg != null) {
            closeViewer();
            return true;
        }
        if (selectionMode) {
            exitSelection();
            return true;
        }
        if (attachDrawerOpen) {
            closeAttachDrawer();
            return true;
        }
        if (voiceMode) {
            setVoiceMode(false);
            return true;
        }
        if (replyTo != null) {
            clearReplyState();
            return true;
        }
        return false;
    }

    public void pointerPressed(int px, int py) {
        tapAvatar = null;
        if (viewerImg != null) {
            return; // 松手时退出,见 pointerReleased
        }
        if (hasPopup()) {
            super.pointerPressed(px, py);
            return;
        }
        if (attachDrawerOpen) {
            if (hitAttachDrawer(px, py)) {
                super.pointerPressed(px, py);
            } else {
                closeAttachDrawer();
            }
            return;
        }
        if (py < UI.TITLE_H) {
            if (selectionMode) {
                if (px < 30) {
                    exitSelection();
                }
                return;
            }
            if (px < 30) {
                ui.back();
            } else {
                ui.push(new ProfileScreen(friend,
                        session.isGroup(friend) ? friend : null));
            }
            return;
        }
        if (selectionMode && py >= inputY) {
            selectionBarClicked(px, py);
            return;
        }
        if (replyTo != null && py >= inputY - REPLY_BAR_H && py < inputY) {
            if (px >= w - 46) {
                clearReplyState();
            }
            return;
        }
        if (emojiOpen) {
            int panelY = inputY - FAV_ROWS * FAV_KH - 4;
            if (py >= panelY && py < inputY) {
                int c = Math.min(FAV_COLS - 1, Math.max(0, px * FAV_COLS / w));
                int r = Math.min(FAV_ROWS - 1, Math.max(0, (py - panelY - 2) / FAV_KH));
                int i = r * FAV_COLS + c;
                Vector faces = session.favoriteFaces;
                if (i >= 0 && i < faces.size()) {
                    sendFavorite((String) faces.elementAt(i));
                    return;
                }
            }
            emojiOpen = false;
            repaint();
            return;
        }
        if (!voiceMode && btnAttach.pointerHit(px, py)) {
            // 麦克风按钮:短按切语音模式,长按开相册。不能交给 Button.handlePointer(它在按下时就 click)
            attachPressed = true;
            attachPressX = px;
            attachPressY = py;
            attachPressMs = System.currentTimeMillis();
            setFocus(btnAttach);
            repaint();
            return;
        }
        if (voiceMode) {
            if (btnEmoji.pointerHit(px, py)) {
                super.pointerPressed(px, py);
                return;
            }
            if (voiceBarHit(px, py)) {
                startVoiceRecording(py);
                return;
            }
        }
        if (py >= msgAreaY && py < inputY) {
            // 点消息区时把焦点回给输入框,这样点完能直接继续打字(语音模式下不要动按钮焦点)
            if (!voiceMode && !selectionMode) {
                setFocus(input);
            }
            msgDragging = true;
            msgLastY = py;
            pressStartX = px;
            pressStartY = py;
            pressMs = System.currentTimeMillis();
            tapCandidate = hitMsg(px, py);
            tapAny = hitAny(px, py);
            tapAvatar = hitAvatar(px, py);
            return;
        }
        msgDragging = false;
        super.pointerPressed(px, py);
    }

    public void pointerDragged(int px, int py) {
        if (viewerImg != null) {
            return;
        }
        if (voiceGesture) {
            voiceCancel = voicePressY - py > 40;
            repaint();
            return;
        }
        if (attachPressed) {
            return;
        }
        if (hasPopup()) {
            super.pointerDragged(px, py);
            return;
        }
        if (msgDragging) {
            scrollPx += py - msgLastY;
            msgLastY = py;
            lastScrollMs = System.currentTimeMillis();
            clampScroll();
            repaint();
            return;
        }
        super.pointerDragged(px, py);
    }

    public void pointerReleased(int px, int py) {
        if (viewerImg != null) {
            closeViewer();
            return;
        }
        if (voiceGesture) {
            voiceGesture = false;
            if (voiceRecorder != null) {
                voiceRecorder.stop(voiceCancel);
            }
            return;
        }
        if (attachPressed) {
            attachPressed = false;
            boolean same = Math.abs(py - attachPressY) < 6
                    && Math.abs(px - attachPressX) < 6;
            if (same) {
                if (System.currentTimeMillis() - attachPressMs >= LONG_PRESS_MS) {
                    openPicker(); // 长按麦克风:相册/文件
                } else {
                    setVoiceMode(true); // 短按麦克风:直接进语音模式
                }
            }
            return;
        }
        if (hasPopup()) {
            super.pointerReleased(px, py);
            return;
        }
        if (msgDragging) {
            msgDragging = false;
            boolean longPress = System.currentTimeMillis() - pressMs > LONG_PRESS_MS;
            if (Math.abs(py - pressStartY) < 6 && Math.abs(px - pressStartX) < 6) {
                if (selectionMode) {
                    if (tapAny != null) {
                        toggleSelection(tapAny);
                    }
                    tapAny = null;
                    tapCandidate = null;
                    tapAvatar = null;
                    return;
                }
                if (!longPress) {
                    Message rt = hitReplyTarget(px, py);
                    if (rt != null) {
                        scrollToMessage(rt);
                        tapAny = null;
                        tapCandidate = null;
                        tapAvatar = null;
                        return;
                    }
                }
                if (!longPress && tapAny != null
                        && hitForwardCard(tapAny, px, py)) {
                    Message fw = tapAny;
                    tapAny = null;
                    tapCandidate = null;
                    tapAvatar = null;
                    openForward(fw);
                    return;
                }
                if (longPress && tapAvatar != null) {
                    mentionFromAvatar(tapAvatar);
                    tapAvatar = null;
                    tapAny = null;
                    tapCandidate = null;
                    return;
                }
                if (longPress && tapAny != null
                        && (tapAny.state == Message.ST_NORMAL
                            || tapAny.state == Message.ST_FAILED)) {
                    openMessageMenu(tapAny);
                    tapAny = null;
                    tapCandidate = null;
                    return;
                }
                if (tapAny != null && tapAny.state == Message.ST_NORMAL) {
                    if (hasMediaParts(tapAny)) {
                        int pi = mediaPartIndexAt(tapAny, py);
                        if (pi < 0) {
                            tapAny = null;
                            tapCandidate = null;
                            return;
                        }
                        Message.MediaPart part = (Message.MediaPart) tapAny.mediaParts.elementAt(pi);
                        if (part.state == 1) {
                            tapAny = null;
                            tapCandidate = null;
                            return;
                        }
                        if (part.state != 2 || part.image == null) {
                            part.state = 0;
                            loadMediaPart(tapAny, pi);
                            tapAny = null;
                            tapCandidate = null;
                            return;
                        }
                        String partUrl = part.url;
                        Image partImg = (Image) part.image;
                        tapAny = null;
                        tapCandidate = null;
                        openViewer(partUrl, partImg);
                        return;
                    }
                    if (tapAny.media == Message.MEDIA_IMAGE && tapAny.imgState != 2) {
                        loadImage(tapAny);
                        tapAny = null;
                        return;
                    }
                    if (tapAny.media == Message.MEDIA_VIDEO || tapAny.media == Message.MEDIA_AUDIO) {
                        Message media = tapAny;
                        tapAny = null;
                        tapCandidate = null;
                        tapAvatar = null;
                        openMediaPlayer(media);
                        return;
                    }
                    if (tapAny.media == Message.MEDIA_FILE) {
                        openExternal(tapAny.mediaUrl);
                        tapAny = null;
                        return;
                    }
                    if (tapAny.media == Message.MEDIA_VOICE) {
                        Message vm = tapAny;
                        tapAny = null;
                        tapCandidate = null;
                        tapAvatar = null;
                        onVoiceTap(vm);
                        return;
                    }
                    if (tapAny.media == Message.MEDIA_IMAGE
                            && tapAny.imgState == 2 && tapAny.img != null) {
                        Message img = tapAny;
                        tapAny = null;
                        tapCandidate = null;
                        openViewer(img);
                        return;
                    }
                }
            }
            if (Math.abs(py - pressStartY) >= 6 && atTop()) {
                scheduleOlderCheck();
            }
            tapAny = null;
            tapCandidate = null;
            tapAvatar = null;
            return;
        }
        super.pointerReleased(px, py);
    }

    /** 长按任意消息:按消息类型与可用性组装通用菜单。 */
    private void openMessageMenu(Message m) {
        if (m == null) {
            return;
        }
        selMsg = m;
        Vector labels = new Vector();
        Vector actions = new Vector();
        boolean hasId = m.id != null && m.id.length() > 0;
        if (m.state == Message.ST_FAILED) {
            if (m.media == Message.MEDIA_TEXT
                    && m.localId != null && m.localId.length() > 0) {
                addMenuItem(labels, actions, "重新发送", MA_RESEND);
            }
        } else if (m.state == Message.ST_NORMAL) {
            addMenuItem(labels, actions, "多选", MA_MULTI);
            if (hasId) {
                addMenuItem(labels, actions, "引用", MA_QUOTE);
            }
            if (m.media == Message.MEDIA_IMAGE && canSaveMedia(m)) {
                addMenuItem(labels, actions, "保存图片到手机", MA_SAVE);
            } else if (m.media == Message.MEDIA_FILE) {
                if (canSaveMedia(m)) {
                    addMenuItem(labels, actions, "保存文件到手机", MA_SAVE);
                }
                if (m.mediaUrl != null && m.mediaUrl.length() > 0) {
                    addMenuItem(labels, actions, "用系统打开", MA_OPEN);
                }
            }
            addMenuItem(labels, actions, "收藏", MA_FAV);
            if (session.isGroup(friend) && hasId) {
                addMenuItem(labels, actions, "设为精华", MA_ESSENCE);
            }
            if (m.me && hasId) {
                addMenuItem(labels, actions, "撤回该消息", MA_RECALL);
            }
        }
        addMenuItem(labels, actions, "取消", MA_NONE);
        menuActions = new int[actions.size()];
        String[] labs = new String[labels.size()];
        for (int i = 0; i < labels.size(); i++) {
            labs[i] = (String) labels.elementAt(i);
            menuActions[i] = ((Integer) actions.elementAt(i)).intValue();
        }
        openMenu(labs);
    }

    private static void addMenuItem(Vector labels, Vector actions, String label, int action) {
        labels.addElement(label);
        actions.addElement(new Integer(action));
    }

    private static boolean canSaveMedia(Message m) {
        String u = m.mediaUrl;
        return u != null && u.length() > 0
                && !u.startsWith("demo") && !u.startsWith("local");
    }

    /** 下载原始字节并写入手机存储 */
    private void saveMedia(final Message m) {
        if (hasMediaParts(m)) {
            saveMessageParts(m);
            return;
        }
        if (m.mediaUrl == null || m.mediaUrl.length() == 0
                || m.mediaUrl.startsWith("demo") || m.mediaUrl.startsWith("local")) {
            ui.alert("该内容无法保存(本地/演示数据)");
            return;
        }
        ui.alert("正在下载,请稍候...");
        final String url = m.mediaUrl;
        ImageLoader.loadRaw(url, new ImageLoader.RawListener() {
            public void bytesLoaded(String u, final byte[] data) {
                if (data == null) {
                    postToUi(new Runnable() {
                        public void run() {
                            ui.alert("下载失败,无法保存");
                        }
                    });
                    return;
                }
                String lower = url.toLowerCase();
                String ext = "jpg";
                if (lower.indexOf(".png") >= 0) {
                    ext = "png";
                } else if (lower.indexOf(".gif") >= 0) {
                    ext = "gif";
                } else if (lower.indexOf(".mp4") >= 0) {
                    ext = "mp4";
                } else if (lower.indexOf(".3gp") >= 0) {
                    ext = "3gp";
                }
                saveBytesAsync(data, ext, new FileSaveDone() {
                    public void saved(String path) {
                        if (path == null) {
                            ui.alert("保存失败:没有存储权限或磁盘已满");
                        } else {
                            ui.alert("已保存:\n" + path);
                        }
                    }
                });
            }
        });
    }

    /** 用系统播放器/浏览器打开链接 */
    private void openExternal(String url) {
        if (url == null || url.length() == 0) {
            ui.alert("该媒体没有可用链接");
            return;
        }
        try {
            ui.getMidlet().platformRequest(url);
        } catch (Throwable e) {
            ui.alert("无法打开链接:\n" + url);
        }
    }

    protected void menuSelected(int index, String label) {
        int act = MA_NONE;
        if (menuActions != null && index >= 0 && index < menuActions.length) {
            act = menuActions[index];
        }
        Message m = selMsg;
        if (act == MA_RECALL && m != null) {
            session.sendRecall(friend, m.id);
            // 等 delete_msg 回执成功后再标已撤回;失败保持原气泡。
        } else if (act == MA_SAVE && m != null) {
            saveMedia(m);
        } else if (act == MA_OPEN && m != null) {
            openExternal(m.mediaUrl);
        } else if (act == MA_RESEND && m != null) {
            resend(m);
        } else if (act == MA_QUOTE && m != null) {
            beginReply(m);
        } else if (act == MA_MULTI && m != null) {
            enterSelection(m);
        } else if (act == MA_FAV && m != null) {
            session.createCollection(collectRawData(m), collectBrief(m));
        } else if (act == MA_ESSENCE && m != null) {
            session.setEssenceMsg(m.id);
        }
        selMsg = null;
        menuActions = null;
        repaint();
    }
}
