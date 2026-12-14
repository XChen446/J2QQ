package javax.microedition.lcdui;

import java.io.IOException;

/** MIDP 桩:Image(仅编译校验) */
public class Image {

    private final int width;
    private final int height;

    private Image(int w, int h) {
        width = w;
        height = h;
    }

    public static Image createImage(int width, int height) {
        return new Image(width, height);
    }

    public static Image createImage(byte[] imageData, int imageOffset, int imageLength) throws IOException {
        return new Image(100, 100);
    }

    public static Image createImage(String name) throws IOException {
        return new Image(48, 48);
    }

    public static Image createRGBImage(int[] rgb, int width, int height, boolean processAlpha) {
        return new Image(width, height);
    }

    public int getWidth() {
        return width;
    }

    public int getHeight() {
        return height;
    }

    public Graphics getGraphics() {
        return new Graphics();
    }

    public void getRGB(int[] rgbData, int offset, int scanlength, int x, int y, int width, int height) {
    }
}
