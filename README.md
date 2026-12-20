# J2QQ — 运行在 J2ME 手机上的 OneBot 11 客户端

手机端自己就是 OneBot 11 的**应用端**：一条 WebSocket 直连协议端
（NapCat / Lagrange / go-cqhttp 等），中间没有自建服务器，也没有桥。

```
旧:  J2ME 手机 --私有行协议(5933/5934)--> Java 桥 --OneBot 11--> 协议端
新:  J2ME 手机 --OneBot 11 over WebSocket--> 协议端
```

界面是自绘 Canvas（触屏优先，360×640 一类分辨率最舒服），
代码只用 CLDC 1.1 子集的 `java.lang` / `java.util` 与 `javax.microedition.*`。

---

## 1. 部署前提（这些不在代码里，必须由协议端满足）

| 前提 | 为什么 |
|---|---|
| 上报格式必须是 **array**（`message` 字段是消息段数组） | 客户端只实现了数组解析，不做 CQ 码字符串解析 |
| 打开 **「上报自身消息」** | 否则你在电脑 QQ 上发的消息不会推给手机，只能看到手机自己发的 |
| 协议端要有可达的 **`ws://` 或 `wss://`** 端口 | 可以是独立的 `websocketServers`，也可以在 `httpServers` 上打开 `enableWebsocket` 复用端口 |
| `wss://` 可用 | 客户端**自带 TLS 1.0–1.3**（ECDHE RSA/ECDSA，AES-CBC/GCM，带 SNI，支持会话恢复与 0-RTT）。Cloudflare Tunnel 这类只暴露 https/wss 的入口也能连 |
| **HTTP API 与 WS 在同一 host:port（及路径前缀）** | 读取类动作走 HTTP（登录信息/列表/资料/历史），发送与事件走 WS；协议端默认在同一个监听器上同时开 HTTP 和 WS |

### 三个扩展接口

下面这三个**不在 OneBot 11 标准里**，但它们是本客户端的**前提条件**，不是可选项：

| 接口 | 用途 |
|---|---|
| `get_friends_with_category` | 好友分组 |
| `get_group_msg_history` | 进群聊时回填最近 20 条；到顶继续向上分页（`message_id` + `message_seq` 双游标） |
| `get_friend_msg_history` | 进私聊时回填最近 20 条；到顶继续向上分页（`message_id` + `message_seq` 双游标） |

主流协议端（NapCat / Lagrange / go-cqhttp）都实现了它们，实测 NapCat 三个都通。
**客户端不做兼容兜底**：拿不到就只是没有分组名、没有历史消息，代码里没有降级分支。

> 收藏表情另走可选的 `fetch_custom_face`（NapCat/LLOneBot 系扩展）：返回图片 URL 列表，
> 客户端下载后以 `base64://` 发送（URL 直发依赖协议端 fetch，不可靠）；协议端不支持时面板为空。
>
> 资料页会尝试标准动作 `get_group_member_list` / `get_group_member_info`，以及扩展动作
> `get_group_file_system_info` / `get_profile_like`；扩展字段或动作缺失时对应行/宫格不显示，
> 绝不填 0 或伪造数据。群公告文本取自 `get_group_info.group_memo`，手机号/邮箱/地区等隐私字段不展示。

---

## 2. 构建

需要 JDK 24+ 构建工具（`ClassFixer`/`ClassCheck` 使用 `java.lang.classfile`；本仓库在 JDK 25.0.3 验证）。客户端源码仍以 `-source 8 -target 8` 编译；JDK 8/17/21 不能直接跑完整 `build.bat`。

```bat
check.bat     :: 语法检查 + 全部离线自测（375 项断言；0-RTT 用例需要环境里有 openssl，没有则 SKIP）
build.bat     :: 编译 + 打包 + 校验 + 生成 jad
```

产物：

- `bin\J2QQ.jar`  —— 可直接安装
- `bin\J2QQ.jad`  —— 含 `MIDlet-Permissions`（socket / http / rms / file / RecordControl）

**为什么是这套构建**：构建环境没有 WTK，JDK 25 也已移除 `-bootclasspath`。
所以路线是 `javac -source 8 -target 8` + `tools/stubs` 里的 MIDP 桩库。
两点关键：

