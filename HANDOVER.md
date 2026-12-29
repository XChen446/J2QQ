# J2QQ 交接文档

> 写给接管这个仓库的人/agent。**目标、硬约束、已定决策、踩过的坑、剩下什么活，都在这里。**
>
> 每个会话先读的首屏上下文是 [AGENTS.md](AGENTS.md)；本文保留更详细的历史、决策依据和验收记录。

---

## 1. 这是什么

**曾经**：J2ME 的 QQ 仿制品，两跳两协议（私有行协议 → Java 桥 → OneBot）。
**现在**：手机端自己就是 **OneBot 11 应用端**，一跳一协议：

```
J2ME 手机 ←OneBot 11 over WebSocket→ 协议端
```

桥、私服、私有行协议**已全部退役**，代码只剩 `src/` 这一套。

项目来源：从朋友手里接过的 fork，接手时即决定重写成 OneBot 客户端。

### 判定「到了」的三条 —— 已全部达成

| # | 判据 | 状态 |
|---|---|---|
| 1 | `jar tf` 里没有 `javax/microedition`；jad 里有六条 `MIDlet-Permissions` | ✅ `build.bat` 第 6 步强制 + 已人工复核 |
| 2 | 模拟器里连上真实协议端，`get_login_info` 拿到 user_id，能收能发私聊与群聊 | ✅ **已验**：KEmulator nnmod 2.22.1 + NapCat（见 §8） |
| 3 | `src/` 下不存在对 `Protocol` / `NetThread` / `Session.login` 的引用 | ✅ grep 干净 |

---

## 2. 硬约束

### 2.1 语言：CLDC 1.1 子集 + 老语法

只用 `java.lang` / `java.util` 的 CLDC 部分和 `javax.microedition.*`。

**不存在**：泛型、增强 for、`StringBuilder`、`String.isEmpty()`、`java.util.Base64`、
`HashMap`、`SecureRandom`、`java.util.regex`、`Thread.setDaemon`、`String.split`。
**存在**：`StringBuffer`、`Hashtable`、`Vector`、`ByteArray/InputStream`、
`java.util.Random`、`Long.toString/parseLong`、`Integer.parseInt`。

集合只有 `Hashtable` / `Vector`。`Hashtable` 不存 null，JSON 的 null 用 `Json.NULL` 哨兵。

### 2.2 构建

```bat
check.bat    :: 语法检查 + 405 项离线断言
build.bat    :: stubs -> 编译 -> jar -> 类文件后处理 -> 校验 -> jad
```

核心 javac 行：

```
javac -encoding UTF-8 -source 8 -target 8 -Xlint:-options \
      -sourcepath src -implicit:none \
      -cp bin\stubs -d bin\classes @bin\sources.txt
```

**三个不能省的细节**（见 §6）：

1. `tools\stubs` 只有 .java，必须先单独编成 `bin\stubs` 当 classpath；
2. `-sourcepath src -implicit:none` 防止 javac 把桩库源码编进输出；
3. 编完必须跑 `tools/ClassFixer`：**降 class 版本到 ≤48 + 去掉 `MethodParameters`**。

### 2.3 权限

`tools/make-jad.ps1` 生成，六条必须都在（前三条是最初的验收项，第四条是语音，第五条是 JSR-75 文件，第六条是相机快照）：

```
MIDlet-Permissions: javax.microedition.io.Connector.socket,\
 javax.microedition.io.Connector.http, javax.microedition.rms,\
 javax.microedition.io.Connector.file,\
 javax.microedition.media.control.RecordControl,
 javax.microedition.media.control.VideoControl.getSnapshot
```

### 2.4 jar 里不能出现 `javax/microedition`

`build.bat` 第 6 步扫描并失败。混入后设备报 `MIDlet cannot be cast to ...`。

**没有 preverify**（需要 WTK）。KEmulator / J2ME Loader 能吃未 preverify 的 jar，真机不行。

### 2.5 **class 版本 ≤ 48 且不含 `MethodParameters`**

这两条是 KEmulator 的硬要求，也是真机档位。`build.bat` 里由 `ClassFixer` + `ClassCheck` 强制。

---

## 3. 已定决策（不要重开）

| 项 | 决定 | 为什么 |
|---|---|---|
| 传输 | **WS + HTTP 分工**：WS 负责事件与发送，`onebot/HttpApi` 负责读取类低频动作 | WS 一条流里响应/事件混在一起，大列表会堵发送；HTTP 一问一答，响应天然对应请求 |
| TLS | **自带 TLS 1.0–1.3 实现**（`tls/` 包）：ECDHE RSA/ECDSA + AES-CBC/GCM + SNI + 会话恢复 + 0-RTT | J2ME 无系统 TLS；Cloudflare 只接 ECDHE；实测连通过 CF 边缘 |
| 证书校验 | **不校验证书链**（可选 SHA-256 指纹 pin） | J2ME 没有根证书库 |
| `Sec-WebSocket-Accept` | **不校验** | 那个头是客户端验服务器的，忽略即可，省掉 SHA-1 实现 |
| 客户端掩码 | `java.util.Random` | CLDC 无 `SecureRandom`；RFC 只要求随机 |
| 帧编解码 | 独立成 `net/WsFrame`（纯 java.io） | 帧错一个字节，报错会离原因很远；独立才能离线自测 |
| JSON | 自写流式解析 | CLDC 无泛型无反射 |
| 大响应 | **`data` 交给 Sink 边读边丢，不进 byte[]** | `get_friend_list` 没分页，几百好友就是几百 KB |
| WS 请求并发 | **WS 上仍然串行队列，同一时刻只有一条在飞**；读取类动作走 HTTP，独立请求 | WS 的 JSON 没"先读类型再读内容"的便宜路；HTTP 不需要 echo，重试也独立 |
| 响应超时/重试 | WS 看门狗 20s；HTTP 独立 20s 看门狗 + 403/408/425/429/5xx 按 3s/5s/10s 退避（只读）；WS 发送不自动重试 | 任何一条永远不回来都不能把界面卡死，但也不能把发送重试成重复消息；403 常是 CF 边缘 1034 |
| HTTP 端点 | **从 `ws/wss` 地址推导**（同 host:port + 路径前缀），不支持单独端口 | 协议端默认同一监听器同时开 HTTP/WS，少一个配置项 |
| **扩展接口** | **当前提条件，不做兜底** | `get_friends_with_category` / `get_*_msg_history` 不在标准里，但主流协议端都有；不做降级分支，README 声明 |
| 消息正文持久化 | **不做** | 服务端为唯一真相。本地留正文会出现撤回不同步、双份去重问题 |
| 会话元数据 | RMS 存 `key/time/unread/lastSeen/preview`，不存消息正文 | 冷启动先把会话列表画出来；正文仍靠历史接口 |
| 冷启动未读 | `get_recent_contact` 的时间 > `lastSeen` → “有新消息”红点，**不冒充数字** | OneBot 11 没有未读接口，协议端也不给准确计数 |
| 挂起 | 默认保持连接；设置里可关，关后 `pauseApp` 断网、`startApp` 轻量探活 | MIDP 没有后台保活承诺，保活只能尽力而为 |
| 历史 | 进会话拉最近 20 条 | 不补断线期间的消息是 OneBot 特性，历史接口是唯一补法 |
| 心跳 | WS ping/pong **加** `meta_event` heartbeat | 双保险 |
| 联系人身份 | **`Friend.key()`（`u123`/`g456`）做会话键** | QQ 昵称会重名会改，id 不会 |
| 标签页 | 消息 / 好友 / 群 / 我的 | 旧版"动态""搜索"依赖私有协议，OneBot 没有对应能力 |
| 目录结构 | 平铺 J2ME：`src/` + `res/` + 构建脚本在根 | 仓库主人选定 |

---

## 4. 契约：OneBot 11

**标准内**：`send_private_msg`、`send_group_msg`、`delete_msg`、
`get_login_info`、`get_friend_list`、`get_group_list`、`get_group_info`、
`get_stranger_info`、`get_status`、`get_version_info`。
事件 `post_type`：`message`、`message_sent`、`notice`、`request`、`meta_event`。

**标准外（前提条件，不做兜底）**：
`get_friends_with_category`、`get_group_msg_history`、`get_friend_msg_history`。

`get_friend_list` 的响应**只有** `user_id` / `nickname` / `remark`——没有分组，没有在线状态。

**部署前提**（写进 README，不是代码职责）：
1. 上报格式必须是 `array`；
2. 「上报自身消息」必须打开；
3. WS 可达（独立 `websocketServers` 或 `httpServers.enableWebsocket`）；
4. `ws://` 或 `wss://`（客户端自带 TLS，见 §8.1）；
5. HTTP API 与 WS 在同一 host:port[/path]（读取类动作走 HTTP，见 §8.2）。

---

## 5. 结构

```
j2qq/
├─ src/com/qq/client/
│  ├─ QQMidlet.java      入口：Demo / 有地址直接连 / 否则去连接页
│  ├─ Session.java       会话中枢（事件分发、联系人、会话、发送、落盘）
│  ├─ Settings.java      上游地址与 token
│  ├─ model/             Friend / Group / Message / Conversation / Presence
│  ├─ net/               OneBotWs(连接) WsFrame(帧) Json Base64 ImageLoader StepJob StepPool HttpJob HttpsJob HttpFetch VoiceRecorder FileUtil Sender
│  ├─ onebot/            Api(WS 发送+echo) HttpApi(HTTP 读取) EventParser(事件归一) Segment(消息段)
│  ├─ store/Rms.java     好友/群/自身/会话/收藏表情 持久化
│  └─ ui/                UI Screen Widget Field Button ... + screens/ 7 个界面
├─ res/ test/ docs/ tools/
├─ tools/ClassFixer.java 降版本 + 去 MethodParameters
├─ tools/ClassCheck.java 构建期校验
├─ tools/make-jad.ps1    生成 jad
├─ build.bat  check.bat
├─ bin/                  产物(gitignored)
└─ legacy/               旧私服/桥/部署脚本(见 §5.1,gitignored)
```

### 5.1 `legacy/`
按原计划本应归档进仓库；实际**留在磁盘但不入库**（`.gitignore`）。
原因：里面有旧签名材料、内网地址、部署脚本与历史凭据，且体积远大于活代码。
当前 git 历史中没有跟踪过 `legacy/`；发布时也不要从工作目录整目录打包（用 `git archive` 或只发布 tracked 文件）。

### 5.2 相对原计划的偏离

| 原计划 | 实际 | 为什么 |
|---|---|---|
| 保留 17 个 UI 类 | 16 个 | `MainScreen` 没有任何地方 push，与 `HomeScreen`+标签重复 |
| 保留 `Hash`/`Sha256`/`Protocol`/`NetThread` | 归档 | 私有协议专用 |
| `AddFriendScreen`/`SpaceScreen` | 归档 | 私有协议自研功能，OneBot 没有 |

---

## 6. 已知坑（每条都能省半小时）

1. **javac 会把桩库源码编进输出目录。** `-sourcepath` 默认继承 `-cp`，
   javac 在 `tools/stubs` 找到 `javax.microedition.*` 源码并编进 `-d` 目录。
   修法：先把桩单独编成 `bin/stubs` 当 classpath，**并且**加 `-sourcepath src -implicit:none`。
2. **`Api.readEnvelope` 必须真的消费掉开头那个 `{`**（否则每条响应解析失败）。
3. **`data` 物化了就必须有人接**：只要当前有 Sink 就把 `data` 交给它，
   物化与否由 Sink 自己决定（`collect` 物化 / 列表 Sink 用 `streamArray`）。
4. **`message_sent` 会被静默吞掉**：`EventParser` 把 `message`/`message_sent`/历史条目都归到 `KIND_MESSAGE`。
   私聊里 `user_id` 可能是"我"，对方在 `target_id`。
5. **自己的消息会来两遍**：协议端开了「上报自身消息」时，本地乐观气泡 + 服务器回显各一条。
   `ChatScreen.addMessage` 里按 message_id / 临时 id + 同文本 + 时间窗去重。
6. **读帧必须按长度读满**，跨分片自动拼接（`WsFrame.Payload`）。
7. **`.bat` 必须 CRLF 且纯 ASCII**；`echo x -> y` 里的 `>` 是重定向符。
8. **用户头像走明文 HTTP（q1.qlogo.cn）；媒体/群头像常是 https，走自带 TLS；`ImageLoader` 不再做 https→http 降级。**
9. **`Hashtable` 不存 null**：JSON null 用 `Json.NULL` 哨兵。
10. **老机 CPU 慢**：列表解析都在 WS 线程做，只把结果 Vector 交给 UI 线程。
11. **看门狗线程会让测试 JVM 不退出**：测试 `main` 结尾必须显式 `System.exit`。
12. **javac 25 永远给匿名内部类写 `MethodParameters`**（`-g`/`-parameters` 都改不了）。
    KEmulator 的 ASM `MethodVisitor` 没实现 `visitParameter`，基类直接抛
    `RuntimeException`，表现为后来某个时刻的 `NoClassDefFoundError`。
    → `tools/ClassFixer` 去掉该属性。
13. **class 版本必须 ≤ 48**：KEmulator `CustomClassAdapter.visit()` 里
    `if ((n & 0xFFFF) >= Opcodes.V1_5) throw Error("Invalid class version") `（V1_5=49）。
14. **jar 旁边的同名 .jad 会盖掉 manifest 属性**：MIDP 里 JAD 优先，
    `J2QQ-OneBot` / `J2QQ-Demo` 会读成 null。测试时别把 jad 放 jar 旁边。
15. **JDK 17+ 跑 KEmulator 要 `--add-opens java.base/java.net=ALL-UNNAMED`**（还有 java.io），
    否则它反射 `Socket$SocketInputStream` 的私有字段会被模块系统拒绝。
