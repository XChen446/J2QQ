package com.qq.client.model;

import java.util.Vector;

/** get_qzone_feeds 的一页。 */
public class QzoneFeedPage {
    public Vector feeds = new Vector();
    public boolean hasMore;
    public String nextCursor;
}