1. `-target 8` 不是可选项 —— class 文件必须是 v52，J2ME Loader 的 dexer 拒绝更高版本。
2. 桩库**只编译不打包**。`build.bat` 的第 5 步会检查 jar 里没有
   `javax/microedition`，混进去真机会报
   `MIDlet cannot be cast to javax.microedition.midlet.MIDlet`。

没有 `preverify`（需要 WTK）。KEmulator 与 J2ME Loader 能吃未 preverify 的 jar；
**真机需要另外补 `preverify`**。

---

## 2.1 TLS / wss 支持

CLDC 没有可用的系统 TLS（`HttpsConnection` 只有请求/响应语义，撑不起 WebSocket；
`SecureConnection` 是可选包，KEmulator 没实现），所以客户端**自带 TLS 客户端**，
一个 ClientHello 同时给出 TLS 1.3 / 1.2 / 1.1 / 1.0，由服务端挑版本：

```
src/com/qq/client/net/HttpFetch.java    HTTPS GET（复用下面的 TLS，支持 0-RTT）
src/com/qq/client/tls/
  TlsConnection.java       TLS 握手 + 记录层
  TlsSession.java         可恢复会话（PSK / 1.2 主密钥 / session id / ticket）
  TlsSessionCache.java    按主机的进程内会话缓存
  P256.java                NIST P-256（ECDHE）
  Ecdsa.java / Pss.java    ECDSA / RSA-PSS 验签
  TlsCert.java             极简 DER：证书公钥与有效期
  Aes.java / AesGcm.java   AES-128 分组与 GCM（AEAD）
  Sha256/Sha1/Md5/Hmac/Hkdf/TlsPrf.java
```

- 套件：
  - TLS 1.3：`TLS_AES_128_GCM_SHA256`（0x1301）
  - TLS 1.2/1.1/1.0：`ECDHE_{RSA,ECDSA}_AES128_{CBC_SHA256,CBC_SHA,GCM_SHA256}`
    （0xC027 / 0xC013 / 0xC02F，0xC023 / 0xC009 / 0xC02B）
- 带 **SNI**、ECDHE（P-256）、Extended Master Secret（RFC 7627）；签名 PKCS#1 v1.5 / RSA-PSS / ECDSA
- **会话恢复**：TLS 1.3 PSK ticket、TLS 1.2 session id / ticket（RFC 5077），自动尝试
- **0-RTT early data**：TLS 1.3 票据允许时，`HttpFetch` 把 HTTPS GET 请求提前发出；
  没被接受就在握手完成后重发
- 连接 `wss://host:port/path` 时自动启用，无需额外配置
- 实测连通过 **Cloudflare 边缘**（cftunnel / trycloudflare 同一套 TLS 前端）
- **图片/头像下载同样使用**：`ImageLoader` 遇到 `https://` 时走自带 TLS（TLS + 极简 HTTP GET），
  `http://` 仍走平台 `HttpConnection`。旧的「https 失败就退回 http」已移除
- **图片加载分池**：通用 `StepJob`/`StepPool`（workers/slowMs/slowBps/maxParked 都是参数）。
  2 个媒体 worker（HTTPS）+ 2 个头像 worker（HTTP）+ 1 个 loadRaw worker，队列独立。
  群头像按 QQ CDN 约定 `https://p.qlogo.cn/gh/<群号>/<群号>/100` 拉取（OneBot 群列表/群信息不返回头像字段）；
  群聊气泡头像用消息的发言人 `senderId`，不再误用群号。
- **头像形状**：群聊（群行、群列表、群资料、群聊气泡发言人）圆形；私聊/好友/用户头像方形。
  HTTPS 媒体在 body 阶段每 4KB 读一块，读得慢就把连接状态挂回队尾（park），
  让 worker 干别的；连接/TLS/响应头阶段仍阻塞，不做应用层超时（尽力而为）

**限制**：不校验证书链，只校验证书有效期（notBefore/notAfter）——J2ME 没有根证书库。
TLS 的 `BigInteger` 来自 vendored Bouncy Castle Java ME 源，第三方许可见 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)。
`TlsConnection.setPinSha256()` 提供了指纹 pin 的入口（按需接 UI）。
不支持客户端证书、ALPN / HTTP/2。

> 走 Cloudflare 命名隧道时，如果该主机名所在 zone 开了托管质询（Bot Fight Mode / Under Attack 等），
> 请求必须带 `User-Agent`；`OneBotWs` 和 `HttpApi` 都固定发 `J2QQ/2.0 (J2ME; CLDC-1.1)`，
> 所以 WS Upgrade 和 HTTP API 都能过。裸 curl（UA 是 `curl/x`）会被 403 challenge，换成浏览器 UA 即 200。