16. **TLS 1.2 的 PRF 对所有套件都是 P_SHA256**（不是按套件名里的 SHA1/SHA256 选）；
    `sha256Suite` 只影响记录层 MAC 用哪种哈希。
17. **DHE 的 premaster 格式有分歧**：SunJCE 的 `TlsPremasterSecret` 裁剪前导零且不加
    2 字节长度前缀。我们只提供 ECDHE（Cloudflare 也不接 DHE），DHE/RSA 套件已从 offer 移除。
18. **KEmulator 的 Connector 没有 `ssl://` 分支**（只有 http/https/socket），所以
    平台自带 TLS 这条路在模拟器里走不通——只能自带实现。
19. **JDK 17+ 跑 KEmulator 要 `--add-opens`**（java.net / java.io），否则它反射
    `Socket$SocketInputStream` 私有字段会被模块系统拒。
20. **焦点会跑**：点过「发送/表情/麦克风/相册」后焦点在按钮上，键盘输入不再进输入框。
    已修：发送后、点表情后、点消息区后都 `setFocus(input)`。
21. **TLS 1.2 会话恢复要求 Extended Master Secret**（RFC 7627）：JDK 服务端会以
    "missing Extended Master Secret" 中止缩略握手。已实现
    `master = PRF(premaster, "extended master secret", transcript 到 CKE)`。
22. **TLS 1.2 的 session_ticket 扩展体就是票据原文**（没有内嵌长度，JDK 的
    `SessionTicketSpec` 直接读偏移）；TLS 1.3 的 `pre_shared_key` 里 binders 向量长度
    是 2 字节（少写 1 字节会让服务端报 extension 解析失败）。
23. **缩写握手的 Finished 顺序与完整握手相反**：服务端先 Finished、客户端后 Finished；
    客户端 Finished 的哈希覆盖服务端 Finished。
24. **0-RTT 的 EndOfEarlyData 仍用 0-RTT 密钥加密**（RFC 8446 §4.5），发完才切回握手密钥
    发 Finished；`client_early_traffic_secret` 用完整 ClientHello（含 binder）的 transcript hash。
25. **HTTP 响应必须按 Content-Length / chunked 严格分帧**：keep-alive 连接上少读一个字节，
    下一条响应就会错位。`HttpApi.exchange` 解析完 JSON 后会把剩余 body drain 掉；
    另外 HTTP 的 `data` 仍交给同一个 Sink 流式消费，不整棵进堆。

---

## 7. 状态

### 已完成
| # | 任务 | 判据 |
|---|---|---|
| 1 | 清洗 + 迁移到平铺结构 | `src/` 只剩活代码 |
| 2 | `WsFrame` + `OneBotWs` | 39 项离线断言 |
| 3 | `onebot/Api` | 34 项 |
| 4 | `model/` + `EventParser` + `Segment` | 75 项 |
| 5 | `store/Rms` | 好友/群/自身/会话 |
| 6 | UI 改造 | 4 标签 + 聊天页 + 资料 + 设置 + 连接页 |
| 7 | 删死界面 + 补权限 | jar 无 javax、jad 五条权限 |
| 8 | **真机等价验证** | KEmulator + NapCat 实测通过（§8） |
| 9 | TLS 客户端 | 1.0–1.3 + GCM/ECDHE_ECDSA + 会话恢复 + 0-RTT，TLS 自测 28 项（§8.1） |
| 10 | `onebot/HttpApi` | HTTP 读取 29 项离线断言；KEmulator 实测 HTTP+WS 双连接（§8.2） |
| 11 | 会话缓存 + 后台保活 | `ConversationSelfTest` 10 项；冷启动预览/近似未读 + 挂起策略（§8.3） |
| 12 | 历史滚动加载 | `message_id` + `message_seq` 双游标向上翻页，去重 + 保视口 + 限速（§8.4） |
| 13 | 收藏表情 | `fetch_custom_face` URL 列表，客户端下载后 base64 发送；本地缩略图（§8.5） |
| 14 | 图片加载池 + park/resume | 2 媒体 + 2 头像 worker；HTTPS body 按 4KB 块读，慢则 park（§8.6） |
| 15 | 群头像 / 圆形头像 / 群预览前缀 | 群头像按 QQ CDN 约定；群聊圆形、私聊方形；群聊预览 `发送者: 内容` |
| 16 | 全屏看图 + JSR-135 语音 + 麦克风交互 | 黑底看图；录音走 RecordControl；麦克风短按语音、长按相册（§8.7） |

### 剩下 / 可选
| # | 任务 | 说明 |
|---|---|---|
| A | 真机 preverify + 签名 | 要跑 Symbian 真机才需要 |
| D | 图片发送进度/上限提示 | 现在超 400KB 直接失败 |

---

## 8. 怎么验证

```bat
check.bat     :: 语法 + 352 项断言（0-RTT 用例需要环境里有 openssl,没有则 SKIP）,应当几秒内退出 0
build.bat     :: 产物 bin\J2QQ.jar + bin\J2QQ.jad（已含 ClassFixer）
```

手动确认判据 1：

```bat
jar tf bin\J2QQ.jar | findstr javax      :: 应无输出
type bin\J2QQ.jad                          :: 应含 MIDlet-Permissions(socket/http/rms/file/RecordControl/VideoControl.getSnapshot)
```

### KEmulator nnmod 端到端（实测路径）

1. 下载 KEmulator nnmod（github.com/shinovon/kemulator）。
2. 启动（**必须**带 --add-opens）：
   ```
   java --add-opens java.base/java.net=ALL-UNNAMED --add-opens java.base/java.io=ALL-UNNAMED \
        -Djava.library.path=. -Xmx512M -Dfile.encoding=UTF-8 \
        -jar KEmulator.jar -jar <path-to-jar>
   ```
3. 首次弹 Application Settings → Device preset 选 `360x640 (COMMON - full screen)`，
   Locale 选 `zh-CN`，Done。
4. 连接协议端：把 `J2QQ-OneBot: ws://host:port/` 写进 manifest（零配置），
   或在应用里进「连接页」手填地址 + token。

实测结果（NapCat，ws://127.0.0.1:3000/）：
- 握手 101，`get_login_info` retcode 0，拿到 self_id
- `get_friend_list` 23 人、`get_group_list` 34 个、`get_friends_with_category` 20 人
- 收到群/私聊消息、回调事件；发出的消息 retcode 0、对端账号实际收到
- 127.0.0.1 可用是因为 KEmulator 与协议端在同一台机器

**已知非本项目问题**：NapCat 通过 API 发出的消息，发送方自己的 QQ 客户端
有时不展示（对端账号确实收到）。这是协议端/QQ 会话的事。

---

## 8.1 TLS / wss

```
src/com/qq/client/tls/
  TlsConnection.java   TLS 1.0–1.3 握手 + 记录层（CBC/HMAC、GCM、HKDF、0-RTT）
  TlsSession.java      可恢复会话
  TlsSessionCache.java 按主机的进程内缓存
  P256.java            NIST P-256 ECDHE（雅可比坐标，com.qq.client.tls.BigInteger）
  Ecdsa.java / Pss.java / TlsCert.java   证书公钥、验签、有效期
  Aes.java / AesGcm.java                 AES-128 分组与 GCM
  Sha256/Sha1/Md5/Hmac/Hkdf/TlsPrf.java
```

- 一个 ClientHello 同时给出 TLS 1.3 / 1.2 / 1.1 / 1.0，由服务端选版本
- 套件：`TLS_AES_128_GCM_SHA256`、`ECDHE_RSA_AES128_{CBC_SHA256,CBC_SHA,GCM_SHA256}`、
  `ECDHE_ECDSA_AES128_{CBC_SHA256,CBC_SHA,GCM_SHA256}`
- 带 SNI、supported_groups、signature_algorithms（PSS / ECDSA / PKCS#1 v1.5）、
  Extended Master Secret（RFC 7627）
- **会话恢复**：TLS 1.3 PSK ticket（NewSessionTicket → PSK → binder）与 TLS 1.2
  session id / RFC 5077 ticket；`TlsSessionCache` 按主机缓存，连接自动尝试恢复
- **0-RTT**：票据带 `max_early_data_size` 时，`HttpFetch` 把 GET 当 early data 发出；
  `TlsConnection.setEarlyData()` 是入口，`isEarlyDataAccepted()` 决定是否重发
- `OneBotWs.fromUrl` 接受 `wss://`（默认 443），`connectOnce` 先做 TLS 再做 WS Upgrade
- `net/HttpFetch`：HTTPS GET（TLS + 极简 HTTP，Content-Length/chunked/EOF）。
  `ImageLoader` 的 `https://` 走它，旧的「https 失败退回 http」已删
- `HttpFetch.doGet` 接裸的 In/Out 流，不依赖 Connector —— 桌面可测
- 验证：`check.bat` 第 5 步 —— JDK SSLServerSocket（RSA/ECDSA × CBC/GCM、版本矩阵
  1.0/1.1/1.2/1.3、大载荷、TLS 1.3 与 TLS 1.2 会话恢复）+ OpenSSL `s_server`（0-RTT）；
  另实测 `TlsConnection` 直连 `cloudflare.com:443` 握手成功并拿到 HTTP 响应

**限制**：不校验证书链，只校验有效期（notBefore/notAfter；`setPinSha256` 入口未接 UI）。
不支持客户端证书、ALPN / HTTP/2。

**Cloudflare 实测注意**：命名隧道的主机名受所在 zone 的安全策略约束。开了托管质询
（Bot Fight Mode / Under Attack）时，请求必须带 `User-Agent`；`OneBotWs` / `HttpApi` 都发
`J2QQ/2.0 (J2ME; CLDC-1.1)`，WS 能拿到 101、HTTP 能拿到 200；不带 UA 的请求（如裸 curl）会被
403 challenge 挡在边缘，到不了 cloudflared。受限网络环境下曾用代理加临时 hosts 覆盖完成端到端实测；产品代码不依赖这套环境。

## 8.2 HTTP + WS 分工

```
src/com/qq/client/onebot/HttpApi.java    HTTP/1.1 客户端(keep-alive、chunked、Bearer、20s 超时、403/408/425/429/5xx 退避)
```

- WS（`OneBotWs` + `Api`）：事件推送 + 发送/撤回；仍然串行队列，但不再被列表类请求堵住
- HTTP（`HttpApi`）：`get_login_info` / `get_status` / `get_version_info` /
  `get_friend_list` / `get_group_list` / `get_friends_with_category` /
  `get_group_info` / `get_stranger_info` / `get_group_msg_history` /
  `get_friend_msg_history`
- 端点从上游地址推导（同 host:port，路径前缀沿用）；HTTP 与 WS 各一条连接，HTTP 用 keep-alive
- HTTP 只读请求对 403/408/425/429/5xx 按 3s/5s/10s 退避重试（403 常见于 Cloudflare 边缘 1034）；网络错误立即重开一次；WS 发送不自动重试
- 首次连接完整加载；重连只用 `get_login_info` 探活，self_id 没变就跳过列表/分组/版本，只恢复在线态
- 验证：`check.bat` 的 `HttpApiSelfTest` 34 项 —— 请求格式、定长/chunked、大数组流式、
  retcode/HTTP 错误、keep-alive、路径前缀、退避策略；KEmulator + Cloudflare 命名隧道实测：
  启动后同时存在 HTTP/WS 两条 ESTABLISHED，HTTP 侧拉到 34 群/23 好友，WS 侧继续收事件
- **不做 SSE**：事件已经有 WS；真要纯 HTTP 再另说。

## 8.3 会话缓存与挂起

```
src/com/qq/client/model/Conversation.java   key/time/unread/lastSeen/preview 的行编解码
src/com/qq/client/store/Rms.java             STORE_CHATS = j2qq_chats
```

- `get_login_info` 确认 self_id 与 RMS 的 `j2qq_self` 一致后，`EVT_LOGIN_OK` 的 UI 分发才 `loadCached()` 恢复会话列表；确认前不显示旧缓存也不允许发送。点进去再拉历史
- 冷启动近似：`get_recent_contact`（非标准扩展）的最后消息时间 > 本地 `lastSeen`
  → 画红点 `hasNew`，**不是准确未读数**；接口不支持时静默忽略。
- **SnowLuma 限制**：它的 `get_recent_contact` 是明确的占位实现（源码 `extended.ts`
  2733-2758 恒返回空数组，注释说明缺 QQ 内核快照，不能据此判断真实会话）；因此在该
  协议端上，冷启动只能显示 RMS 里上次保存的会话，发现不了从未缓存过的新会话。
  NapCat 等实现了该扩展的协议端仍可按原逻辑合并最近会话。
- 首次完整加载成功后 `fullLoaded=true`；重连/挂起恢复只发 `get_login_info` 探活，
  self_id 没变就跳过状态/版本/列表/分组
- 设置「后台保持连接」默认开；关闭后 `pauseApp` 断开，`startApp` 重连（仍走轻量探活）
- RMS 读写加了一把进程内锁：保存线程各自 new，同一个 RecordStore 并发写会互相踩
- 验证：`ConversationSelfTest` 10 项（字段往返、预览压单行、空预览、坏行、hasNew 持久化）；
  `check.bat` 共 278 项
- **限制**：OneBot 11 没有未读接口；切后台期间若进程被杀，只能得到“有新消息”近似；
  消息正文不持久化

---

## 8.4 历史分页

```
get_group_msg_history / get_friend_msg_history 同时传 message_id 和 message_seq
实测协议端认 message_id、忽略 message_seq；拿 seq 当 id 传会返回空
```

