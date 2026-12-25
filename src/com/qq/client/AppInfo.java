package com.qq.client;

/**
 * 应用自报身份。
 *
 * 版本号不在源码里写死:BuildInfo 由构建脚本 tools/make-version.ps1 从仓库
 * 根目录的 VERSION 生成,jar 的 MIDlet-Version 与 jad 也是同一份 VERSION
 * 注入的,所以运行时 getAppProperty("MIDlet-Version") 与 BuildInfo.VERSION
 * 永远相等。
 */
public final class AppInfo {

    /** HTTP 请求与 WS 握手用的 User-Agent;Cloudflare 命名隧道要求请求带 UA。 */
    public static final String USER_AGENT = "J2QQ/" + BuildInfo.VERSION + " (J2ME; CLDC-1.1)";

    private AppInfo() {
    }
}