---

## 2.2 传输分工：HTTP + WS

OneBot 的端口同时提供 HTTP API 与 WS，客户端按动作性质拆分：

| 通道 | 用在哪 | 为什么 |
|---|---|---|
| **WS** | 事件推送（`message` / `notice` / `meta_event` / 心跳）、`send_private_msg` / `send_group_msg` / `delete_msg` | 高频、低延迟；事件和发送共用一条长连接 |
| **HTTP POST** | `get_login_info`、`get_status`、`get_version_info`、好友/群列表、分组、群资料、陌生人资料、群/私聊历史 | 低频一问一答，响应天然对应请求；大列表不再堵 WS 的发送队列 |

- HTTP 端点从 WS 地址推导：`ws://host:3001/onebot` → `http://host:3001/onebot/<action>`；
  `wss://` → `https://`；端口沿用，缺省 80/443。**HTTP API 必须和 WS 在同一个 host:port（及路径前缀）**。
- HTTP/1.1 keep-alive、单连接串行（低频足够）、Bearer token、`User-Agent: J2QQ/2.0 (J2ME; CLDC-1.1)`；
  支持 Content-Length / chunked；`data` 仍用 `Sink` 流式消费。
- 20s 超时看门狗；HTTP **403/408/425/429/5xx** 按 3s/5s/10s 退避重试（403 常见于
  Cloudflare 边缘 1034），网络错误立即重开一次；WS 发送不自动重试（避免重复消息）。
- 首次连接完整加载；重连只 `get_login_info` 探活，账号（self_id）没变时跳过列表/分组/版本，
  只恢复在线态。
- 实现：`src/com/qq/client/onebot/HttpApi.java`；`Session` 里读取类动作走它，发送/撤回仍走 `Api`(WS)。

---

## 3. 配置

三种方式，优先级从高到低：

1. **打包时写进 MANIFEST**（零配置分发）：
   ```
   J2QQ-OneBot: ws://192.168.1.10:3001
   J2QQ-Token: 你的access_token
   ```
2. **应用内连接页**：填 `ws://host:port/path` 与 token，保存进 RMS。
3. **离线演示模式**：MANIFEST 加 `J2QQ-Demo: true`，不连网络，自带演示数据，
   用来单独看界面。

---

## 4. 现在能做什么

- 私聊 / 群聊收发（文本、图片、收藏表情、语音）
- 语音：输入栏左侧的麦克风按钮，**点一下切到「按住 说话」**（再点左侧「键盘」回去），
  **长按麦克风按钮开相册**；按住语音条录音，松手发送，上滑取消，最长 60 秒。
  走 JSR-135 的 `capture://audio` + `RecordControl`，录到的字节以 `record` 段 + `base64://` 发送
  （协议端转 SILK）。KEmulator 的 MMAPI 没有 `capture://audio`，只有带 JSR-135 录音实现的真机能用
- 消息列表长按会话行(500ms)：可置顶/取消置顶、消息免打扰/取消免打扰。置顶会话固定排在列表最前并带略深底色；
  免打扰会话的红点/数字降为灰点，未读仍保留但不计入底部 tab 总未读，取消免打扰后恢复；两项都是本地设置（不调用 OneBot，也不跨设备同步），随会话缓存写 RMS。
- 会话列表（未读数、最后一条预览、时间；群聊预览带发送者前缀「昵称: 内容」，
  重启且 `get_login_info` 确认 self_id 与上次一致后从 RMS 恢复；冷启动用
  `get_recent_contact` 对照 lastSeen 标“有新消息”红点；确认前不显示旧缓存、不允许发送；
  “有新消息”标志也随会话行持久化。SnowLuma 的该接口是占位实现，恒返回空数组）
- 好友列表（含 `get_friends_with_category` 分组；拿不到就只是没有分组名，不做兜底/降级）
- 群列表（`get_group_list`，独立的「群」标签页）
- 资料页（好友 / 群 / 自己）：浅蓝渐变封面 + 居中大头像身份卡（QQ/群号胶囊，群头像圆形、用户头像圆角方形）；
  页面内容可触摸拖动或用上下键滚动，标题栏和底部按钮固定。
  个人资料按协议端真实字段显示 QQ 号 / QID / 名片赞 / 性别 / 年龄 / 等级 / 会员 / 个性签名 / 状态 / 注册时间；
  从群聊打开成员资料时再补群角色 / 群名片 / 群头衔 / 群等级 / 入群时间。不读取或显示 phone_num、email 等隐私字段。
  群资料显示群号 / 群成员进度 / 群备注 / 群公告 / 群简介 / 建群时间 / 群等级 / 全员禁言 / 群文件统计，
  以及最多 15 个群成员头像宫格；点成员头像继续看成员资料。缺失的扩展字段直接不显示，不编造。