- 初始一页不传游标，取最近 20 条；往上翻一页 50 条；按 time 升序重排
  （私聊响应的 message_seq 不保证单调）
- 往上翻：传当前最旧一条的 `message_id` 和 `message_seq`（各自真实值，**不强相等**）；
  seq 确实缺失时才按 id 解析兜底；响应包含游标本身，按 `message_id` 去重
- 实测：两个都带 → 正常取到更早页；只带 id → 正常；只带 seq → 被忽略（返回最新页）；
  id=seq → 返回空。所以两个参数的数值必须各自真实
- 翻页返回量 < 50 视为没有更早的了；到顶部**松手后安静 250ms** 才请求，
  一次手势最多一页，`loadingOlder` 防重入；不做固定 2s 冷却（不是协议端限流，
  只是避免快速滚动连续打链路）
- 这个动作天然串行，HTTP keep-alive 单连接已经够；不需要为了“省请求”改走 WS，
  WS 不会减少 action 数量，反而会和发送共用串行队列
- 插入更早一页时保留现有列表顺序（系统行不能被 time=0 排到最前）；前插后**保持旧
  `scrollPx`**（不能加新增页高度），旧首条才会停在原屏幕位置；满页但全重复时停止请求
- 打开聊天页时即使已有实时消息也请求首批历史并合并（按 message_id 去重），失败下次
  打开可重试；打开前已有未读则首批历史不能丢
- 不持久化消息正文；重启后仍靠历史接口回填

## 8.5 收藏表情

- 硬编码 QQ 原生表情已删除：它显示的是 `:)` 之类文本，协议端回显却是 `[表情]`，
  自消息去重对不上，会重复一条；而且用户看不出实际表情。
- 收藏表情走可选扩展 `fetch_custom_face`（NapCat/LLOneBot 系；实测协议端 `retcode 0`，
  `data` 是图片 URL 字符串数组，`count` 控上限）。
- 发送时由**客户端**下载图片（自带 TLS 能取到 qpic），再以 `base64://` 放进 image 段。
  URL 直发试过：当前 SnowLuma 进程对 qpic/qlogo 的 fetch 全部 `fetch failed`（它自己的
  WebUI 头像代理也失败），所以不可靠；base64 是跨协议端最稳的路。
- URL 列表缓存到 RMS `j2qq_faces`；启动先显示缓存，完整登录后再刷新。
- 本地图片气泡文本统一为 `[图片]`，这样和协议端回显的 image 段文本一致，
  `message_sent` 去重不会再重复。
- 不支持 `fetch_custom_face` 时面板为空，不做假表情兜底。

## 8.6 图片加载池与 park/resume

- 通用机制：`StepJob`（`step/isDone/result/close`）+ `StepPool(workers, slowMs, slowBps, maxParked)`。
  固定 worker 共用 FIFO；任务首次被拿到时 `open()`，之后每次 `step()` 最多读 4KB；
  若单块耗时 >=slowMs 且速度 <slowBps，就挂回队尾（park）；超过 maxParked 时淘汰最老的
  parked 连接（关闭并把 job 清空，之后重新 open），不无限攒半死连接。
- 三个池：`MEDIA_POOL(2,300ms,8192,4)`（HTTPS 媒体/群头像）、
  `AVATAR_POOL(2,300ms,8192,2)`（HTTP 用户头像）、`RAW_POOL(1,300ms,8192,2)`（loadRaw）。
  `HttpsJob` / `HttpJob` 实现 `StepJob`；群聊气泡头像用 `Message.senderId`；
  形状：群聊上下文圆形（透明 alpha 裁剪），私聊/好友/用户方形；回退首字同样分圆/方。
  `cache`/`rawCache` 有容量与估字节上限，`failed` 30s 过期、`pending` 共享等待者。群聊会话预览按 QQ 习惯显示 `发送者: 内容`
  （`ChatScreen.getLastPreview` 统一生成，实时/历史/缓存路径一致）。
- 连接/TLS 握手/响应头仍在 `open` 里阻塞（交给网络层，不做超时）；park 只在 `step()` 返回后
  发生，没数据时 worker 仍会被卡；不扫描 EOF，resume 时 read 返回 -1 才知道结束。
  没有 watchdog、没有 body 总超时（尽力而为）。
- 验证：`check.bat` 278 项（新增 VoiceSelfTest 8 项用 JDK stub 模拟）；
  图片加载需要真机/KEmulator 网络路径，未做离线单测；
  build 后需在 KEmulator 里实测媒体/头像加载与慢请求是否继续推进。

## 8.7 语音发送(JSR-135)

- 交互：`+` 换成一个自绘麦克风按钮。**短按麦克风**直接切到语音模式：输入框换成「按住 说话」条，
  `收藏` 按钮变 `键盘`（点它或返回键退出）。**长按麦克风**（>500ms）打开相册（`PickerScreen`）。
  按住语音条开始录音，松手发送；上滑超过 40px 变「松开 取消」；最长 60 秒（到点自动当发送处理）；上限 512KB。
- JSR-135 流程（`net/VoiceRecorder`）：`Manager.createPlayer("capture://audio")` → `realize()` →
  `getControl("RecordControl")` → `setRecordStream(ByteArrayOutputStream)` → `startRecord()` →
  `Player.start()`；停止时 `stopRecord()` → `commit()` → `Player.close()`。
  录音线程回调经 `Display.callSerially` 回 UI 线程；`voiceSeq` 丢弃退出后的迟到回调。
- 发送：`Session.sendRecord` → `Segment.recordSegment("base64://...")` 走 WS；
  SnowLuma 的 record 解析（`pickMediaSource` / `isInlineMediaSource`）认 `base64://`，
  并由自带 ffmpeg addon 转 SILK 后上传。
- 权限：jad 追加 `javax.microedition.media.control.RecordControl`。
- 边界：KEmulator 的 MMAPI 只有 `capture://image` / `capture://video`，没有 `capture://audio`，
  所以 KEmulator 里只能走 UI/错误路径，录音只能在带 JSR-135 实现（如 Nokia 700 的
  Java Runtime 2.3/2.5 声明支持 JSR 135）的真机上验；`VoiceSelfTest` 用 `tools/stubs` 的
  模拟 Player 只覆盖线程/生命周期。

---

## 8.8 全量检修（交接记录）

- **历史**：首批历史独立于 `msgs` 是否为空，实时消息先到也合并；前插视口改回保留旧
  `scrollPx`；无新增消息（满页重复）停止翻页。
- **回执/账号**：`Api.finish` 校验 `echo`，迟到/错配回执不确认当前请求；`Session` 在
  上游地址或 self_id 变化时清空账号缓存（`j2qq_meta` 记录归属）；WS 撤回成功后才改气泡。
- **模型/媒体**：群历史里 `user_id == self_id` 标为 `me`；`Segment.firstMedia` 同段取
  类型和引用；`Message.localId` 与协议 `id` 分离；图片/语音也有发送中/失败态；群缺
  senderId 用首字兜底，不拿群号当 QQ 头像。
- **缓存/内存**：RMS 单写线程 + 行快照 + 条数头（半份丢弃）；会话快照按时间保留最近
  300；每会话 500 条、最多 24 个活跃 ChatScreen；ImageLoader 等待者共享、失败 30s 过期、
  解码/原始缓存各约 2MB 上限；截断的 HTTP/HTTPS body 返回失败。
- **测试**：新增 Json 大整数、OneBot 群历史自身消息/媒体段配对、Api 错 echo、
  Conversation 坏键等断言；`check.bat` 278 项全部通过。
- **性能**：前插历史只对新增页做 `UI.wrap`，现有消息复用换行结果；会话缓存写盘
  在 500ms 窗口内合并；头像缩放缓存最多 96 项；消息标签页按时间做稳定归并排序（CLDC
  没有 `Arrays.sort` 可用）。
- **测试环境**：0-RTT 自签证书每次 `check.bat` 重新生成（只有 2 天有效期），避免隔天
  因证书过期误报。

## 8.9 第二轮独立复核后的修复

针对第二轮评审报告的 High/Medium 逐项处理：

- **账号/连接隔离**：`Session` 增加 `dataEpoch` 和 `selfVerified`；WS listener、HTTP 回调、异步发送回执按代次丢弃旧结果，WS listener 还比较 `holder[0] == ws`。`QQMidlet.startApp` 不再先 `loadCached()`；只有 `get_login_info` 的 self_id 与 RMS self 一致时才在 UI 分发 `EVT_LOGIN_OK` 里恢复缓存，不一致走 `EVT_ACCOUNT_RESET`。发送入口在 `!selfVerified` 时拒绝。清库改为先写 `j2qq_invalid`、最后删 `j2qq_self`，中断后 `prepareCache` 续清。
- **发送对账**：`Api.readEnvelope` 不再边读 data 边喂 Sink，而是先读完整信封；`finish` 在 echo 必须等于当前请求之后才把 data 交给 Sink（空 echo 也不放行）。`ChatScreen` 删除按文案/时间窗认领气泡的逻辑；回显先到作为独立消息，`markSent` 用 localId + message_id 合并并删除重复气泡。
- **历史**：首批历史与实时消息按 time 稳定合并（B 先到、历史 A/B/C 不再变成 A/C/B），系统行保持相对位置；500 条窗口满时 `maybeLoadOlder` 明确停（不再前插后被 trim 掉、游标原地打转）；历史请求带 ticket，旧 ChatScreen/旧请求的迟到回调不再命中同键新页面。
- **存储/已读**：`Conversation` 行增加可选第 6 列 hasNew 并兼容 5 列旧行；`addMessage` 返回是否真的插入，重复入站不再加未读；`clearAccountData` 的失效标记见上；同类排队保存只留最新快照、好友/群先按 4000 上限截断再序列化。
- **媒体/并发**：`ImageLoader` 的 cache/rawCache/pending/failed 与预算记账统一受 `LOCK`，回调在锁外通知；新增 `decodeImage`（解码前读 JPEG/PNG/GIF 头，像素上限 524288），气泡/全屏/本地图统一走它。`HttpsJob` chunked 解析在块头/块数据/CRLF/trailer 遇到 EOF 一律 `truncated`，读到终止块+trailer 才算成功。
- **UI 小项**：撤回确认后 `recalcTotals` 更新行高与滚动范围；图片/语音失败文案不再承诺点击重发；`AvatarView` 去掉永久的 attempted，先查缩放缓存；`trimChats` 用 `UIManager.containsScreen` 保护整个界面栈。
- **检查**：`check.bat` 278 项全部通过（Api 34、Conversation 10）；新增错 echo 不污染 data、空 echo 不放行、hasNew 往返等断言。

## 8.10 长按撤回与 @ 提及（本轮）

- 撤回菜单改成长按自己消息才弹；短按不再弹。
- 长按他人头像把 `@昵称 ` 放进输入框；`Segment.textWithMentions` 按 token 边界匹配后组 `at` 段（id 来自 `Message.senderId`；id 无效时普通文本）。`OneBotSelfTest` 覆盖混合段/只有 at/前缀不误命中。
- `check.bat` 278 项。

## 8.11 全屏 GIF 的原生尝试

- `NativeGifPlayer` 只在全屏看图里尝试 `Manager.createPlayer(InputStream, "image/gif")` + `VideoControl.initDisplayMode(USE_DIRECT_VIDEO, display)`；按源尺寸等比放进屏幕，不放大，循环播放。
- 不支持/失败时关闭 Player，保留首帧，并在全屏底部黑条灰字显示“本机不支持 GIF 动画，显示首帧”（不弹窗）。聊天列表不自动播，图片气泡左下角有半透明灰底 `GIF` 小角标。
- `GifSupportSelfTest` 校验 GIF87a/GIF89a 魔数，共 4 项；总断言 278。KEmulator 的 MMAPI 只支持音频/视频路径，无法实测原生 GIF；真机待验。

## 8.12 消息能力与操作调研

- 新增 [docs/message-capabilities.md](docs/message-capabilities.md)：记录一条 OneBot 消息帧能拿到的字段、当前 `Message` 的保留/丢弃、单条菜单与多选模式矩阵、客户端转发与 `get_msg` 兜底方案。该稿为调研/设计，未实现。

## 8.13 消息模型 M1–M5（本轮）

- 新增 `Message.rawSegments`：直接保留 OneBot `message` 段数组，解析后不再丢 reply/at/face/多图等原始段；单条最多 32 段，超限置 `rawSegmentsTruncated` 交给后续 `get_msg` 兜底。
- `Message` 增加 sender 快照（nickname/card/role/level/title，私聊也带）、事件级元数据（sub_type/message_type/raw_message/font/message_format、匿名三字段）。`sender` 显示字段的群聊限定不变。
- `addMessage`、`mergeEcho`、`markSent` 的合并路径通过 `Message.fillMetaFrom` 补齐原始段和元数据，不覆盖本地文本/已有显示字段。
- `OneBotSelfTest` 新增 16 项断言（解析 5 段、sender 快照、匿名、截断、fillMetaFrom），总断言 294；`check.bat` 通过。

## 8.14 标准消息读取动作 A1–A2（本轮）

- `HttpApi` 新增 `getMsg(message_id)`（A1 兜底）与 `getForwardMsg(id)`（A2 包装）两个标准只读动作；`message_id` 能转 long 时发数值，否则保留字符串（`putMessageId` 统一历史接口与新动作）。
- A2 当前只做了 action 包装，合并转发内容解析/展示仍待 I8/R5；A1 也待转发功能接入调用点。
- `HttpApiSelfTest` 新增 5 项断言（两个动作的请求行/参数、回调），HttpApi 34 项，总断言 299；`check.bat` 通过。

## 8.15 消息交互 I1 / I4 / I5（本轮）

