package javax.microedition.lcdui;

/** MIDP 桩:固定度量,只保证编译 */
public class Font {

    public static final int FACE_SYSTEM = 0;
    public static final int FACE_MONOSPACE = 32;
    public static final int FACE_PROPORTIONAL = 64;

    public static final int STYLE_PLAIN = 0;
    public static final int STYLE_BOLD = 1;
    public static final int STYLE_ITALIC = 2;
    public static final int STYLE_UNDERLINED = 4;

    public static final int SIZE_SMALL = 8;
    public static final int SIZE_MEDIUM = 0;
    public static final int SIZE_LARGE = 16;

    private final int size;

    private Font(int size) {
        this.size = size;
    }

    public static Font getDefaultFont() {
        return new Font(SIZE_MEDIUM);
    }

    public static Font getFont(int face, int style, int size) {
        return new Font(size);
    }

    public int getHeight() {
        return size == SIZE_LARGE ? 20 : size == SIZE_SMALL ? 12 : 16;
    }

    public int stringWidth(String str) {
        return str == null ? 0 : str.length() * charWidth('M');
    }

    public int substringWidth(String str, int offset, int len) {
        return str == null ? 0 : len * charWidth('M');
    }

    public int charWidth(char ch) {
        return size == SIZE_LARGE ? 10 : size == SIZE_SMALL ? 6 : 8;
    }
}
