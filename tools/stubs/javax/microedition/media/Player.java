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

    void prefetch() throws MediaException;

    void start() throws MediaException;

    void stop() throws MediaException;

    void deallocate() throws MediaException;

    void setLoopCount(int count);

    void close();

    String getContentType();

    int getState();

    void addPlayerListener(PlayerListener listener);

    void removePlayerListener(PlayerListener listener);

    long getDuration();

    long getMediaTime();

    long setMediaTime(long now) throws MediaException;
}
