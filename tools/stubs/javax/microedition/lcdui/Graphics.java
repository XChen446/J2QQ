package javax.microedition.lcdui;

/** MIDP 桩 */
public class Graphics {

    public static final int HCENTER = 1;
    public static final int VCENTER = 2;
    public static final int LEFT = 4;
    public static final int RIGHT = 8;
    public static final int TOP = 16;
    public static final int BOTTOM = 32;
    public static final int BASELINE = 64;

    private Font font = Font.getDefaultFont();
    private int color = 0x000000;
    private int clipX = 0, clipY = 0, clipW = 240, clipH = 320;

    public void setColor(int rgb) {
        color = rgb;
    }

    public void setFont(Font f) {
        font = f;
    }

    public Font getFont() {
        return font;
    }

    public void setClip(int x, int y, int w, int h) {
        clipX = x; clipY = y; clipW = w; clipH = h;
    }

    public void clipRect(int x, int y, int w, int h) {
        clipX = x; clipY = y; clipW = w; clipH = h;
    }

    public int getClipX() { return clipX; }
    public int getClipY() { return clipY; }
    public int getClipWidth() { return clipW; }
    public int getClipHeight() { return clipH; }

    public void fillRect(int x, int y, int w, int h) {
    }

    public void drawRect(int x, int y, int w, int h) {
    }

    public void fillRoundRect(int x, int y, int w, int h, int arcW, int arcH) {
    }

    public void drawRoundRect(int x, int y, int w, int h, int arcW, int arcH) {
    }

    public void fillArc(int x, int y, int w, int h, int startAngle, int arcAngle) {
    }

    public void drawArc(int x, int y, int w, int h, int startAngle, int arcAngle) {
    }

    public void fillTriangle(int x1, int y1, int x2, int y2, int x3, int y3) {
    }

    public void drawLine(int x1, int y1, int x2, int y2) {
    }

    public void drawString(String str, int x, int y, int anchor) {
    }

    public void drawImage(Image img, int x, int y, int anchor) {
    }

    public void drawRegion(Image src, int xSrc, int ySrc, int width, int height,
            int transform, int xDest, int yDest, int anchor) {
    }
}
