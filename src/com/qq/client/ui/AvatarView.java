package com.qq.client.ui;

import java.util.Hashtable;
import java.util.Vector;

import javax.microedition.lcdui.Graphics;
import javax.microedition.lcdui.Image;

import com.qq.client.net.ImageLoader;

/**
 * 头像绘制:有 QQ 头像(网络)时显示图片,否则回退为彩色首字头像。
 * 用户头像走 q1.qlogo.cn(HTTP);群头像走 p.qlogo.cn/gh(HTTPS,QQ CDN 约定,
 * OneBot 的群列表/群信息不返回头像字段)。
 * 形状:群聊/群头像圆形,私聊/用户头像方形。网络头像先缩放成 d×d 再缓存。
 */
public final class AvatarView {

    private static final Hashtable scaledCache = new Hashtable();
    private static final Vector scaledOrder = new Vector();
    private static final int MAX_SCALED_CACHE = 96;

    private AvatarView() {
    }

    /** 用户头像(qq>0),方形:用于私聊列表/好友列表/私聊气泡 */
    public static void draw(Graphics g, int x, int y, int d, int fallbackColor, String name, long qq) {
        drawByUrl(g, x, y, d, fallbackColor, name,
                qq > 0 ? ImageLoader.qqAvatar(qq) : null, false);
    }

    /** 用户头像,圆形:用于群聊气泡里的发言人 */
    public static void drawRound(Graphics g, int x, int y, int d, int fallbackColor, String name, long qq) {
        drawByUrl(g, x, y, d, fallbackColor, name,
                qq > 0 ? ImageLoader.qqAvatar(qq) : null, true);
    }

    /** 群头像(groupId>0),圆形:群列表/群聊行/群资料 */
    public static void drawGroup(Graphics g, int x, int y, int d, int fallbackColor, String name, long groupId) {
        drawByUrl(g, x, y, d, fallbackColor, name,
                groupId > 0 ? ImageLoader.groupAvatar(groupId) : null, true);
    }

    private static void drawByUrl(Graphics g, int x, int y, int d, int fallbackColor,
                                  String name, String url, boolean round) {
        if (url != null) {
            String key = url + "#" + d + (round ? "#r" : "#s");
            Image small = (Image) scaledCache.get(key); // 原图淘汰后缩略图仍可用
            if (small != null) {
                g.drawImage(small, x + (d - small.getWidth()) / 2,
                        y + (d - small.getHeight()) / 2, Graphics.TOP | Graphics.LEFT);
                return;
            }
            Image img = ImageLoader.cached(url);
            if (img == null && !ImageLoader.isFailed(url) && !ImageLoader.isLoading(url)) {
                // 不记永久 attempted:原图被缓存淘汰后还会重新下载
                ImageLoader.load(url, null);
            }
            if (img != null) {
                if (small == null) {
                    small = scaleSquare(img, d, round);
                    if (small != null) {
                        if (!scaledCache.containsKey(key)) {
                            scaledOrder.addElement(key);
                        }
                        scaledCache.put(key, small);
                        while (scaledOrder.size() > MAX_SCALED_CACHE) {
                            String victim = (String) scaledOrder.elementAt(0);
                            scaledOrder.removeElementAt(0);
                            scaledCache.remove(victim);
                        }
                    }
                }
                if (small != null) {
                    g.drawImage(small, x + (d - small.getWidth()) / 2,
                            y + (d - small.getHeight()) / 2, Graphics.TOP | Graphics.LEFT);
                    return;
                }
            }
        }
        UI.drawAvatar(g, x, y, d, fallbackColor, name, round);
    }

    /** 中心裁正方形 + 最近邻缩放;round=true 时把圆外像素做成透明 */
    private static Image scaleSquare(Image src, int d, boolean round) {
        int w0 = src.getWidth();
        int h0 = src.getHeight();
        if (w0 <= 0 || h0 <= 0) {
            return null;
        }
        int side = w0 < h0 ? w0 : h0;
        int ox = (w0 - side) / 2;
        int oy = (h0 - side) / 2;
        int[] srcPix = new int[side * side];
        try {
            src.getRGB(srcPix, 0, side, ox, oy, side, side);
        } catch (Throwable t) {
            return null;
        }
        int[] dst = new int[d * d];
        for (int y = 0; y < d; y++) {
            int sy = y * side / d;
            for (int x = 0; x < d; x++) {
                int idx = y * d + x;
                if (round) {
                    int dx = 2 * x + 1 - d;
                    int dy = 2 * y + 1 - d;
                    if (dx * dx + dy * dy > d * d) {
                        dst[idx] = 0;
                        continue;
                    }
                }
                int px = srcPix[sy * side + x * side / d];
                dst[idx] = 0xFF000000 | (px & 0xFFFFFF);
            }
        }
        try {
            return Image.createRGBImage(dst, d, d, true);
        } catch (Throwable t) {
            return null;
        }
    }
}
