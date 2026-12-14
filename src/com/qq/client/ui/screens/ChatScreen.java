package com.qq.client.ui.screens;

import java.util.Calendar;
import java.util.Date;
import java.util.Vector;

import javax.microedition.lcdui.Graphics;
import javax.microedition.lcdui.Image;

import com.qq.client.Friend;
import com.qq.client.Session;
import com.qq.client.net.FileUtil;
import com.qq.client.net.ImageLoader;
import com.qq.client.net.Protocol;
import com.qq.client.ui.AvatarView;
import com.qq.client.ui.Button;
import com.qq.client.ui.Field;
import com.qq.client.ui.Screen;
import com.qq.client.ui.UI;
import com.qq.client.ui.UIManager;

/**
 * 聊天界面 v2:
 * - 左右气泡 + 头像 + 消息时间戳(气泡右下角 HH:mm)
 * - 撤回显示("你/对方撤回了一条消息")
 * - 系统行(戳一戳等,居中灰字)
 * - 表情面板、触屏拖动翻页
 * - 点按自己的气泡弹出菜单:撤回该消息(桥接模式,发送时带本地ID)
 */
public class ChatScreen extends Screen {

    public static class Msg {
        public String text;
        public boolean me;
        public long time;   // 秒级时间戳,0=无
        public String id;   // 消息ID(撤回匹配用),null=无
        public int state;   // 0 正常 / 1 已撤回 / 2 系统行 / 3 发送中 / 4 发送失败
        public int media;   // 0 文本 / 1 图片 / 2 语音视频等(点击用系统打开)
        public String mediaUrl;
        public int imgState; // 0 未加载 / 1 加载中 / 2 已加载 / 3 失败
        public int imgW;
        public int imgH;
        public Image img;   // 已下载并缩放后的图片
        public String failWhy; // state==4 时的失败原因

        public Msg(String text, boolean me) {
            this.text = text;
            this.me = me;
        }
    }

    private static final String[] EMO = {
        ":)", ":(", ":D", ";)", ":P", ":o", ">-<", "T_T", "[微笑]", "[大笑]", "[汗]", "[亲亲]"
    };

    private final String friend;
    private final Vector msgs = new Vector();      // Msg
    private final Vector msgLines = new Vector();  // 每条消息对应 Vector(String) 换行结果
    private final Field input = new Field("");
    private final Button btnSend = new Button("发送");
    private final Button btnEmoji = new Button("表情");
    private final Button btnAttach = new Button("+");

    /** 表情面板对应的 QQ 原生表情 ID */
    private static final int[] FACE_IDS = { 14, 1, 13, 12, 20, 15, 19, 9, 14, 13, 18, 53 };

    private boolean emojiOpen = false;
    private int scrollPx = 0;      // 0 = 底部
    private boolean atBottom = true;
    private int totalH = 0;
    private int msgAreaY = UI.TITLE_H + 2;
    private int msgAreaH = 0;
    private int inputY = 0;

    private boolean msgDragging = false;
    private int msgLastY = 0;
    private int pressStartY = 0;
    private Msg tapCandidate = null;
    private Msg tapAny = null;
    private Msg selMsg = null;
    private Msg saveMsg = null;
    private long pressMs = 0;
    private int menuMode = 0;

    public ChatScreen(String friend) {
        this.friend = friend;
    }

    public String getFriend() {
        return friend;
    }

    /** 最后一条消息预览(会话列表用) */
    public String getLastPreview() {
        for (int i = msgs.size() - 1; i >= 0; i--) {
            Msg m = (Msg) msgs.elementAt(i);
            if (m.text != null && m.text.length() > 0) {
                return m.text;
            }
        }
        return "";
    }

