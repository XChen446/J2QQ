package javax.microedition.lcdui;

/** MIDP 桩 */
public abstract class Canvas extends Displayable {

    public static final int UP = 1;
    public static final int LEFT = 2;
    public static final int RIGHT = 5;
    public static final int DOWN = 6;
    public static final int FIRE = 8;
    public static final int GAME_A = 9;
    public static final int GAME_B = 10;
    public static final int GAME_C = 11;
    public static final int GAME_D = 12;

    protected abstract void paint(Graphics g);

    public int getWidth() {
        return 240;
    }

    public int getHeight() {
        return 320;
    }

    public void setFullScreenMode(boolean mode) {
    }

    public final void repaint() {
    }

    public final void serviceRepaints() {
    }

    public int getGameAction(int keyCode) {
        switch (keyCode) {
            case 1: case -1: return UP;
            case 2: case -2: return LEFT;
            case 5: case -5: return RIGHT;
            case 6: case -3: return DOWN;
            case 8: case -4: case 10: return FIRE;
            default: return 0;
        }
    }

    public boolean hasPointerEvents() {
        return true;
    }

    public boolean hasPointerMotionEvents() {
        return true;
    }

    public boolean isDoubleBuffered() {
        return true;
    }

    protected void keyPressed(int keyCode) {
    }

    protected void keyRepeated(int keyCode) {
    }

    protected void pointerPressed(int x, int y) {
    }

    protected void pointerDragged(int x, int y) {
    }

    protected void pointerReleased(int x, int y) {
    }
}