- 聊天图片点一下全屏看原图（黑底等比缩放，原图没下过会先取原图），再点一下退出；
  长按图片弹出「保存图片到手机」。GIF 在聊天列表只显示首帧，气泡左下角标 `GIF`；全屏看图会尝试用设备 MMAPI 原生播放，`image/gif` 不支持时在屏幕底部黑条灰字提示并显示首帧
- 消息撤回（长按自己发的文字/图片/文件弹出撤回菜单；别人撤回显示灰字）
- 长按别人头像：把 `@昵称 ` 放进输入框，发送时组装成 OneBot `at` 段（没有 senderId 时退化为普通文本）
- 群系统通知与戳一戳（入群/退群/禁言/管理员/戳一戳）
- 进聊天页回填最近 20 条；到顶部继续向上分页（`message_id` + `message_seq` 双游标，
  松手后 250ms 无新滚动才请求，一次手势一页；翻页 50 条，`loadingOlder` 防重入）。
  首批历史会与已收到的实时消息按时间稳定合并；每会话 500 条窗口满后停止继续翻页
- 断线自动重连（指数退避，1s → 30s；重连只探活账号，数据不变不重拉）
- 好友 / 群 / 自身 / 会话缓存落 RMS；重启后先确认账号，再恢复列表
- 挂起策略：默认保持连接；设置里关掉「后台保持连接」后，pauseApp 断网、resume
  走轻量探活（只查 `get_login_info`，账号没变不重拉列表）

## 5. 明确不做 / 做不到

| 项 | 原因 |
|---|---|
| 证书链校验 | J2ME 没有根证书库。TLS 只保证加密，不验证服务器身份（可用指纹 pin 加固） |
| 标准 CLDC 1.1 的 wss/HTTPS | TLS 使用自带的 vendored `BigInteger`，不依赖 `java.math`；仍需在目标真机上做最终握手验证。 |
| 好友在线状态 | `get_friend_list` 只返回 `user_id/nickname/remark`，没有状态字段 |
| 内置登录（账号密码 / 扫码） | QQ 登录发生在协议端；客户端只连 OneBot |
| 主动 logout | OneBot 11 没有这个动作，断开连接就是全部 |
| 超过 400KB 的图片 / 512KB 的语音 | base64 会膨胀 4/3，CLDC 的堆经不起更大 |
| KEmulator 里录音 | 它的 MMAPI 只实现了 capture://image / video，没有 capture://audio；录音要靠真机的 JSR-135 实现 |
| 本地聊天记录持久化 | 只缓存会话预览/未读/时间，不缓存消息正文；重启后靠历史接口回填 |
| 超过 500 条聊天上下文 | 每会话内存窗口 500 条，到顶后停止向上翻页；更早内容需重启进入重新拉取最近页 |
| GIF 动画 | 聊天列表只显示首帧；全屏看图尝试设备 MMAPI `image/gif` 原生播放，不支持时显示静态首帧并提示（KEmulator 不支持） |
| 精确未读（冷启动） | OneBot 11 没有未读接口，切后台/重启期间的消息只能靠 `get_recent_contact` 近似成“有新消息”，不冒充准确数字 |

---

## 6. 测试环境与模拟器选型

### 6.1 需要准备的环境

本仓库不附带模拟器、协议端或真机，以下都是外部依赖：