- 长按任意正常/失败消息打开通用菜单（openMessageMenu）：引用、保存图片/文件、用系统打开、重新发送、撤回按类型与可用性组成；菜单动作改成 action id 数组，不再靠 menuMode 矩阵。
- 引用回复（I4）：输入栏上方增加预览条和侧边取消，发送时把 Segment.replySegment 放在消息段数组最前；返回键也可取消引用状态。
- 撤回失败（I5）：EVT_SYS 在 Session.dispatch 里接 UIManager.alert；删除原先重复的断线 EVT_SYS（断线仍由 EVT_BYE 弹窗）。
- 自测：OneBotSelfTest 加 reply 段 2 项（OneBot 99），总断言 301；check.bat 通过。未做多选/转发等留待后续。

## 8.16 多选模式 I2（本轮）

- `ChatScreen` 增加 `selectionMode` 与选中集：菜单「多选」进入，消息出现勾选框，点按切换；标题显示「已选 N 项」，底部输入栏替换为选择态底栏（当前为「退出多选」），返回键与底栏都能退出。
- KEmulator 实测：长按菜单可见「多选」，进入后勾选计数 1→2，底栏退出恢复输入栏。
- I3 的操作按钮还未接入，留待 I6–I10；总断言仍 301，check/build 通过。

## 8.17 转发 I6 / I7（本轮）

- 新增 `ForwardPickerScreen`：复用 `session.friends` / `session.groups` 列好友和群，选中后回调目标 key 并返回。
- 新增 `Session.sendRawSegments`（无本地气泡发送，回执在 WS 线程）与 `requestMessageById`（HTTP get_msg 兜底）；`ChatScreen` 增加逐条转发状态机：按消息列表顺序发送，rawSegments 缺失时 get_msg 解析，每条报进度，结束/失败汇总弹窗。
- 选择态底栏现为「逐条转发 / 退出」；KEmulator 实测可进入目标选择页，不实发（避免打到真实会话）。I3 其余按钮待 I8/I9。
- 无新增断言；总 301；check/build 通过。

## 8.18 合并转发 I8（本轮）

- `Segment.nodeSegment(user_id, nickname, content)` 构造标准 `node` 段；`EventParser` 现在为所有消息（含私聊）保留 `senderId`，用于 node 的 user_id。
- 多选底栏增加「合并转发」；与逐条共用 rawSegments/get_msg 解析路径，逐条收集 node 后一次发送 node 数组。任一条缺原始段即中止并提示，不发半截。
- `OneBotSelfTest` 新增 5 项（node 类型/user_id/nickname/content 引用、私聊 senderId），OneBot 104，总 306；check/build 通过。
- 未实发验证协议端是否接受 node 数组（V2）；I3 其余按钮、I9/I10 待续。（后续 V2 已补：私聊与授权测试群实测通过）

## 8.19 多选框位置修正（本轮）

- 勾选框从左侧头像槽改到屏幕最右侧固定列（w-26）；左侧头像保持可见，不再被覆盖。
- 选择态下己方气泡整体左移 24px，maxBubbleW 同步减 24 并重排现有折行，退出时恢复；KEmulator 实测勾选框在右侧、己方气泡左移。

## 8.20 多选保存与进度汇总 I9 / I10（本轮）

- 多选底栏增加「保存到手机」：按选中顺序逐条 `ImageLoader.loadRaw` → `FileUtil.saveImage`，标题右侧显示「保存 N/M」，结束时弹窗汇总成功数与最多 3 条失败原因（超过用 ... 省略）。
- 转发与保存的失败原因都保留原始错误文本（协议端报错/下载失败/无媒体/保存失败），不吞错；单条失败不中断队列。
- 多选底栏变为四键：逐条转发 / 合并转发 / 保存到手机 / 退出。未新增断言；总 306；check/build 通过。

## 8.21 收藏/精华尽力而为与 JSR-75 权限（本轮）

- B1/B2：`Session.createCollection` / `setEssenceMsg` 直接调 `create_collection` / `set_essence_msg`，不做能力探测、开关或权限预判；成功/失败都走 `EVT_SYS` 提示，失败文案保留协议端原文。单条菜单新增「收藏」「设为精华」（精华仅群聊且消息有 id）。
- 多选底栏补齐 5 键：逐条转发 / 合并转发 / 保存到手机 / 收藏 / 退出；多选收藏逐条发 `create_collection`，标题右侧显示「收藏 N/M」，结束汇总成功/失败（与保存同一套错误格式）。
- V1：`tools/make-jad.ps1` 的 MIDlet-Permissions 补第 5 条 `javax.microedition.io.Connector.file`；`build.bat` 生成的 jad 已验证包含。
- 总断言 306；`check.bat`、`build.bat` 通过。

## 8.22 引用条 R1（本轮）

- 收到的消息若 rawSegments 首部带 reply 段，在气泡顶部画引用条（引用发送者 + 文本预览）；`msgHeight` 同时加上引用条高度。
- 点击引用条按 reply.id 在当前 msgs 中找原消息并滚动居中；找不到时引用条显示「已不在窗口」、点击不跳。
- 新增 `Segment.replyId` 断言 1 项（原 rawSegments 里 reply id=999），OneBot 105、总 307；check/build 通过。

## 8.23 富渲染 R2/R4/R5（本轮）

- R2：新增 `FaceMap`（NapCat face_config.json 的 329 条系统 face id→名称），`Segment.toText` 的 face 段优先显示名称，未知 id 回退 `[表情]`；原段仍在 rawSegments 可原样转发。
- R4：群聊发送者行在名字后追加角色（群主/管理员）、群头衔、`Lv` 等级；role/level 颜色按客户端映射表。
- R5：share/music 输出带标题摘要；json/xml 输出 `[卡片:摘要]`；匿名消息在 sender 行用「匿名:名称」，匿名 senderId 清零不信 sender。
- `OneBotSelfTest` 新增 7 项（FaceMap 3、匿名 2、特殊段 3 中扣除改旧断言净增 7）；OneBot 112、总 314；check/build 通过。

## 8.24 A2 / R3（本轮）

- A2：`Segment.forwardId` 从 rawSegments 的 forward 段取 id，`Session.requestForwardMsg` 走 HTTP `get_forward_msg`；点聊天记录卡片后 `EventParser.forwardEntries`（兼容 `data.message` / `data.content`）生成条目，`ForwardViewScreen` 按条绘制头像、名称、时间和正文。带 forward 段的气泡显示为「聊天记录」卡片。
- R3：EventParser 在多图 message 上建 `Message.mediaParts`（最多 4 槽）；ChatScreen 纵向排列媒体槽、逐张懒加载 `ImageLoader.load` 并缩放；单图路径保持不变。
- 自测：forwardId/forwardEntries/imageUrls/mediaParts 共 10 项，OneBot 122、总 324；check/build 通过。

## 8.25 V2 协议联动实测 / V3 收尾

- V2（私聊+群聊): 私聊向测试账号发二节点数组 `send_private_msg`，协议端返回 ok；随后 `get_msg` 返回 1 段 `forward`，`get_forward_msg` 返回 2 个 `node`；对刚发送消息与历史消息各做一次 `get_msg`，均能取回。之后在授权测试群发 1 条 `send_group_msg` node 数组，返回 ok，`get_msg` 同样返回 `forward`，`get_forward_msg` 返回 2 个 `node`；未发更多消息。
- V3: rawSegments 保留、fillMetaFrom 合并、nodeSegment 组装的纯逻辑测试已存在；本轮补 forwardEntries/imageUrls；ApiSelfTest 新增 send_group_msg node 数组请求形状 4 项。断言 332。

## 8.26 嵌套聊天记录（含 multimsg 卡片）

- `ForwardEntry` 增加 `nested` / `nestedTitle`；EventParser 递归扫描 node content 里的 `node`/`forward` 子段，最多展开 3 层。
- 正文用 `Segment.toTextForForward` 跳过嵌套卡片段，避免把 `[聊天记录]` 混进外层文字。
- `ForwardViewScreen` 在每条记录下画嵌套卡片（标题 + 条数），点击继续 push 新页；node/forward 直接展开，`json` 的 `com.tencent.multimsg` 卡片提取 `meta.detail.resid` 后再请求 `get_forward_msg`；XML `viewMultiMsg` 卡片解析 title/summary，m_resid 为空时明确提示协议端未提供可展开内容。4+4+4 项断言；当前 OneBot 143、总 355（详见 8.27）。

## 8.27 独立评审修复（本轮）

- Blocker：javac 8 的 `StringBuilder` 常量池引用在 49 个 class 中出现，`ClassFixer` 统一重写为 `StringBuffer`，`ClassCheck` 拒绝 `StringBuilder/CharSequence/Appendable/Iterable/HashMap/concurrent`；KEmulator 可启动列表。
- High：`ListView` 现在把松手坐标传进 `release`，按下和松手共用行命中（排除边框/列表外），跨行、横移、空白都不触发；转发选择页显示好友/群号。
- High：`Api.call` 的运行检查与入队同锁，`Pending.settled` 保证只有第一个结算者能回调，stop/发送异常/超时/响应竞态不重复结算；转发选择页打开时记录 epoch，确认和发送前复查 epoch、消息仍在窗口且 `ST_NORMAL`，合并转发遇到失效项中止；`get_msg` 长消息直接取 `message` 数组。
- Medium：转发记录页卡片按实际矩形命中、迟到响应先校验当前页；引用支持负编号、回显后重算高度、重发保留 reply/at；多选集随裁剪/撤回清理；转发不标记目标已读；多图按槽打开/保存，命中缓存也走后台写盘，离页使在途缩略图失效并释放；同条记录内联子树与资源卡片并列显示；混合正文与多图共存；合并转发在选择页前和确认时都做 50 条预检；选择底栏绘制/命中共用 ceil 边界；未知长度响应 drain 失败不再 done(true)；rawSegments 被字符预算裁掉时 reply/forward/多图说明仍保留。
- 补充（评审第二轮）：`ClassCheck` 把 `java/math/` 设为硬失败；`Session.disconnect()` 调用 `markAllPendingFailed()`，普通待发气泡不再永久发送中；`ListView`/`RowList` 记录横向拖动；聊天页顶层转发卡片按卡片矩形命中；单条多图保存按全部图片槽展开。
- 测试：OneBot 143、Api 44、总数 355；`check.bat`/`build.bat` 通过，jar 约 386KB。
- BigInteger：TLS 使用 `com.qq.client.tls.BigInteger`，vendored 自 Bouncy Castle Java ME 版本（MIT 风格，见 `THIRD_PARTY_NOTICES.md`）；不依赖 `java.math`。`ws` 不受影响，真机 `wss` 仍需握手验证。
- 已知边界：`get_forward_msg` 有 1MB HTTP 响应体硬上限，解析后仍先物化再限 50 条；`rawSegments` 限顶层 32 段且整树约 32K 字符；多图每条约 4 个缩放图槽且按视口加载、离开聊天页释放；`HttpApiSelfTest` 的参数由正式 `getMsgParams`/`getForwardMsgParams` 生成，传输仍走 exchange 直测。

## 8.28 资料页重排（本轮）

- `ProfileScreen` 改为卡片式布局：顶部浅蓝渐变区 + 身份卡（80px 头像、浅蓝光晕/白色相框、居中昵称、QQ/群号胶囊），下方字段卡。
- 字段卡按真实返回分列：个人资料为 QQ 号 / 性别 / 年龄 / 等级四行；群资料为群号 / 群成员两行，`max_member_count > 0` 时画成员占比进度条。
- 标题按对象显示「个人资料 / 群资料 / 我的资料」；长昵称按实际字宽截断，避免压到胶囊；错误信息用可折行状态卡显示。
- 从「我的」页用自己的 key 打开资料页也识别为 self（原先只认 `key == null`），因此标题正确且隐藏发消息按钮。
- KEmulator 360×640 与 480×800 实测自己的资料、好友资料、群资料三页；`check.bat` 355 项与 `build.bat` 通过（jar 398125 bytes）。

## 8.29 资料页扩展：群成员宫格与真实字段（本轮）

- 新增 `GroupMember` 只读模型(`get_group_member_list` / `get_group_member_info` 的 user_id/nickname/card/role/title/level/join_time；群名片优先显示；角色映射群主/管理员/成员)，并在 `OneBotSelfTest` 加 6 项解析断言。
- `HttpApi` 增加 `get_group_member_list`(Sink 流式，资料页只留前 15 个)、`get_group_member_info`、`get_group_file_system_info`、`get_profile_like`；`HttpApiSelfTest` 增加 9 项请求行/参数/成功断言。
- `Session` 增加 `EVT_GROUP_MEMBERS` / `EVT_GROUP_MEMBER_INFO` / `EVT_GROUP_FILES` / `EVT_PROFILE_LIKE`，都带 dataEpoch 检查；所有扩展动作失败只发失败事件或直接忽略对应行，不拿 0/占位数据冒充成功。
- `ProfileScreen` 改为可滚动页面(标题栏与操作按钮固定，触摸拖动/上下键；内容超出时显示细滚动条)：
  - 群资料顺序改为「身份卡 → 群成员头像宫格 → 群资料字段」，宫格 5 列、最多 15 人，点成员继续打开带群上下文的成员资料；360×640 下第三行昵称与按钮之间留出可读空间。
  - 群字段：群号 / 群成员进度 / 群备注 / 群公告(`group_memo`) / 群简介(仅非空) / 建群时间 / 群等级(>0) / 全员禁言 / 群文件统计；group_info 扩展字段缺失时不生成行。
  - 个人字段：QQ 号 / QID / 名片赞 / 性别 / 年龄 / 等级 / 会员(仅在协议端报告 VIP 时) / 个性签名 / 状态 / 注册时间；从群聊打开成员时再追加群角色 / 群名片 / 群头衔 / 群等级 / 入群时间。
  - 标题按来源显示「群资料 / 个人资料 / 群成员资料 / 我的资料」；从「我的」页用自己 key 打开也识别为 self，并隐藏「发消息」。
  - 从成员资料返回时保留已加载数据和滚动位置(再次打开页面/刷新才重置；左软键「刷新」重新拉取)。
  - 隐私：只读取上述展示字段，不读取/展示 phone_num、email、地区等；所有长文本按实际字宽截断，错误用可折行状态卡显示。
