package javax.microedition.lcdui;

/** MIDP 桩 */
public class TextBox extends Displayable {

    private String text;
    private String title;

    public TextBox(String title, String text, int maxSize, int constraints) {
        this.title = title;
        this.text = text;
    }

    public void setString(String s) {
        text = s;
    }

    public String getString() {
        return text;
    }

    public void setTitle(String s) {
        title = s;
    }

    public void setMaxSize(int maxSize) {
    }

    public void setConstraints(int constraints) {
    }

    public void addCommand(Command cmd) {
    }

    public void setCommandListener(CommandListener l) {
    }
}
