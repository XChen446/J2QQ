package javax.microedition.media;

/** JSR-135 桩:Player(只列客户端用到的签名) */
public interface Player extends Controllable {
    int CLOSED = 0;
    int UNREALIZED = 100;
    int REALIZED = 200;
    int PREFETCHED = 300;
    int STARTED = 400;
    long TIME_UNKNOWN = -1;

    void realize() throws MediaException;

    void start() throws MediaException;

    void close();

    String getContentType();

    int getState();
}