- SnowLuma 2.4.2-node 只读探测结果(本轮，不写回协议端)：`get_group_info` 已返回 group_remark/group_memo/group_create_time/group_level/group_description/group_all_shut；`get_group_member_list` 48 人群返回 card/role/title/level/join_time；`get_group_file_system_info` 返回 file_count/limit_count；`get_profile_like` 的 voteInfo.total_count 作为「名片赞」。`_get_group_notice` 与 `get_essence_msg_list` 当前上游返回 TLS protocol alert，未接公告列表/精华区；`get_group_album_media_list` 缺 album_id，未接相册。
- 测试：OneBot 149、HttpApi 43、总 370；`check.bat` 与 `build.bat` 通过；jar 412437 bytes，220 个 class 全为 v48，无 MethodParameters/CLDC 禁用引用。
- KEmulator nnmod 2.22.1 + SnowLuma 2.4.2-node 实测：360×640 与 480×800 的群资料、群成员资料、好友资料、自己的资料；群成员宫格点击、上下键滚动、封面/按钮固定布局均走通。

## 8.30 消息置顶与免打扰（本轮）

- `Conversation` 增加 `pinned` / `muted`，随会话 RMS 行保存为可选的第 7/8 列；`fromLine` 兼容旧 5/6 列行并默认 false。
- `Session` 增加 `isPinned` / `isMuted` / `setPinned` / `setMuted`，切换后调用 `saveChatsLater()`；落盘上限 300 时置顶会话优先保留，其余仍按时间倒序。
- 消息列表长按会话行 500ms 弹出菜单：「置顶聊天/取消置顶」「消息免打扰/取消免打扰」「取消」。长按只对消息列表开启，好友/群列表仍保持原行为。
- 置顶：`MsgTab` 排序键先比较 `pinned`，置顶组内仍按最新时间倒序；行底色使用 `UI.C_PIN_BG` 轻微加深。置顶切换后列表回到顶部，让用户看到结果。
- 免打扰：未读仍累加但 `Conversation.unreadContribution()` 返回 0，`Session.totalUnread()` 据此排除；行内原本的红色数字角标/红点改为单个灰点。取消免打扰后未读和 tab 总数恢复。
- 测试：`ConversationSelfTest` 增加 pinned/muted 往返、旧 6 列兼容、免打扰计数恢复共 5 项；Conversation 15、总数 375；`check.bat` / `build.bat` 通过；jar 414036 bytes。
- 置顶/免打扰是本地会话设置，不调用 OneBot（没有对应标准动作），也不跨设备同步。
- KEmulator nnmod 2.22.1 实测：长按打开菜单、置顶后跳到列表顶部并显示加深底色、免打扰后红色角标变灰点且底部总数排除该会话、重启后置顶/免打扰状态从 RMS 恢复。

## 8.31 语音播放（本轮）

- 修正此前“语音只发送/占位”的记录：J2ME 的 JSR-135 MMAPI 支持 `Manager.createPlayer(InputStream, contentType)`；KEmulator nnmod 的 PlayerImpl 有 `audio/amr`、`audio/x-amr`、`audio/wav`、`audio/x-wav`、`audio/mpeg` 分支。之前是功能未实现，不是平台没有路径。
- `Message` 新增 `recordRef`（`Segment.recordRef()`，取 record 段的 file，退 file_id）；`EventParser` 填充，`fillMetaFrom` 在同编号回显时补齐。
- `Base64.decode` 新增（RFC 4648 标准字母表，支持换行/空白与 padding）。
- `HttpApi.getRecordParams/getRecord` 新增 `get_record` 扩展请求；`Session.requestVoiceAudio` 通过 HTTP 线程拿 base64，解码后 `postEvent(EVT_VOICE_AUDIO)` 回 UI。`out_format` 由 `VoicePlayer.chooseOutFormat()` 按 `Manager.getSupportedContentTypes(null)` 选择 `amr` → `wav` → `mp3`，无查询结果默认 amr。
- `VoicePlayer` 在独立线程创建播放器：`Manager.createPlayer(new ByteArrayInputStream(data), contentType)` → `realize()` → `prefetch()` → `start()`；用 `PlayerListener` 接收 END_OF_MEDIA/STOPPED/ERROR。`stop()` 与代次递增用于取消，迟到回调丢弃。`ChatScreen.onHide()` 与 `onConnectionLost()` 停止播放。
- 失败回退：`get_record` 失败时用 record 段的 `url` 直链，`ImageLoader.loadRaw` 取字节后按魔数识别 AMR/WAV/MP3；SILK 或未知格式弹「语音播放失败」并说明可能是未转码 SILK，不把坏数据交给播放器。
- UI：`MEDIA_VOICE` 画成固定 112px 语音条（播放三角/停止方块 + 四根波形 +「语音/加载中/播放中」），放在原气泡内；点按开始，播放中再点停止。`paintVoiceBar` 负责状态，`voicePlaySeq` 丢弃切歌/离页后的迟到结果。
- 测试：`JsonSelfTest` 增加 Base64 decode 2 项（Json 47）；`HttpApiSelfTest` 增加 `get_record` 参数 2 项（HttpApi 45）；`VoiceSelfTest` 增加格式识别/优先级 8 项（Voice 16）；`OneBotSelfTest` 增加 recordRef 2 项（OneBot 151）。总断言 389，`check.bat` / `build.bat` 通过；jar 424999 bytes，232 个 class 全为 v48，无 MethodParameters/CLDC 禁用引用/内置 javax/microedition。
- KEmulator nnmod 2.22.1 + SnowLuma 2.4.2 实测：发送 1 秒测试语音后，聊天页显示语音条；点击后显示「加载中」→ 日志出现 `[MEDIA] createPlayer ... audio/amr` → 播放结束自动回到「语音」，无异常；SnowLuma 日志确认 `get_record` 请求 `out_format=amr`。KEmulator 的 MMAPI 录音仍不可用（无 `capture://audio`），真机录音待验。
- 真机注意：JSR-135 是可选包，音频解码器由厂商提供；不同设备可能只支持 AMR/WAV/MP3 的一个子集，`chooseOutFormat` 会按设备报的 supported content types 选择。

## 8.32 消息提示音与音量滑条（本轮）

- `Settings` 新增 `notifySound`（默认 false）与 `notifyVolume`（默认 60，0–100）；`j2qq_upstream` 行扩展为第 4/5 列，旧三列行读取时默认提示音关闭/音量 60，不破坏已有连接配置。
- `SettingsScreen` 新增两行：「消息提示音」（点击开/关）与「提示音音量」（0–100 自绘滑条，按下/拖动/松开都生效，松开时 `Settings.save()`，非触摸区点击不误触）。关掉提示音只停止发声，不重置音量；再次打开沿用上次滑条值。
- 添加 `net/NotifyTone`：使用 JSR-135 `Manager.playTone` 播 C5→E5 两音（约 0.4 秒），300ms 内多条消息只响一次；音量 0 直接跳过。`Session.dispatch` 只在实时收到 `!m.me` 且 `added` 的消息时触发；历史回填、自己发的消息、撤回/系统行不响。没有 JSR-135 tone 的设备静默失败。
- 新增 `NotifyTone.clampVolume` 并补 2 个边界断言；Voice 18、总 391；`check.bat` / `build.bat` 通过；jar 427854 bytes，234 个 class，均 ≤48，无 MethodParameters/CLDC 禁用引用/内置 javax/microedition。
- KEmulator nnmod 2.22.1 实测：旧 RMS 首次打开设置显示提示音「关」、音量 60%；拖动滑条到 22% 后显示「22%」；点击提示音变「开」并弹确认；重启 MIDlet 后设置页仍显示「开 / 22%」，确认第 4/5 列持久化；随后恢复为「关」。KEmulator 日志出现 `Get class com.qq.client.net.NotifyTone`，说明收到的实时消息触发了提示音路径；实际声音大小取决于模拟器/设备，未用仪器测量。

## 8.33 输入栏 + 与图片选择入口

> 后续 8.34 把 `+` 改为「图库/拍摄」小抽屉；以下 8.33 保留第一次加入 +` 的过程记录。

- 用户反馈输入栏缺少明显的相册入口；检查后确认图片发送链路本来就有，但入口藏在长按麦克风，且 `PickerScreen` 叫「选择文件」并列出视频（视频没有发送链路）。
- `ChatScreen` 在发送按钮右边新增 `+` 按钮（28×34，发送按钮收窄为 46，输入框宽度相应减少）；`+` 与长按麦克风都打开同一个图片选择页。`voiceMode` 下 `+` 与输入框/发送一起隐藏，选择模式不绘制输入栏。
- `PickerScreen` 改标题「选择图片」并只列图片；`FileUtil.list` 不再列视频，避免选到视频后发送失败。`FileUtil.isVideo` 暂留但当前无调用。
- 验证：`check.bat` 391 项全过；`build.bat` 通过，jar 428662 bytes、235 个 class；KEmulator 中打开聊天页确认 `+` 与发送并排显示，点击 `+` 进入「选择图片」页。KEmulator 的 JSR-75 文件系统没有相机/相册目录（显示“没有找到可用的图片目录”），所以图片实际选择仍需真机或挂载了相册目录的 J2ME 环境；相机拍照发送尚未实现。

## 8.34 图库/拍摄小抽屉与相机快照

> 后续 8.35 已用 CameraScreen 取代无预览快照；以下保留 8.34 的过程记录。

- 按用户要求，`+` 不再直接跳相册，而是在输入栏上方弹出右侧小抽屉（132×90，覆盖在消息区底部）：第一行「图库」、第二行「拍摄」。点抽屉外、按返回或进入语音模式会关闭；图库按钮打开原来只列图片的 `PickerScreen`，拍摄按钮走 `CameraCapture`。
- `CameraCapture` 在独立线程：`Manager.createPlayer("capture://image")` → `realize()` → `VideoControl.getSnapshot("encoding=jpeg&width=320&height=240")`；若首次快照失败，退到 `initDisplayMode(USE_GUI_PRIMITIVE, null)` 再取一次。返回的 JPEG 大于 400KB 则直接失败；成功后复用 `ChatScreen.sendPickedImage` 发送。无摄像头/无 VideoControl 时弹「拍照失败」，不伪造图片。
- JAD 新增第六条权限 `javax.microedition.media.control.VideoControl.getSnapshot`；`tools/make-jad.ps1` 和文档的权限清单已同步。
- 验证：`check.bat` 391 项全过，`build.bat` 通过；jar 435813 bytes、243 个 class（均 ≤48，无 MethodParameters/CLDC 禁用引用/内置 javax/microedition）；jad 已包含第六条权限。
- KEmulator nnmod 2.22.1 实测：`+` 弹出小抽屉，顺序为「图库」「拍摄」；点「图库」进入「选择图片」页（模拟器没有相册目录所以为空）。`拍摄` 按钮只验证了显示和布局，未点击真实摄像头（避免采集用户画面）；KEmulator 自带 webcam 路径和真机快照路径都待有授权/真机时验证。
- 已知取舍：当前 `拍摄` 不显示实时取景，按下后直接取一张快照并发送；设备若要求先显示预览，首次/回退路径仍可能失败，后续可增加 CameraScreen。

## 8.35 相机页取景、拍照/录像确认与视频发送

- 按用户纠正，移除了无预览 `CameraCapture` 直拍。现在 `+` →「拍摄」会 push `CameraScreen`：`capture://video` 创建 Player 并用 `VideoControl.USE_DIRECT_VIDEO` 在 UIManager Canvas 的 `TOP_BAR..h-BOTTOM_BAR` 区域实时取景；失败时退回 `capture://image` 并禁用录像（提示“本机不支持录像”）。未预先打开相机页前不会抓拍。
- 交互：在取景区按下后，未满 350ms 松手 = `getSnapshot("encoding=jpeg&width=320&height=240")`；按住满 350ms = `RecordControl.setRecordStream` + `startRecord`，松手 `stopRecord` + `commit`；录像最长 60 秒、不设体积上限（到 60 秒自动结束并进入确认页，不自动发送）。`onHide`/返回/离开会释放 Player、隐藏视频层并作废挂起的按压定时器。
- 取景控件：顶部标题「拍摄」，底部左侧 X 取消回聊天、居中圆形快门（轻点拍照、长按录像、松手停止）、快门上方一行提示（轻点拍照 · 长按录像 / 录制中 / 本机不支持录像）；取景区本身也响应轻点/长按。闪光灯、画面比例、美颜、切换摄像头没有 JSR-135 通用接口，不做假按钮。
- 确认页：拍照后展示 JPEG，录像后用 Player + VideoControl `setLoopCount(-1)` 在取景区循环回放；两种确认页都是左上「< 返回」（回到相机取景，可重拍/重录）和右下「发送」。发送后返回聊天页；拍照走 `Session.sendImage`，录像走新增的 `Segment.videoSegment` + `Session.sendVideo`（`base64://`，不设体积上限），本地先插入 `[视频]` 发送中气泡。
- JAD 权限维持六条（新增的 `javax.microedition.media.control.VideoControl.getSnapshot` 已在 8.34 加入）；`RecordControl` 同样用于视频录像。
- 测试：`OneBotSelfTest` 增加 video 段 type/file 两项；OneBot 153，总 393；`check.bat` / `build.bat` 通过；jar 442744 bytes、245 个 class，均 ≤48，无 MethodParameters/CLDC 禁用引用/内置 javax/microedition。
- KEmulator nnmod 2.22.1 实测：进入「拍摄」后显示相机页（顶部「< 返回」、底部提示）；本机 KEmulator 的摄像头执行器不可用，页面落到「相机不可用」错误态，点左上返回可正常回聊天，说明相机页生命周期和错误/返回路径可用。取景、拍照/录像确认、视频回放与 video 段发送仍未在 KEmulator 实测（摄像头不可用且避免采集/发送真实画面），需要真机或带可用 webcam 的环境验证；协议端是否接受 `video` 的 base64 段也待实测。

