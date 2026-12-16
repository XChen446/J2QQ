package com.qq.client.ui;

import java.util.Hashtable;

import javax.microedition.lcdui.Graphics;
import javax.microedition.lcdui.Image;

import com.qq.client.net.ImageLoader;

/**
 * 头像绘制:有 QQ 头像(网络)时显示图片,否则回退为彩色首字头像。
 * 用户头像走 q1.qlogo.cn(HTTP);群头像走 p.qlogo.cn/gh(HTTPS,QQ CDN 约定,
 * OneBot 的群列表/群信息不返回头像字段)。
 * 网络头像先缩放成 d×d 再缓存,避免原始尺寸盖住旁边的文字。
 */
public final class AvatarView {

    private static final Hashtable attempted = new Hashtable();
    private static final Hashtable scaledCache = new Hashtable();

    private AvatarView() {
    }

    /** 用户头像(qq>0) */
    public static void draw(Graphics g, int x, int y, int d, int fallbackColor, String name, long qq) {
        drawByUrl(g, x, y, d, fallbackColor, name, qq > 0 ? ImageLoader.qqAvatar(qq) : null);
    }

    /** 群头像(groupId>0) */
    public static void drawGroup(Graphics g, int x, int y, int d, int fallbackColor, String name, long groupId) {
        drawByUrl(g, x, y, d, fallbackColor, name,
                groupId > 0 ? ImageLoader.groupAvatar(groupId) : null);
    }

    private static void drawByUrl(Graphics g, int x, int y, int d, int fallbackColor,
                                  String name, String url) {
        if (url != null) {
            Image img = ImageLoader.cached(url);
            if (img == null && !ImageLoader.isFailed(url) && !ImageLoader.isLoading(url)
                    && !attempted.containsKey(url)) {
                attempted.put(url, "");
                ImageLoader.load(url, null);
            }
            if (img != null) {
                String key = url + "#" + d;
                Image small = (Image) scaledCache.get(key);
                if (small == null) {
                    small = scaleSquare(img, d);
                    if (small != null) {
                        scaledCache.put(key, small);
                    }
                }
                if (small != null) {
                    g.drawImage(small, x + (d - small.getWidth()) / 2,
                            y + (d - small.getHeight()) / 2, Graphics.TOP | Graphics.LEFT);
                    return;
                }
            }
        }
        UI.drawAvatar(g, x, y, d, fallbackColor, name);
    }

    /** 中心裁正方形 + 最近邻缩放到 d×d(MIDP 无 drawImage 缩放) */
    private static Image scaleSquare(Image src, int d) {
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
                dst[y * d + x] = srcPix[sy * side + x * side / d];
            }
        }
        try {
            return Image.createRGBImage(dst, d, d, true);
        } catch (Throwable t) {
            return null;
        }
    }
}
