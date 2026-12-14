package javax.microedition.lcdui;

/** MIDP 桩 */
public class Command {

    public static final int SCREEN = 1;
    public static final int BACK = 2;
    public static final int CANCEL = 3;
    public static final int OK = 4;
    public static final int EXIT = 7;
    public static final int ITEM = 8;

    private final String label;

    public Command(String label, int commandType, int priority) {
        this.label = label;
    }

    public String getLabel() {
        return label;
    }
}