## 8.36 WS 大字段流式发送基础设施

> 8.37 已把发送改成 32KB 分片并接入文件型录像；以下保留 8.36 的基础设施记录。

- 目标：把大文件字段（例如 `video` 的 `base64://`）从"先在内存里拼出整段 Base64 字符串，再 JSON.stringify 成整段 JSON"改成"算好帧长度、边读边编码、边掩码写出"，应用层不持有整段载荷。
- 新增 `net/StreamPayload`（原始字节源：`length()` + 分块 `read()` + 幂等 `close()`）、`net/StreamSender`（`sendTextStream(TextStream)`）、`net/TextStream`（`prefix + Base64(payload) + suffix` 的单线程流式视图，固定 3KB 原始块与 4KB Base64 输出缓冲，`Base64.encode(byte[],off,len,dst,dstOff)` 直接写 ASCII 字节，不经过 String/StringBuffer）。
- `Api` 新增 `STREAM_MARKER` / `streamRef()` 与 `callStream(action, params, sink, payload)`（及 Result 重载）。调用方把 `Api.streamRef()` 放进文件字段，`Api` 仍按原串行队列、echo、Sink 规则走；pump 时 `Json.stringify(req)` 只生成带短占位符的小 JSON，再以占位符切成 prefix/suffix，交给 `StreamSender`。发送期间 `Pending.sending=true`，看门狗不计响应超时；发送完成才重置 `currentSince`。占位符缺失/重复/传输不支持流式时明确失败。`Api` 在发送完成/失败/取消排队时调用 `StreamPayload.close()` 且只关一次（`streamClosed` 标记）；`reset` 只在当前未处于 sending 时关闭它。
- `WsFrame`：`header` 增加 long 长度重载（64 位长度完整写出）；新增 `writeStreamFrame(OutputStream, opcode, TextStream, maskKey)`，按 `TextStream.length()` 写一条 FIN=1 的文本帧，读一块掩码一块（4KB 缓冲），不再需要先准备整帧 byte[]。`OneBotWs` 实现 `StreamSender.sendTextStream`，与普通写帧共用同一把同步锁；流式帧中途写失败会立即 `closeSocket()`，不让下一条请求写进半截帧。
- 顺带修复 `WsFrame.Payload` 的掩码解码偏移：旧实现用 `remaining - got` 反推偏移，分多次 read 的大掩码帧会整段错位；现在按当前帧内已读字节数 `consumed` 取 key 相位，并在续帧重置。这是测试 50KB 流式掩码帧时暴露的既有 bug。
- 测试：`WsFrameSelfTest` 增加 50KB TextStream 流式帧 4 项（WsFrame 39→43）；`ApiSelfTest` 增加 callStream 走 StreamSender、占位符替换、Base64 完整、echo 回调、源关闭、缺占位符失败、非流式通道失败等 8 项（Api 44→52）；总断言 393→405。`check.bat` / `build.bat` 通过；jar 447488 bytes、248 个 class，均 ≤48，无 MethodParameters/CLDC 禁用引用/内置 javax/microedition。
- 尚未接入生产发送：`Session.sendVideo` 仍先用 `Base64.encode(byte[])` 拼整段字符串，`CameraScreen` 仍用 `ByteArrayOutputStream` 录像；下一步需要文件源 `StreamPayload`、落盘录像/播放器和 Session 的流式调用。此基础设施已经可被这些步骤直接使用。

## 8.37 客户端 WS 分片发送与录像落盘

- **WS 分片**：`WsFrame.writeFragment` 按 FIN/opcode 写单个分片；`OneBotWs.sendTextStream` 把 `TextStream` 切成 32KB 分片（首帧 TEXT FIN=0、续帧 CONTINUATION、末帧 FIN=1），每片独立掩码；分片之间释放对象锁，心跳/Pong 控制帧可在分片间通过 `writeFrame` 插入；`fragmentedSend` 期间禁止插入普通数据帧。分片中途失败会 `closeSocket()`，不留下半截消息让后续请求复用。
- **心跳实验**：真实 `OneBotWs` + 慢 OutputStream（每 4KB 等 10ms）发送 1MB 原始载荷（TextStream 1,333,383 bytes）。改动前 `sendTextStream` 3509ms，期间另一线程的 `writeFrame(OP_PING)` 在 501ms 发起后被堵 3029ms；改成 32KB 分片后发送 3935ms，Ping 在 503ms 发起只被堵 105ms，并在发送结束前 3327ms 完成。分片策略有效。
- **录像落盘**：`CameraScreen` 不再用 `ByteArrayOutputStream`：`RecordControl.setRecordStream` 直接接 `FileUtil.createTempFile("j2qq_", "3gp")` 打开的 `FileConnection.openOutputStream()`；确认页用 `FileConnection` 的 `InputStream` 创建 Player 循环回放；取消/返回/离页/录制异常都会停止并删除临时文件。发送时把文件 URL 交给 `ChatScreen` → `Session.sendVideoFile` → `FileStreamPayload`（按块读、关闭删除）→ `Api.callStream` → `OneBotWs` 分片发送。旧 `Session.sendVideo(byte[])` 保留为兼容入口，相机路径不再使用。
- **API 配套**：`Api.sendPrivateStream/sendGroupStream`；`FileStreamPayload` 实现 `StreamPayload`（JSR-75 `FileConnection`，`length()` 取自 `fileSize()`，`close()` 幂等并删除临时文件）；`FileUtil.createTempFile/deleteQuietly`。录像临时文件默认放在 `C:/Data/Others/`、`E:/Data/Others/`、`C:/`、`E:/` 中第一个可写目录；无 JSR-75 可写目录时录像明确失败，不退回内存。
- **部署提示**：客户端发送 32KB WebSocket 分片，协议端需接受 CONTINUATION，并按需调大入站消息/帧上限（SnowLuma 为适配器配置里的 `maxPayloadBytes`，默认 100 MiB，可配到 2 GiB）。这个上限按拼装后的整条消息算，不是分片大小；调大后仍受协议端 JSON 字符串实现限制（V8 约 512M 字符）。
- **真实协议端**：SnowLuma 2.4.2 接受分片；已用 Python 客户端把同一视频截出的 2 秒片段（1,068,841 bytes，Base64 1,425,124 bytes，拆 43 个分片）发送给 2085564820，返回 `message_id=595497121`。把 `maxPayloadBytes` 提到 2GiB 后重发完整 1.3GB 视频，SnowLuma 仍在入站动作阶段报 `Cannot create a string longer than 0x1fffffe8 characters`（V8 单字符串上限），说明分片和配置都不是最终瓶颈；该限制不属于客户端实现。
- **验证**：`check.bat` 405 项全过（WsFrame 43、Api 52）；`build.bat` 通过；jar 451599 bytes、249 个 class，均 ≤48，无 MethodParameters/CLDC 禁用引用/内置 javax/microedition。KEmulator 摄像头不可用，文件型录像/回放尚未真机实测；WS 分片与心跳穿插在桌面主线程实验中验证，未在 KEmulator 相机上执行。

## 8.38 聊天视频/音频播放（落盘后播放）

- 分类：`Message` 新增 `MEDIA_VIDEO`、`MEDIA_AUDIO`；`EventParser` 把 `video` 段归为视频，把带音频后缀（mp3/wav/amr/aac/m4a/ogg/flac/mid/midi）的 `file` 段归为音频，带视频后缀的 `file` 段归为视频；`Segment.Media` 补了原始 `name` 字段用于后缀判断。
- 气泡：`ChatScreen` 对视频/音频画「▶ 视频 / 音频」播放卡片，点按打开 `MediaPlayerScreen`；原有语音条、图片、文件分支不变。相机本地录像的气泡改为 `MEDIA_VIDEO`，`mediaUrl` 保留本地 temp 文件 URL。
- 下载：`MediaDownloader` 用平台 `HttpConnection` 处理 http://，用新增的 `HttpFetch.httpsDownload` 处理 https://（自带 TLS，Content-Length/chunked/EOF，4KB 搬运），直接写入 JSR-75 临时文件；不把整段媒体读进 byte[]。`FileUtil.createTempFile("j2qq_media_", "bin")` 创建临时文件。
- 播放：`MediaPlayerScreen` 先按魔数/后缀嗅探（`MediaType`，复用 `VoicePlayer.sniffContentType`，补 MP4/3GP/WebM/AVI/OGG/FLAC/MIDI/AAC 等），再用 `FileConnection` 的 `InputStream` 创建 Player；视频用 `VideoControl.USE_DIRECT_VIDEO` 放在顶栏/底栏之间，音频无视频层。顶部「< 返回」，底部「停止/播放/重播」；`PlayerListener` 处理结束/错误；退出时关闭 Player/流并删除远程下载临时文件。
- 本地录像回放：`Session.sendVideoFile` 改为 `new FileStreamPayload(fileUrl, false)`，不再在发送后删除相机临时文件；本地气泡用该 url 直接播放。旧的全局临时文件清理策略尚未补，后续需要统一处理。
- 测试与验证：`check.bat` 405 项全过；`build.bat` 通过；jar 467757 bytes、258 个 class，均 ≤48，无 MethodParameters/CLDC 禁用引用/内置 javax/microedition。KEmulator 实测：打开 XChen446 聊天可见视频卡片，点按可进入播放页（顶部「< 返回/视频」）；因 KEmulator 没有可写的 JSR-75 目录，页面显示「无法创建临时文件」，实际下载和播放路径未能在模拟器验证。`MediaDownloader` / `HttpFetch.httpsDownload` 只有代码与构建验证，未做真实 HTTP/HTTPS 媒体下载测试。

## 8.39 播放页「···」抽屉与消息上下文

- 上下文：`MediaPlayerScreen` 构造参数新增当前 `Message` 与 `Callback`（`onForward/onFavorite/onLocate`）；`ChatScreen.openMediaPlayer` 传入当前消息并实现回调：转发进入选择模式并打开 `ForwardPickerScreen`、收藏调用现有 `createCollection`、定位仅返回聊天页。
- 菜单：播放页右上角「···」打开底部 2 列 × 3 行抽屉（转发给好友/群、收藏、保存到手机、其他应用打开、定位聊天、取消）。打开菜单时视频层隐藏，关闭后恢复；返回键先关菜单再退页。
- 保存：`FileUtil.copyToSaved` 按 4KB 流式复制到 `C:/Videos/`、`E:/Videos/`、`C:/Data/Videos/` 或 `C:/Music/` 等持久目录；不整段进内存。`其他应用打开` 走 `platformRequest(原始链接)`；外部平台（QQ空间/微信/小红书等）不做假入口。
- 验证：`check.bat` 405 项全过；`build.bat` 通过；jar 473969 bytes、262 个 class，均 ≤48，无 MethodParameters/CLDC 禁用引用/内置 javax/microedition。KEmulator 实测播放页显示右上角「···」，点击后抽屉正常铺开；点「转发给好友/群」能返回聊天页并进入 `转发到` 选择列表（XChen446 在列表中），证明消息上下文接通。KEmulator 无 JSR-75 可写目录，下载/播放/保存到手机仍不能完成任务；收藏/定位/其他应用打开未逐项点验。

## 8.40 播放进度、上一/下一与倍速

- 进度：`MediaPlayerScreen` 底部新增时间显示 + 进度条；播放时每 200ms 用 `Player.getDuration()` / `getMediaTime()` 刷新；触摸/拖动进度条更新 `position`，松手用 `setMediaTime()` seek（设备不支持时提示「当前位置不支持跳转」）。停止时记录当前位置，恢复播放从该位置继续；播完置为 0 供重播。
- 播放列表：`ChatScreen.openMediaPlayer` 把当前会话里所有 `MEDIA_VIDEO`/`MEDIA_AUDIO` 且有 `mediaUrl` 的消息按原顺序收集成 `Vector`，把当前下标交给播放页；底部「上一/下一」按列表切换，切换时关闭旧 Player、删除旧临时文件、递增 `sourceSeq` 使旧下载回调失效，再开始新媒体。
- 倍速：从 `Player.getControl("RateControl")` 取得可选控制，支持时显示倍速按钮并循环 0.5x/1x/1.5x/2x；调用 `setRate()` 失败或设备无此控制时隐藏按钮并提示，不伪造。`RateControl` 已加入 `tools/stubs` 供编译。
- 文件系统：`FileUtil` 临时/保存目录补小写盘符兜底 `file:///c:/...`、`file:///e:/...`；KEmulator 的 JSR-75 盘符大小写敏感，补后 `createTempFile` 可用。HTTP 流式下载实测把 2 秒视频写入 1,068,841 bytes 临时文件（与源文件一致）。
- 验证：`check.bat` 405 项全过；`build.bat` 通过；jar 479282 bytes、264 个 class，均 ≤48，无 MethodParameters/CLDC 禁用引用/内置 javax/microedition。KEmulator 视频下载成功后，MMAPI 对该 MP4 播放失败，错误页显示进度条与「上一/播放/下一」；因此 seek、上一/下一实际切换、倍速的真实播放效果仍只能待真机验证；无 RateControl 时倍速按钮不显示。

