package javax.microedition.io;

import java.io.IOException;
import java.io.InputStream;

/** MIDP 桩:HttpConnection(仅编译校验用) */
public interface HttpConnection extends Connection {

    String GET = "GET";
    String POST = "POST";
    String HEAD = "HEAD";

    int HTTP_OK = 200;
    int HTTP_NOT_FOUND = 404;

    void setRequestMethod(String method) throws IOException;

    String getRequestMethod();

    int getResponseCode() throws IOException;

    String getResponseMessage() throws IOException;

    long getLength();

    String getHeaderField(String name) throws IOException;

    void setRequestProperty(String key, String value) throws IOException;

    InputStream openInputStream() throws IOException;
}
