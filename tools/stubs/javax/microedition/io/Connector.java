package javax.microedition.io;

import java.io.IOException;

/** MIDP 桩 */
public class Connector {
    public static Connection open(String name) throws IOException {
        throw new IOException("stub: no real connection");
    }
}