## 8.41 空间动态只读阶段

- 入口：当时为「我的」→「空间动态」；§8.47 起已统一为底部「空间」标签 →「空间动态」，`MeTab` 不再保留 QZone 行。打开 `QzoneScreen`。
- 数据：`Session.requestQzone(action, params, Api.Result)` 统一转发 QZone 扩展 action；`QzoneParser` 把 `get_qzone_feeds` 转成 `QzoneFeedPage/QzoneFeed`，从 `get_qzone_msg_detail` 转成 `QzoneDetail/QzoneComment`。
- UI：好友动态每页 5 条，卡片显示头像/昵称/时间/正文/图片/点赞评论数；点卡片进详情，详情显示正文、图片和一级评论；忽略上游预渲染 HTML。`like_count/comment_count` 缺失显示「—」，无 `tid` 不请求详情。
- 测试：新增 `QzoneSelfTest` 16 项 schema fixture 断言（feeds、detail、msg_list、profile）；`check.bat` 总断言 421；jar 498560 bytes、280 个 class，均 ≤48，无 MethodParameters/CLDC 禁用引用/内置 javax/microedition。
- 验证：KEmulator 可从「我的」进入「空间动态」页；当前账号未连接时页面明确显示「尚未确认账号」。真实 QZone 数据仍被 cookie 超时阻塞：`get_qzone_profile/get_qzone_msg_list/get_qzone_feeds` 在 3000/3002 端口 25~90 秒超时，源码显示 SnowLuma 需要 `getCookies("qzone.qq.com")`。

## 8.42 我的空间与发说说阶段

- 入口：当时为「我的」→「我的空间」；§8.47 起为底部「空间」→「我的空间」→ `QzoneOwnScreen`。
- 资料/列表：`get_qzone_profile` 显示 name/description（无访客量）；`get_qzone_msg_list` 每页 5 条自己的说说，显示正文/图片/时间/评论数/仅自己可见；空列表有明确空状态。
- 操作：点说说弹菜单「删除这条说说 / 改为所有人可见或仅自己可见 / 取消」，调用 `delete_qzone_msg` / `set_qzone_msg_right`（1/64），成功刷新。
- 发说说：`QzoneComposeScreen` 用 `Field` + 原生 TextBox 输入正文；`PickerScreen` 最多 9 张图，以 `base64://` 放进 `send_qzone_msg.images`；可见范围 1/4/64；空正文拒绝；成功后返回并刷新。
- 验证：`check.bat` 421 项全过；`build.bat` 通过；jar 520026 bytes、297 class。KEmulator 未连接账号时只能验证页面骨架；真实发布/删除/权限仍受 QZone cookie 超时阻塞。

## 8.43 空间互动阶段

- 详情底部固定「赞 / 评论」：`like_qzone` 传 tid/target_uin/abstime；点赞成功后仅本地把计数 +1 作为反馈，不假设服务端返回点赞状态。
- 评论：`QzoneCommentScreen` 用原生 TextBox 输入，`comment_qzone` 提交一级评论；成功后回到详情并重新拉评论。
- 回复/拉黑：点评论弹菜单「回复 / 拉黑此人 / 取消」；回复一级评论用 comment_id/comment_uin，回复二级评论用 parent_comment_id/parent_comment_uin + reply_uin/reply_name；黑名单调用 `set_qzone_ban`。
- 测试：`QzoneSelfTest` 增加 1 项 reply parent 字段断言，总断言 422；`build.bat` 通过；jar 530847 bytes、307 class。真实点赞/评论/拉黑仍受 QZone cookie 超时阻塞，未做真机回归。

## 8.44 空间分享卡片阶段

- 详情底部三键改为「赞 / 评论 / 分享」。
- 分享链路：`get_qzone_feed_detail(tid)` 取原始 feed → `get_qzone_share_ark(feed)` 生成 ark；`requires_confirmation=true` 时只提示 notice，不发送；否则用 `ForwardPickerScreen` 选择好友/群，`Segment.jsonSegment(ark)` + `Session.sendRawSegments` 发 JSON 卡片。
- 新增 `Segment.jsonSegment(raw)` 出站段。
- 验证：`check.bat` 422 项全过；`build.bat` 通过；jar 538025 bytes、314 class。真实分享链路仍受 QZone cookie 超时阻塞，未做真机回归。

## 8.45 空友爱看推荐流可用子集

- 入口：当时为「我的」→「空友爱看」；§8.47 起为底部「空间」→「空友爱看」→ `QzonePublicScreen`。
- 能力：`get_qzone_public_capabilities` 失败时明确报错；成功则 `get_qzone_public_feeds` cursor 分页。
- 数据：原始 cell feed 只解出 `cell_user_info.user.uin/nick` 与 `cell_common.union_id.feed_id`，不猜正文/图片；列表只显示作者和 feed 句柄。
- 操作：点条目弹「推 / 赞 / 关注 / 取消」，分别调 `set_qzone_public_upvote/like/follow`，raw feed 原样回传。
- 验证：`check.bat` 422 项全过；`build.bat` 通过；jar 548035 bytes、323 class。真实推荐流仍受 QZone cookie 超时阻塞；主页完整动态 `get_qzone_home_feeds` 尚未接入。

## 8.46 主页动态原始 feed 子集

- 入口：当时为「我的」→「主页动态」；§8.47 起为底部「空间」→「主页动态」→ `QzonePublicScreen(true)`。
- 数据：`get_qzone_home_feeds` 分页；原始 feed 只解出 `cell_user_info.user.uin/nick` 与 `cell_common.union_id`，列表只展示作者与句柄；正文/图片字段未猜。
- 分享：条目菜单「分享到聊天 / 取消」，用 raw feed 直接调 `get_qzone_share_ark`；requires_confirmation 时不发送；否则 `ForwardPickerScreen` + JSON 卡片。
- 验证：`check.bat` 422 项全过；`build.bat` 通过；jar 553238 bytes、328 class。真实主页动态仍受 QZone cookie 超时阻塞。

## 8.47 空间聚合第五标签

- 底栏从四个改为五个：消息 / 好友 / 群 / 空间 / 我的；新增 `SpaceTab`，四行入口「空间动态 / 主页动态 / 我的空间 / 空友爱看」。
- 「我的」删除全部 QZone 行，只保留资料/设置/诊断/关于/退出登录，避免同一功能两处入口。
- 底栏 `paintNav` 自动按 5 等分（72px/项），新增行星图标；空间页用自绘卡片行。
- 验证：`check.bat` 422 项全过；`build.bat` 通过；jar 555366 bytes、329 class。未在真机验证 5 tab 的触控命中面积。

## 8.48 审查修复轮

- 弹层分派：`QzoneScreen` / `QzoneOwnScreen` / `QzonePublicScreen` 在 `hasPopup()` 时把三段触屏事件交回 `Screen`，触屏菜单可正常选择。
- 异步归属：列表/详情/点赞/分享/发布/评论均绑定 `connectionEpoch`；详情额外绑定 `detailSeq` 与发起时的 `QzoneFeed`。迟到回执不再写入另一条动态，发布/评论成功只在仍处于栈顶时回退，隐藏页面仍可结算列表数据。
- 选图页：`PickerScreen` 现在 `add(list)` + `setFocus(list)`，修复首次绘制时 `ListView` 的空指针。
- 拉黑：改发 `user_id`，与 SnowLuma `set_qzone_ban` 契约一致。
- 分享确认：新增 `UIManager.confirm()` 双按钮提示；`QzoneShare` 统一处理 `requires_confirmation`，确认后再选会话发送。
- 楼中楼：详情把内联 `replies` 绘成可点击行，回复二级评论时使用 `parent_comment_id/parent_comment_uin + reply_uin/reply_name`；评论总数大于首批时显示范围提示。
- 分页：推荐/主页要求 `has_more`、非空且推进的 cursor 才续页；我的空间用返回条数推进 pos、用 total 判断结束；加载中拒绝重复续页。
- 命中区：详情三键与评论改为松手且未拖动时执行；空间入口、底部导航按真实矩形命中；详情/我的空间/推荐页限制滚动上界。
- 缩略图：失败冷却期间不重新发请求，失败回调清理 pending，避免绘制-失败-重绘循环。
- 发说说：图片 Base64 编码移到工作线程；发布中锁住选图与可见范围切换。
- 测试：`QzoneSelfTest` 增加 raw feed 透传断言，总断言 423；`check.bat` / `build.bat` 通过；jar 563177 bytes、330 class。
- 仍未验证：真实 cookie 下的读写、真机小屏触控和内存峰值、分享确认后的真实发送。

## 8.49 评论分页追加

- `QzoneScreen` 详情新增 `requestDetail(feed, pos, reset)`；首批 20 条后若 `comments.size() < commentCount` 且返回满页，页脚显示「加载更多评论（已显示 x / y）」。
- 点击页脚调用 `get_qzone_msg_detail` 的 `pos=comments.size()`，结果追加到评论列表；`loading/commentPaging` 防重入，`detailSeq` 与 `connectionEpoch` 继续拦截迟到回执。
- 页脚命中矩形由绘制时记录的 `detailMoreTop` 决定，不再按屏幕底部猜测；未加载时显示「已显示全部评论（n）」。
- 验证：`check.bat` 425 项通过；`build.bat` 通过；jar 570006 bytes、335 class；真实评论翻页需 cookie 环境。

## 8.50 第二轮审查修复

- 发布跨账号：`Session.requestQzoneAtEpoch` 在入队前核对连接代次；`QzoneComposeScreen` 在工作线程编码后回到 UI 线程再检查页面与代次，旧草稿不会提交到新账号；编码异常会退出「发布中」并提示。
- 分享确认：`UIManager` 在确认框首次绘制前或空白点击时一律取消，右软键取消；关闭提示后吞掉本次松手，避免穿透到设置滑条。`QzoneShare.Source` 把来源动态/页面校验贯穿到确认、选目标和 send 回调。
- 空友爱看：能力查询成功先结算 `loading`，再发首页请求，避免永远卡在能力查询。
- 评论分页：评论块高度补上 20px，滚动上限扣除 44px 操作栏；续页错误显示在页脚而不是隐藏已加载评论；短页按 `comment_num` 判断是否还有更多。
- 后台断开：三个空间列表页在 `EVT_BYE` 和连接代次变化时释放 loading/detailLoading/commentPaging；发布/评论页同样复位 busy 状态。
- 我的空间：删除/刷新递增 `listSeq`，旧续页回执失效；重置请求不再被在途续页挡住。
- 缩略图：数量上限 40，超限淘汰最早缩略图；失败回调清理 pending，不循环重绘。
- 发布预算：选图总原始字节上限 2MB，避免 9 张大图生成数十 MiB Base64。
- 验证：`check.bat` 425 项通过；`build.bat` 通过；jar 570006 bytes、335 class；真实空间读写和真机内存仍待验证。

## 8.51 第三轮审查修复

- 连接归属：新增 `BoundSender`；`OneBotWs` 每次物理连接分配 token，`Api` 在入队时绑定 token，实际写入前核对；流式发送捕获当次 `OutputStream`。重连后旧请求无法写入新连接，失败回执在提交前产生。
- 后台恢复：`UIManager.dispatchEvent(EVT_BYE)` 通知整个界面栈；`QQMidlet.pauseApp` 主动断网后调用 `onConnectionLost()`。空间列表、发布、评论页在断线/代次变化时复位 loading/publishing/sending。
- 分享：确认框只接受左软键/FIRE；方向键和按键重复不确认。分享请求、确认、选目标全部带 `detailSeq`，返回再打开同一动态也不会接收旧分享回执。
- 评论：统一使用详情返回的 `comment_num`；空续页不再显示「已显示全部」，计数缺失时不显示 `-1`。
- 后台提交：发布页在 UI 线程只做页面/代次校验，真正的 `requestQzoneAtEpoch` 与 JSON/UTF-8/网络写入放到工作线程。
- 缩略图：缩放成功后才进入淘汰队列；缩放失败记入 `ImageLoader` 冷却，不重复重绘。
- 提示手势：`UIManager.alert/confirm` 调用当前页 `onAlert()`；设置页在提示接管时保存当前音量并清空手势。
- 验证：`check.bat` 425 项通过；`build.bat` 通过；jar 572751 bytes、337 class。

## 8.52 第四轮审查修复

- 长按确认键：确认框确认后记录 keyCode，`keyRepeated` 在该键释放前全部吞掉；`keyReleased` 清理。方向键仍忽略。
- 发布绑定：点击发布时保存 `qzoneConnectionToken` 和代次；编码完成后用 `requestQzoneBound` 按原 token 入队；自动重连会递增 `dataEpoch`，旧草稿无法拿新 token。
- 断网不阻塞：`OneBotWs.stop()` 改为 `abortConnection()`，先摘 socket 并关闭，不等待写锁；流式失败清理用 `closeSocketFor(token)`，只处理原连接。
- 后台首页：`QzonePublicScreen.onEvent(EVT_BYE)` 在空列表时给“连接已断开，点按重试”，底部触摸可重新发能力/首页请求。
- 评论空页：首批为空但 `comment_num>0` 时页脚显示「加载评论（0 / n）」并可点；空续页显示「本页没有新评论，点按重试」，计数统一使用详情 `comment_num`。
- 发布线程：编码完成后的入队/序列化/网络写入放到工作线程，UI 线程只校验页面和代次。
- 提示手势：`onAlert()` 保存设置页当前音量并清空滑条状态。
- 验证：`check.bat` 425 项通过；`build.bat` 通过；jar 573827 bytes、337 class。