| 项 | 获取方式 | 用途 / 说明 |
|---|---|---|
| JDK 24+（本仓库用 25.0.3） | [Eclipse Temurin](https://adoptium.net/temurin/releases/) | 编译、`check.bat`、`build.bat`；`ClassFixer`/`ClassCheck` 依赖 `java.lang.classfile`。仓库不含 WTK，构建用 `tools/stubs` 桩库。 |
| Git for Windows（可选） | [git-scm.com](https://git-scm.com/download/win) | 自带 `openssl`，供 `check.bat` 的 0-RTT 用例；没有 OpenSSL 时该组用例会 SKIP，其余自测仍会跑。 |
| KEmulator nnmod | [GitHub](https://github.com/shinovon/kemulator) / [下载页](https://nnproject.cc/kem/) | 日常 UI/逻辑验证；下载 Windows x64 包，解压后得到 `KEmulator.jar`。 |
| J2ME Loader | [GitHub releases](https://github.com/nikita36078/J2ME-Loader/releases) | Android 真机近似；安装 APK，把 `bin/J2QQ.jar` 拷到手机后用 J2ME Loader 打开。 |
| OneBot 11 协议端 | [NapCat](https://github.com/NapNeko/NapCatQQ) / [Lagrange](https://github.com/LagrangeDev/Lagrange.Core) / [go-cqhttp](https://github.com/Mrs4s/go-cqhttp) | 端到端验证需要。按 §1 配成 array 上报、打开「上报自身消息」、ws/wss 可达，并让 HTTP 与 WS 同 host:port。 |
| 真机（可选） | 二手 Nokia 700 / Symbian Belle 等 | 只有带 JSR-135 录音实现的真机才能验证语音；需要补 `preverify` 与 jar 自签名。 |

> `check.bat` / `build.bat` 是 Windows 批处理；macOS/Linux 可按脚本里的 `javac` 命令手动执行，或参考 [AGENTS.md](AGENTS.md) 的构建步骤。

### 6.2 模拟器 / 真机选型

**结论先说：Nokia 700 没有官方模拟器。**

Nokia 的官方 Java 模拟器停在了 Series 40 那一代
（Series 40 SDK / Nokia SDK 1.1 for Java，面向 Asha，240×320 或 240×400）。
Symbian^3 / Belle 时代确实有 SDK 里的 epoc32 模拟器，但那是 XP 时代的产物，
对 MIDlet 支持很差、在现代 Windows 上基本跑不起来。
Nokia 700 是 Symbian Belle 真机，官方从未为它单独提供模拟器。

实际可用的三条路：

| 用途 | 工具 | 说明 |
|---|---|---|
| **快速迭代（推荐日常用）** | [KEmulator nnmod](https://github.com/shinovon/kemulator)（[下载](https://nnproject.cc/kem/)） | 桌面运行，跨平台，启动快。把屏幕设成 360×640、开启触屏/指针，就能覆盖这个客户端的界面与逻辑 |
| **真机近似 / 端到端验证** | [J2ME Loader](https://github.com/nikita36078/J2ME-Loader)（Android） | 可指定分辨率与设备档位（设 360×640）。Android 应用，适合在同一局域网直连协议端做端到端验收；KEmulator 也可在本机连协议端。 |
| **最接近 Nokia 700** | 一台真的 Nokia 700 / Belle 手机 | 二手很便宜。但需要：补 `preverify`、对 jar 自签名，否则权限会反复弹框 |

推荐组合：**KEmulator 做日常迭代 + J2ME Loader 做端到端验收**。
真想上 Symbian 真机，再去补 preverify 与签名。

### 6.3 在 KEmulator nnmod 里跑（实测可行）

1. 打开 KEmulator，把 jar 拖进去（或 `KEmulator.bat <jar>`）。
2. 第一次会弹 **Application Settings**：`Device preset` 选 `360x640 (COMMON - full screen)`，
   `Locale` 选 `zh-CN`，点 Done。
3. **JDK 17+ 必须加两个 `--add-opens`**，否则 KEmulator 反射 `java.net.Socket` 内部字段会被模块系统拒掉：

```bat
java --add-opens java.base/java.net=ALL-UNNAMED --add-opens java.base/java.io=ALL-UNNAMED ^
     -Djava.library.path=. -Xmx512M -Dfile.encoding=UTF-8 ^
     -jar KEmulator.jar -jar bin\J2QQ.jar
```

4. **jar 旁边不要放同名 .jad**：MIDP 里 JAD 属性优先于 jar manifest，
   会把 `J2QQ-OneBot` / `J2QQ-Demo` 这类 manifest 属性盖掉（实测踩过）。

两个模拟器交互上的事实（不是 bug，是 KEmulator 的限制）：

- **输入法不可用**：键盘事件被直接当成 J2ME 按键，中文只能粘贴。
  英文数字可直接敲，回车发送。
- **不要点输入框**：点它会弹出 MIDlet 的 `TextBox`，返回要靠软键（左下角「确定」或 F1）。
  我们的输入框支持键盘直通，聚焦后直接打字更省事。

### 6.4 在 J2ME Loader 里跑（Android / 端到端）

1. 从 [J2ME Loader releases](https://github.com/nikita36078/J2ME-Loader/releases) 安装 APK。
2. 把 `bin/J2QQ.jar` 拷到手机（或通过文件管理器下载）。
3. 打开 J2ME Loader → 添加应用 → 选择 `J2QQ.jar`；设备档位设 360×640。
4. 在应用的连接页填协议端的 `ws://host:port/path` 与 token，或把 `J2QQ-OneBot` 写进 jar 的 manifest；确保手机能访问该地址。

### 6.5 端到端验证清单

1. `check.bat` 退出 0（有 OpenSSL 时包含 0-RTT 用例）。
2. `build.bat` 退出 0，得到 `bin\J2QQ.jar` 与 `bin\J2QQ.jad`。
3. `jar tf bin\J2QQ.jar | findstr javax` 无输出；`type bin\J2QQ.jad` 有五条 `MIDlet-Permissions`。
4. KEmulator 或 J2ME Loader 打开 jar，连接页填协议端地址，确认握手成功、`get_login_info` 拿到账号、好友/群列表能加载。
5. 用测试小号向另一账号发一条消息并从对端确认收到；群聊同样走一遍，再验证图片/语音/历史翻页。

---

## 7. 目录

```
src/com/qq/client/
  QQMidlet.java        入口：Demo / 直连 / 连接页
  Session.java         会话中枢：连接、联系人、会话、事件分发
  Settings.java        上游地址、token、keepAlive（RMS）
  model/               Friend / Group / Message / Conversation / Presence
  net/                 OneBotWs / WsFrame / Json / Base64 / Sender / ImageLoader /
                       StepJob / StepPool / HttpJob / HttpsJob / HttpFetch / VoiceRecorder / FileUtil
  onebot/              Api（WS 动作与 echo）/ HttpApi（HTTP 读取）/ EventParser（事件归一）/ Segment（消息段）
  tls/                 自带 TLS 1.0–1.3（握手/记录层/会话恢复/0-RTT）
  store/Rms.java       好友、群、自身、会话缓存、收藏表情的持久化
  ui/                  自绘控件与界面（ChatScreen / Tabs 等）
test/                  可在桌面 JDK 直接跑的离线自测
tools/stubs/           MIDP 桩库（仅编译用）
tools/make-jad.ps1     生成 jad
docs/                  message-capabilities.md（消息能力调研）、protocol-j2qq-legacy.md（旧私有协议存档，已废弃）
```

更详细的架构、约束和踩坑见 [AGENTS.md](AGENTS.md) 与 [HANDOVER.md](HANDOVER.md)，消息帧能力与操作候选见 [docs/message-capabilities.md](docs/message-capabilities.md)。

## 7.1 许可证

本仓库是**多许可证聚合**，不是整库统一一个许可证：

- **默认：Apache-2.0**。除下面单独列出的文件外，其余源码按 Apache-2.0 发布。
- **LGPL-3.0-or-later**：
  - `src/com/qq/client/tls/**`，但 `com/qq/client/tls/BigInteger.java` 除外；
  - `src/com/qq/client/net/StepPool.java`、`src/com/qq/client/net/StepJob.java`。
  - 包的边界声明见 `src/com/qq/client/tls/LICENSE` 和 `src/com/qq/client/net/LICENSE`。
- **Bouncy Castle / MIT-style**：`src/com/qq/client/tls/BigInteger.java`，完整声明见 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)。
- **Apache-2.0**：`src/org/bouncycastle/util` 下的两个本地 shim；它们不是 Bouncy Castle 原代码。

对外发布二进制时，请一并提供 `LICENSE`、`LICENSE-LGPL-3.0`、`THIRD_PARTY_NOTICES.md`；当前项目仍是一个单体 MIDlet jar，LGPL 部分按组合分发处理。将来拆出独立库时，再按独立库的 LGPL 分发路径处理。


---

## 8. 合规与免责

桥接版用第三方协议登录 QQ 有封号风险（现在这条链路已退役，
但风险说明仍适用于协议端一侧），建议只用小号。

在中国大陆面向公众提供即时通讯服务需要 ICP 备案/许可并履行内容管理义务。

本项目仅供学习交流使用。
