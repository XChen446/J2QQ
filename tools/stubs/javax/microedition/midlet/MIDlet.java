package javax.microedition.midlet;

/** MIDP 桩:仅用于在无 J2ME SDK 的机器上用 javac 做语法校验 */
public abstract class MIDlet {
    protected MIDlet() {
    }

    protected abstract void startApp();

    protected abstract void pauseApp();

    protected abstract void destroyApp(boolean unconditional);

    public final void notifyDestroyed() {
    }

    public final String getAppProperty(String key) {
        return null;
    }

    public boolean platformRequest(String URL) throws java.io.IOException {
        return false;
    }
}