## 8.53 第五轮审查修复

- 登录回执：`postEventAt(evt,data,epoch)` 用请求发起时的代次投递；`handleLogin` 的 `EVT_LOGIN_OK`/`EVT_LOGIN_FAIL`/`EVT_ACCOUNT_RESET` 不再用投递时的当前代次。旧登录回执无法在新一代连接上置 `selfVerified=true`。
- 被动断线：`OneBotWs` 主循环 finally 改为 `abortConnection()`，与主动 `stop()` 共用写锁外的关闭路径；阻塞写不会再卡住关闭。
- HTTP 账号代次：新增 `httpEpoch`，自动 WS 重连不递增；换号/主动断网才递增。聊天历史（首批与向上翻页）及收藏表情改用 `httpEpoch`，自动重连后能正常结算 loading，换号仍会丢弃旧响应。
- 主页/推荐重试：重试热区记录绘制时的 `retryTop`，不再固定在屏幕底部。
- 评论空首屏：只绘制一处「加载评论（0 / n）」页脚，后续分支只在已有评论时绘制，避免两条提示只有下面能点。
- 发布回调：新增 `publishSeq`，旧操作的回执不能清掉新发布的 `publishing`。
- 验证：`check.bat` 425 项通过；`build.bat` 通过；jar 574239 bytes、337 class。

## 8.54 第六轮审查修复

- HTTP 代次：聊天首批历史、向上历史分页、收藏表情的捕获和回调比较统一用 `httpEpoch`；自动重连后 HTTP 回执仍能结算 loading。
- 登录回执：`handleLogin` 绑定发起时 `OneBotWs.connectionToken()`，并与 `onClose`/`disconnect` 共用 `loginLock` 提交；换号分支的 `EVT_ACCOUNT_RESET`/`EVT_LOGIN_OK` 用锁定后的 resultEpoch，旧登录无法跨断线置真。
- 关闭帧：读线程收到 OP_CLOSE 时在独立线程写关闭应答，最多等 200ms；超时调用 `abortConnection()`，不再被慢写锁卡住。
- 重试：`QzonePublicScreen.loadCapabilities()` 增加忙状态防重入；重试热区按绘制坐标。
- 评论：空首屏只显示一处加载入口；空续页且仍无评论时显示「本页没有新评论，点按重试」。
- 发布：`publishSeq` 绑定每次发布，旧异步回执不能清掉新发布的 publishing。
- 验证：`check.bat` 425 项通过；`build.bat` 通过；jar 575741 bytes、338 class。

## 8.55 第七轮审查修复

- HTTP UI 投递：新增 `postEventHttp(evt,data,httpEpoch)`；首批历史、历史续页和收藏表情的 UI 事件均按 HTTP 账号代次校验，自动 WS 重连后 loading 仍能结算。
- 登录提交：`LoginCommit` 携带账号、连接 token 和代次；`dispatch(EVT_LOGIN_OK)` 在 `loginLock` 内再次核对后才写 `knownSelfId`/`selfVerified`；好友/群加载请求也移到 UI 接受登录之后。
- 关闭应答：`sendCloseReply` 捕获原连接 token 和 `OutputStream`，写锁内校验 token；超时用 `abortConnectionFor(token)` 只关闭原连接。
- 分享卡片：`sendRawSegmentsBound` 绑定确认时的连接 token 入队，重连后旧卡片不能走新连接。
- 长按确认键：`keyPressed` 在键释放前也按 keyCode 过滤，持续屏蔽重复。
- 验证：`check.bat` 425 项通过；`build.bat` 通过；jar 579067 bytes、341 class。

## 8.56 真实 QZone 接口实测与修复

- 环境恢复：SnowLuma 2.4.2 的 `qzone.qq.com` cookie 恢复后，全部 QZone 动作返回 `status=ok`。之前 25~90 秒超时的根因确认是 cookie，不是代码。
- 实测结论：
  - `get_qzone_feeds` 忽略 `count`，每页固定 7 条；`cursor` 与 `page_num=2` 等价。
  - `get_qzone_msg_list` 的 `pos` 到 `total` 为止；`pos=total` 返回失败，超出报 OIDB 错误。
  - `get_qzone_msg_detail` 必须传 `target_uin` 且不小于 1；省略返回 code=-8，传 0 返回参数错误。
  - `get_qzone_public_capabilities` 在当前账号全部开关为 `false`，推荐流返回空数组。
- 真实数据暴露并修复的四点：
  - `comment_count` 恒为 `null`。31 条动态没有一条带评论数。卡片计数改为使用详情返回的 `comment_num`，未打开详情仍显示「—」。
  - 广告条目实测 `appid=6600`、`uin=0`、`tid` 为空。`QzoneParser.parseFeeds` 现在丢弃这种既无作者也无说说编号的条目。
  - 评论正文带 `@{uin:...,nick:...}` 标记。新增 `QzoneParser.stripAtMarkup`，转成 `@昵称`；结构不认识时原样保留，不猜。
  - 图片超过 3 张时静默截断。实测有 9、6、5 张的说说。卡片与我的空间改为在最后一张上标 `+N`。
- 自测：`QzoneSelfTest` 增加 `[5] 实测响应形状` 5 项，覆盖广告丢弃、`comment_count` 为 -1、@ 标记转换、无标记原样、残缺标记保留。
- 验证：`check.bat` 430 项通过；`build.bat` 通过；jar 579992 bytes、341 class。

## 8.57 空间请求和断线回归修复

- `Session` 保留自动断线前已收到的聊天消息、撤回、通知和发送回执。换号或主动断开会更新 `accountEpoch`，使旧队列失效。登录和空间请求仍绑定连接。
- `OneBotWs` 使用每条物理连接独立的写锁。收到关闭帧只等待应答线程 200 ms，超时后通过单独的状态锁摘除原连接。分片间允许控制帧，拒绝额外数据帧。
- `Api` 复用一个后台线程串行处理编码、发送和响应超时，队列锁外执行 I/O。每个请求只结算一次，超时不重发。图片说说逐张分块编码，保留上传顺序与各自的 Base64 填充。
- `QzoneScreen` 打开或刷新详情时重新初始化加载状态，缺少编号或作者时显示原因并跳过请求。
- `check.bat` 在 16 MiB 堆下执行 `ConnectionSelfTest`。该测试覆盖主动断开和被动断线、关闭应答与普通写入阻塞、分片互斥、详情切换、9 张图片逐字节比对和 2 MiB 图片上传。测试使用 MIDP 桩与内存流，真机触控和实际空间服务需单独验证。
- 验证环境为 OpenJDK 25.0.2。项目自测通过 458 项，缺少 OpenSSL，跳过 3 项 0-RTT 断言。另用 JDK 8 跑过发送队列和连接回归测试，确认响应超时后可以继续发送下一条。

## 8.58 版本号单一来源与构建注入

- 新增仓库根目录 `VERSION`（当前 `2.0.0`）作为唯一版本来源；`META-INF/MANIFEST.MF` 的 `MIDlet-Version` 改为 `@VERSION@` 占位符。
- `tools/make-version.ps1`：读 `VERSION`，生成 `bin\MANIFEST.MF` 与 `bin\gen\com\qq\client\BuildInfo.java`；`-Verify` 重新打开 jar 的 manifest 与 jad，校验两边版本与 `VERSION` 一致。
- `tools/make-jad.ps1` 不再有 `-Version` 默认值，直接读 `VERSION`。
- `build.bat` 第 2 步调用注入脚本并把生成的 `BuildInfo.java` 加入编译源，第 7 步后跑 `-Verify`；`check.bat` 第 2 步同样先生成 `BuildInfo.java`。
- 运行时：`QQMidlet.getVersion()` 仍先读 `MIDlet-Version`（MIDP 里 JAD 优先），属性缺失时退回 `BuildInfo.VERSION`；新增 `AppInfo.USER_AGENT`，由 `BuildInfo.VERSION` 拼出 `J2QQ/<VERSION> (J2ME; CLDC-1.1)`，HTTP 请求与 WS 握手共用，删掉两处 `J2QQ/2.0` 字面量。
- `release.yml` 增加 tag 与 `VERSION` 一致性校验（`v2.0.0` 必须配 `VERSION=2.0.0`）；`build.yml` 的产物校验增加 jad `MIDlet-Version` 对比。
- 验证：`check.bat` 退出 0；`build.bat` 退出 0；jar 内 manifest 与 jad 的 `MIDlet-Version` 均为 `2.0.0`。

## 8.59 构建接入 ProGuard preverify

- 背景：v2.0.0 的 jar 里只有 Java SE 的 `StackMapTable`，没有 CLDC 的 `StackMap`，真机 KVM 会拒；KEmulator / J2ME Loader 因为跑在桌面 JVM / ART 上才没事。
- 方案：`build.bat` 第 6 步用仓库自带的 ProGuard 6.2.2（`tools/proguard/lib/proguard.jar`）+ `-microedition`；`-libraryjars` 是环境变量 `J2QQ_RT8` 指向的 JDK 8 `rt.jar` 与 `bin\stubs`。ProGuard 6.2.2 最高只认 class 57，读不了 JDK 25 的 jmod，所以必须喂 JDK 8 的 rt.jar；`J2QQ_RT8` 没设或文件不存在时构建直接失败。
- 结果：class 仍是 48，多出 `StackMap` 属性（`StackMapTable` 仍在，v48 下被忽略）；`ClassCheck` 仍通过；jar 577,499 → 592,958 字节（+15KB 的 StackMap）；manifest 的 `MIDlet-Version` 原样保留。
- CI：`build.yml` / `release.yml` 在 `build.bat` 之前先用 `setup-java` 装 JDK 8，把 `jre/lib/rt.jar` 拷到 `RUNNER_TEMP` 设成 `J2QQ_RT8`，再切回 JDK 25。
- 未选的方案：全仓降到 Java 8。实测 javac 8 的 `-source 1.4 -target 1.4` 确实产出 v48 + `StringBuffer`（ClassFixer 的改写可以省掉），但 `?:` 两边类型不同在 1.4 下编译不过（`ImageLoader` 两处），`ClassCheck` 也要重写（`java.lang.classfile` 是 JDK 24 API），而且 preverify 一样要做。
- 验证：`check.bat` 退出 0；`build.bat`（`J2QQ_RT8` 指向 JDK 8 rt.jar）退出 0，输出 `OK: preverified (CLDC StackMap)`。

## 8.60 启动时自动查新版本（只做红点，不弹窗）

- 新增 `com.qq.client.UpdateCheck`：`QQMidlet.startApp()` 在非演示模式下起后台线程，用 `HttpFetch.httpsGet` GET `https://api.github.com/repos/XChen446/J2QQ/releases/latest`（16KB 上限），解析 `tag_name`/`html_url`，与 `BuildInfo.VERSION` 逐段数字比较。
- 只写静态结果（`hasUpdate/latest/releaseUrl`），不弹窗；查不到（离线、被墙、限流、坏 JSON）静默，下次启动再试；同一进程只查一次（`started` 标记）。
- UI：`Session.EVT_UPDATE`（45）只用来触发重绘。底栏「我的」图标旁一个红点（`HomeScreen.paintNav`），「我的」页「关于」行右侧一个红点（`MeTab.paint`）。点「关于」：有更新 → `UIManager.confirm` 显示「J2QQ v当前 → v最新 / 发现新版本，前往 release 页?」，确定走 `platformRequest` 打开 `html_url`（缺省拼 `releases/tag/v<ver>`）；没有更新 → 仍是原来的关于弹窗。
- 自测：新增 `UpdateSelfTest` 13 项（版本比较、v 前缀、`parseLatest` 的正常/同版本/坏 JSON/缺 html_url）。`check.bat` 总断言 461 → 474，非 TLS 自测 10 → 11 个。
- 验证：`check.bat` 退出 0（474 项）；`build.bat`（`J2QQ_RT8`）退出 0；342 class、jar 597,452 bytes。

## 8.61 CLDC 1.1 随机数与日期接口兼容

- 背景：Nokia 700（Symbian Belle，CLDC 1.1 / MIDP 2.0）缺少 `java.util.Random.nextBytes(byte[])`，J2QQ 建立连接时会直接报错；`Calendar.DAY_OF_YEAR` 在 CLDC 1.1 也不可用，当天时间判断走不到。
- 方案：新增 `com.qq.client.util.RandomBytes`，用 `Random.nextInt()` 按桌面 `Random.nextBytes` 的字节序和随机数消耗方式填充（低字节在前）；替换 `OneBotWs` 2 处、`tls/BigInteger` 1 处、`tls/TlsConnection` 3 处调用；`UI` 的“今天”判断改为 YEAR / MONTH / DAY_OF_MONTH 比较。
- 回归：`WsFrameSelfTest` 新增 0–32 字节输出和随机数生成器状态与桌面 `Random` 一致的断言（WsFrame 43 → 44）；`ClassCheck` 增加对 `java.util.Random.nextBytes` 的方法引用检查，防止回归。
- 验证：`check.bat` 退出 0（472 passed，3 skipped，缺 OpenSSL；总断言 475）；`build.bat`（`J2QQ_RT8`）退出 0，343 class、jar 598,030 bytes，CLDC preverify 通过。
- 说明：未签名 MIDlet 在 Symbian 上的 80/443 低端口限制属于安全域问题，本修复只处理 CLDC API 兼容，不包含该限制的绕过。

## 9. 合规

桥接版用第三方协议登录 QQ 有封号风险（链路已退役，但风险说明仍适用于协议端一侧），
建议只用小号。在中国大陆面向公众提供即时通讯服务需要 ICP 备案/许可并履行内容管理义务。
README 里保留这段免责。