    /** 最后一条消息时间(秒),无则 0 */
    public long getLastTime() {
        for (int i = msgs.size() - 1; i >= 0; i--) {
            Msg m = (Msg) msgs.elementAt(i);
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
        title = "与 " + friend + " 聊天";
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
        input.x = 82; input.y = inputY + 3; input.width = w - 82 - 58; input.height = 34;
        btnSend.x = w - 54; btnSend.y = inputY + 3; btnSend.width = 50; btnSend.height = 34;
        btnEmoji.action = new Runnable() {
            public void run() {
                emojiOpen = !emojiOpen;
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
        add(btnEmoji);
        add(btnAttach);
        add(input);
        add(btnSend);
        setFocus(input);
    }

    /** 打开相册选择图片并发送 */
    private void openPicker() {
        if (session.qq <= 0) {
            ui.alert("私服/演示模式暂不支持发送图片\n请用桥接模式登录");
            return;
        }
        ui.push(new PickerScreen(new PickerScreen.Callback() {
            public void onPicked(byte[] data, String name) {
                sendPickedImage(data, name);
            }
        }));
    }

    private void sendPickedImage(byte[] data, String name) {
        if (!session.sendImage(friend, data, name)) {
            ui.alert("图片过大(上限 900KB)或读取失败");
            return;
        }
        addLocalImage(data);
    }

    /** 本地回显自己发出的图片 */
    private void addLocalImage(byte[] data) {
        Msg m = new Msg("图片", false);
        m.time = System.currentTimeMillis() / 1000;
        m.media = 1;
        m.mediaUrl = "local";
        try {
            Image src = Image.createImage(data, 0, data.length);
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
        } catch (Exception e) {
            m.imgState = 3;
        }
        msgs.addElement(m);
        Vector wl = new Vector();
        wl.addElement("图片");
        msgLines.addElement(wl);
        appendDone(m, wl, false, friend);
    }

    /** 点表情面板:桥接模式发送 QQ 原生表情,否则插入文本 */
    private void sendEmoji(int i) {
        emojiOpen = false;
        if (session.qq > 0) {
            session.sendFace(friend, FACE_IDS[i]);
            addMessageEx(session.user, EMO[i], false, System.currentTimeMillis() / 1000, null);
        } else {
            input.insert(EMO[i]);
        }
        repaint();
    }

    public void onShow() {
        Friend f = session.getFriend(friend);
        if (f != null) {
            f.unread = 0;
        }
        repaint();
    }

    public void onEvent(int evt, Object data) {
        if (evt == Session.EVT_PRES) {
            Object[] o = (Object[]) data;
            if (friend.equals(o[0])) {
                repaint();
            }
        }
    }

    // ---------------- 消息追加 ----------------

    /** 追加一条消息(兼容旧调用) */
    public void addMessage(String from, String text, boolean incoming) {
        addMessageEx(from, text, incoming, 0L, null);
    }

    /** 追加一条消息(带时间戳与消息ID) */
    public void addMessageEx(String from, String text, boolean incoming, long time, String id) {
        // 注意:Msg 的第二个参数是"是否我自己发的",所以要取反
        Msg m = new Msg(text, !incoming);
        m.time = time;
        m.id = id;
        parseMedia(m);
        msgs.addElement(m);
        Vector wl = new Vector();
        UI.wrap(m.text, UI.F_MED, maxBubbleW(), wl);
        msgLines.addElement(wl);
        appendDone(m, wl, incoming, from);
    }

    /** 把指定 localId 的气泡标为发送失败 */
    public void markSendFailed(String localId, String why) {
        if (localId == null || localId.length() == 0) {
            return;
        }
        for (int i = msgs.size() - 1; i >= 0; i--) {
            Msg m = (Msg) msgs.elementAt(i);
            if (localId.equals(m.id) && m.state == 3) {
                m.state = 4;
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
            Msg m = (Msg) msgs.elementAt(i);
            if (m.state == 3) {
                m.state = 4;
                m.failWhy = "连接已断开";
                changed = true;
            }
        }
        if (changed && ui != null) {
            ui.repaint();
        }
    }

    /** 重发一条失败的消息 */
    private void resend(Msg m) {
        if (m == null || m.text == null || m.text.length() == 0) {
            return;
        }
        String localId = "L" + System.currentTimeMillis();
        session.sendMsg(friend, m.text, localId);
        m.id = localId;
        m.state = 3;
        m.failWhy = null;
        repaint();
    }

    /** 解析 [img]/[voice]/[video] 等媒体标记(允许出现在文本任意位置,兼容群聊前缀) */
    private void parseMedia(Msg m) {
        if (m.text == null) {
            return;
        }
        String t = m.text;
        int pi = t.indexOf("[img]");
        int pv = t.indexOf("[voice]");
        int pd = t.indexOf("[video]");
        int pos = -1;
        String key = null;
        if (pi >= 0) {
            pos = pi;
            key = "[img]";
        }
        if (pv >= 0 && (pos < 0 || pv < pos)) {
            pos = pv;
            key = "[voice]";
        }
        if (pd >= 0 && (pos < 0 || pd < pos)) {
            pos = pd;
            key = "[video]";
        }
        if (pos < 0 || key == null) {
            return;
        }
        String prefix = t.substring(0, pos).trim();
        String url = t.substring(pos + key.length()).trim();
        int sp = url.indexOf(' ');
        if (sp > 0) {
            url = url.substring(0, sp);
        }
        if (url.length() == 0) {
            return;
        }
        m.mediaUrl = url;
        if ("[img]".equals(key)) {
            m.media = 1;
            m.text = withPrefix(prefix, "图片");
            if (url.startsWith("demo")) {
                // 演示模式:本地生成一张示意图片
                m.imgW = 120;
                m.imgH = 80;
                m.imgState = 2;
            }
        } else if ("[voice]".equals(key)) {
            m.media = 2;
            m.text = withPrefix(prefix, "语音 · 点击用系统打开");
        } else {
            m.media = 2;
            m.text = withPrefix(prefix, "视频 · 点击用系统播放");
        }
    }

    private static String withPrefix(String prefix, String body) {
        return prefix.length() == 0 ? body : prefix + " " + body;
    }

    /** 追加系统行(戳一戳等) */
    public void addSystemLine(String text) {
        Msg m = new Msg(text, false);
        m.state = 2;
        msgs.addElement(m);
        Vector wl = new Vector();
        wl.addElement("");
        msgLines.addElement(wl);
        appendDone(m, wl, true, friend);
    }

    private void appendDone(Msg m, Vector wl, boolean incoming, String from) {
        int delta = msgHeight(m, wl) + 8;
        if (atBottom) {
            scrollPx = 0;
        } else {
            scrollPx += delta; // 保持视口锚定
        }
        totalH += delta;
        if (incoming && ui != null && ui.getCurrent() != this) {
            Friend f = session.getFriend(from);
            if (f != null) {
                f.unread++;
            }
        }
        if (ui != null) {
            ui.repaint();
        }
    }

    /** QQ 侧撤回:按消息ID标记"已撤回" */
    public void markRecalled(String id) {
        if (id == null) {
            return;
        }
        for (int i = msgs.size() - 1; i >= 0; i--) {
            Msg m = (Msg) msgs.elementAt(i);
            if (id.equals(m.id)) {
                m.state = 1;
                if (ui != null) {
                    ui.repaint();
                }
                return;
            }
        }
    }

    private int msgHeight(Msg m, Vector wl) {
        if (m.state == 1 || m.state == 2) {
            return UI.F_SMALL.getHeight() + 8;
        }
        int h;
        if (m.media == 1 && m.imgState == 2 && m.imgH > 0) {
            h = m.imgH + 12;
        } else if (m.media == 1) {
            h = 74;
        } else {
            h = wl.size() * (UI.F_MED.getHeight() + 2) + 8;
        }
        if (m.time > 0 || m.state == 3 || m.state == 4) {
            h += UI.F_SMALL.getHeight() + 1;
        }
        return h;
    }

    private int maxBubbleW() {
        return w - 42;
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
        String text = input.trimValue();
        if (text.length() == 0) {
            return;
        }
        input.clear();
        String localId = "L" + System.currentTimeMillis();
        session.sendMsg(friend, text, localId);
        addMessageEx(session.user == null ? "我" : session.user, text, false,
                System.currentTimeMillis() / 1000, localId);
        // 标为"发送中":网关回 SENDFAIL 或断线时再转成失败态
        if (msgs.size() > 0) {
            Msg last = (Msg) msgs.elementAt(msgs.size() - 1);
            if (localId.equals(last.id)) {
                last.state = 3;
            }
        }
        emojiOpen = false;
        repaint();
    }

    // ---------------- 绘制 ----------------

    public void paint(Graphics g) {
        UI.drawHeader(g, w, friend, ui.canGoBack(), subText());
        paintMessages(g);
        g.setColor(UI.C_LINE);
        g.drawLine(0, inputY, w, inputY);
        g.setColor(UI.C_CARD);
        g.fillRect(0, inputY + 1, w, h - inputY - 1);
        btnEmoji.paint(g);
        btnAttach.paint(g);
        input.paint(g);
        btnSend.paint(g);
        if (emojiOpen) {
            paintEmoji(g);
        }
    }

    private String subText() {
        Friend f = session.getFriend(friend);
        if (f != null && f.kind == 1) {
            return "群聊";
        }
        int st = f == null ? Protocol.ST_OFFLINE : f.status;
        return Protocol.statusName(st);
    }

    private void paintMessages(Graphics g) {
        g.clipRect(0, msgAreaY, w, msgAreaH);
        int y = msgAreaY + msgAreaH - 4 - totalH + scrollPx;
        for (int i = 0; i < msgs.size(); i++) {
            Msg m = (Msg) msgs.elementAt(i);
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

    private void paintBubble(Graphics g, Msg m, Vector wl, int y) {
        // 系统行 / 已撤回:居中灰字
        if (m.state == 2 || m.state == 1) {
            g.setFont(UI.F_SMALL);
            g.setColor(UI.C_DIM);
            String t = m.state == 2 ? m.text : (m.me ? "你撤回了一条消息" : "对方撤回了一条消息");
            g.drawString(t, w / 2, y + 4, Graphics.TOP | Graphics.HCENTER);
            return;
        }
        int lh = UI.F_MED.getHeight() + 2;
        int bw;
        int bh;
        if (m.media == 1 && m.imgState == 2 && m.imgW > 0) {
            bw = m.imgW + 12;
            bh = m.imgH + 12;
        } else if (m.media == 1) {
            bw = Math.min(132, maxBubbleW());
            bh = 74;
        } else {
            int maxLineW = 0;
            for (int i = 0; i < wl.size(); i++) {
                maxLineW = Math.max(maxLineW, UI.F_MED.stringWidth((String) wl.elementAt(i)));
            }
            bw = Math.min(maxLineW + 16, maxBubbleW());
            bh = wl.size() * lh + 8;
        }
        int bx;
        if (m.me) {
            bx = w - 8 - bw;
            g.setColor(UI.C_BUBBLE_ME);
            g.fillRoundRect(bx, y, bw, bh, 8, 8);
            // 发送失败:红色描边,一眼能看出来
            g.setColor(m.state == 4 ? UI.C_ERR : UI.C_BUBBLE_ME_BD);
            g.drawRoundRect(bx, y, bw - 1, bh - 1, 8, 8);
        } else {
            Friend f = session.getFriend(friend);
            int ac = f == null ? UI.C_ACCENT
                    : (f.kind == 1 ? UI.C_QQ : UI.statusColor(f.status));
            AvatarView.draw(g, 4, y + 2, 18, ac, friend, f == null ? 0 : f.qq);
            bx = 26;
            g.setColor(UI.C_BUBBLE_OTHER);
            g.fillRoundRect(bx, y, bw, bh, 8, 8);
            g.setColor(UI.C_BUBBLE_OTHER_BD);
            g.drawRoundRect(bx, y, bw - 1, bh - 1, 8, 8);
        }
        if (m.media == 1) {
            if (m.imgState == 2 && m.imgW > 0) {
                if (m.mediaUrl != null && m.mediaUrl.startsWith("demo")) {
                    paintDemoImage(g, bx + 6, y + 6, m.imgW, m.imgH);
                } else if (m.img != null) {
                    g.drawImage(m.img, bx + 6, y + 6, Graphics.TOP | Graphics.LEFT);
                }
            } else {
                g.setFont(UI.F_SMALL);
                g.setColor(UI.C_DIM);
                String t = m.imgState == 3 ? "加载失败,点击重试"
                        : (m.imgState == 1 ? "正在加载..." : "图片 · 点击加载");
                g.drawString(t, bx + bw / 2, y + bh / 2 - UI.F_SMALL.getHeight() / 2,
                        Graphics.TOP | Graphics.HCENTER);
            }
        } else if (m.media == 2) {
            g.setFont(UI.F_SMALL);
            g.setColor(UI.C_TEXT);
            g.drawString(UI.cut(m.text, 18), bx + bw / 2,
                    y + (bh - UI.F_SMALL.getHeight()) / 2, Graphics.TOP | Graphics.HCENTER);
        } else {
            g.setFont(UI.F_MED);
            g.setColor(UI.C_TEXT);
            for (int i = 0; i < wl.size(); i++) {
                g.drawString((String) wl.elementAt(i), bx + 8, y + 4 + i * lh,
                        Graphics.TOP | Graphics.LEFT);
            }
        }
        // 时间戳 / 发送状态
        if (m.state == 3) {
            g.setFont(UI.F_SMALL);
            g.setColor(UI.C_WARN);
            g.drawString("发送中...", bx + bw - 6, y + bh + 1, Graphics.TOP | Graphics.RIGHT);
        } else if (m.state == 4) {
            g.setFont(UI.F_SMALL);
            g.setColor(UI.C_ERR);
            g.drawString("发送失败 · 点击重发", bx + bw - 6, y + bh + 1, Graphics.TOP | Graphics.RIGHT);
        } else if (m.time > 0) {
            g.setFont(UI.F_SMALL);
            g.setColor(UI.C_DIM);
            g.drawString(fmtTime(m.time), bx + bw - 6, y + bh + 1, Graphics.TOP | Graphics.RIGHT);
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

    private void paintEmoji(Graphics g) {
        int cols = 6, rows = 2;
        int kw = w / cols;
        int kh = 26;
        int panelY = inputY - rows * kh - 4;
        g.setColor(0xFFFFFF);
        g.fillRoundRect(4, panelY, w - 8, rows * kh + 4, 10, 10);
        g.setColor(UI.C_CARD_BD);
        g.drawRoundRect(4, panelY, w - 9, rows * kh + 3, 10, 10);
        g.setFont(UI.F_SMALL);
        for (int i = 0; i < EMO.length && i < rows * cols; i++) {
            int r = i / cols, c = i % cols;
            g.setColor(UI.C_TEXT);
            g.drawString(EMO[i], c * kw + kw / 2,
                    panelY + 2 + r * kh + (kh - UI.F_SMALL.getHeight()) / 2,
                    Graphics.TOP | Graphics.HCENTER);
        }
    }

    // ---------------- 触屏与菜单 ----------------

    private Msg hitMsg(int px, int py) {
        int y = msgAreaY + msgAreaH - 4 - totalH + scrollPx;
        for (int i = 0; i < msgs.size(); i++) {
            Msg m = (Msg) msgs.elementAt(i);
            Vector wl = (Vector) msgLines.elementAt(i);
            int mh = msgHeight(m, wl);
            if (py >= y && py < y + mh) {
                // 自己发出的、带消息ID的气泡:整块都可点(可撤回 / 可重发)
                if (m.me && (m.state == 0 || m.state == 4)
                        && m.id != null && m.id.length() > 0) {
                    return m;
                }
                return null;
            }
            y += mh + 8;
        }
        return null;
    }

    /** 点按到任意一条消息(用于图片/语音等媒体交互) */
    private Msg hitAny(int px, int py) {
        int y = msgAreaY + msgAreaH - 4 - totalH + scrollPx;
        for (int i = 0; i < msgs.size(); i++) {
            Msg m = (Msg) msgs.elementAt(i);
            Vector wl = (Vector) msgLines.elementAt(i);
            int mh = msgHeight(m, wl);
            if (py >= y && py < y + mh) {
                return m;
            }
            y += mh + 8;
        }
        return null;
    }

    /** 下载并缩放图片,完成后刷新消息高度 */
    private void loadImage(final Msg m) {
        if (m.media != 1 || m.imgState == 1 || m.imgState == 2) {
            return;
        }
        if (m.mediaUrl == null || m.mediaUrl.startsWith("demo")) {
            return;
        }
        m.imgState = 1;
        repaint();
        ImageLoader.load(m.mediaUrl, new ImageLoader.Listener() {
            public void imageLoaded(String url, Image img) {
                if (img == null) {
                    m.imgState = 3;
                } else {
                    int iw = img.getWidth();
                    int ih = img.getHeight();
                    if (iw <= 0 || ih <= 0) {
                        m.imgState = 3;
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
        });
    }

    /** 最近邻缩放(MIDP 无 drawImage 缩放,用 getRGB/createRGBImage 实现) */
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
        } catch (Exception e) {
            return src;
        }
    }

    /** 图片加载后高度变化,重算总高度 */
    private void recalcTotals() {
        totalH = 0;
        for (int i = 0; i < msgs.size(); i++) {
            totalH += msgHeight((Msg) msgs.elementAt(i), (Vector) msgLines.elementAt(i)) + 8;
        }
        clampScroll();
    }

    public void pointerPressed(int px, int py) {
        // 弹出菜单优先:否则菜单弹在消息区上会被下面的拖动逻辑吞掉
        if (hasPopup()) {
            super.pointerPressed(px, py);
            return;
        }
        // 标题栏:左侧返回,其余区域打开对方资料
        if (py < UI.TITLE_H) {
            if (px < 30) {
                ui.back();
            } else {
                ui.push(new ProfileScreen(friend));
            }
            return;
        }
        if (emojiOpen) {
            int cols = 6, rows = 2, kh = 26;
            int panelY = inputY - rows * kh - 4;
            if (py >= panelY && py < inputY) {
                int c = Math.min(cols - 1, Math.max(0, px * cols / w));
                int r = Math.min(rows - 1, Math.max(0, (py - panelY - 2) / kh));
                int i = r * cols + c;
                if (i >= 0 && i < EMO.length) {
                    sendEmoji(i);
                    return;
                }
                emojiOpen = false;
                repaint();
                return;
            }
        }
        if (py >= msgAreaY && py < inputY) {
            msgDragging = true;
            msgLastY = py;
            pressStartY = py;
            pressMs = System.currentTimeMillis();
            tapCandidate = hitMsg(px, py);
            tapAny = hitAny(px, py);
            return;
        }
        msgDragging = false;
        super.pointerPressed(px, py);
    }

    public void pointerDragged(int px, int py) {
        if (hasPopup()) {
            super.pointerDragged(px, py);
            return;
        }
        if (msgDragging) {
            // 内容跟手:向上拖动 -> 内容上移(看清后面/更新的消息);向下拖动 -> 看更早的消息
            scrollPx += py - msgLastY;
            msgLastY = py;
            clampScroll();
            repaint();
            return;
        }
        super.pointerDragged(px, py);
    }

    public void pointerReleased(int px, int py) {
        if (hasPopup()) {
            super.pointerReleased(px, py);
            return;
        }
        if (msgDragging) {
            msgDragging = false;
            boolean longPress = System.currentTimeMillis() - pressMs > 500;
            if (Math.abs(py - pressStartY) < 6) {
                // 长按已加载的图片/视频:弹出保存菜单
                if (longPress && tapAny != null && tapAny.state == 0
                        && ((tapAny.media == 1 && tapAny.imgState == 2) || tapAny.media == 2)) {
                    openMediaMenu(tapAny);
                    tapAny = null;
                    tapCandidate = null;
                    return;
                }
                // 媒体消息:点按加载图片 / 调起系统播放
                if (tapAny != null && tapAny.state == 0) {
                    if (tapAny.media == 1 && tapAny.imgState != 2) {
                        loadImage(tapAny);
                        tapAny = null;
                        return;
                    }
                    if (tapAny.media == 2 && !longPress) {
                        openExternal(tapAny.mediaUrl);
                        tapAny = null;
                        return;
                    }
                }
                // 自己的文字气泡:失败的可重发,正常的可撤回
                if (tapCandidate != null) {
                    selMsg = tapCandidate;
                    tapCandidate = null;
                    if (selMsg.state == 4) {
                        menuMode = 5;
                        openMenu(new String[] { "重新发送", "取消" });
                    } else {
                        menuMode = 0;
                        openMenu(new String[] { "撤回该消息", "取消" });
                    }
                }
            }
            tapAny = null;
            tapCandidate = null;
            return;
        }
        super.pointerReleased(px, py);
    }

    /** 长按媒体:保存到手机 / 系统打开 */
    private void openMediaMenu(Msg m) {
        saveMsg = m;
        if (m.media == 1) {
            menuMode = 3;
            openMenu(new String[] { "保存图片到手机", "取消" });
        } else {
            menuMode = 4;
            openMenu(new String[] { "保存文件到手机", "用系统打开", "取消" });
        }
    }

    /** 下载原始字节并写入手机存储 */
    private void saveMedia(final Msg m) {
        if (m.mediaUrl == null || m.mediaUrl.length() == 0 || m.mediaUrl.startsWith("demo")
                || m.mediaUrl.startsWith("local")) {
            ui.alert("该内容无法保存(本地/演示数据)");
            return;
        }
        ui.alert("正在下载,请稍候...");
        final String url = m.mediaUrl;
        ImageLoader.loadRaw(url, new ImageLoader.RawListener() {
            public void bytesLoaded(String u, byte[] data) {
                if (data == null) {
                    ui.alert("下载失败,无法保存");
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
                String saved = FileUtil.saveImage(data, ext);
                if (saved == null) {
                    ui.alert("保存失败:没有存储权限或磁盘已满");
                } else {
                    ui.alert("已保存:\n" + saved);
                }
            }
        });
    }

    /** 用系统播放器/浏览器打开链接(语音、视频) */
    private void openExternal(String url) {
        if (url == null || url.length() == 0) {
            ui.alert("该媒体没有可用链接");
            return;
        }
        try {
            ui.getMidlet().platformRequest(url);
        } catch (Exception e) {
            ui.alert("无法打开链接:\n" + url);
        }
    }

    protected void menuSelected(int index, String label) {
        if (menuMode == 5) {
            if (index == 0 && selMsg != null) {
                resend(selMsg);
            }
            selMsg = null;
            repaint();
            return;
        }
        if (menuMode == 0 && index == 0 && selMsg != null) {
            session.sendRecall(selMsg.id);
            selMsg.state = 1;
            selMsg = null;
            repaint();
            return;
        }
        if (menuMode == 3) {
            if (index == 0 && saveMsg != null) {
                saveMedia(saveMsg);
            }
            saveMsg = null;
            repaint();
            return;
        }
        if (menuMode == 4) {
            if (index == 0 && saveMsg != null) {
                saveMedia(saveMsg);
            } else if (index == 1 && saveMsg != null) {
                openExternal(saveMsg.mediaUrl);
            }
            saveMsg = null;
            repaint();
        }
    }
}
