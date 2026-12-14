# J2QQ 交接文档

> 写给接管这个仓库的人/agent。**目标、硬约束、已定决策、踩过的坑、剩下什么活，都在这里。**
> 没写在这里的东西，就是还没被决定过的。

---

## 1. 这是什么，要变成什么

**曾经**：J2ME 的 QQ 仿制品。链路两跳两协议 ——
`J2ME 手机 ←私有行协议(5933/5934)→ Java 桥 ←OneBot 11→ 协议端`。

**现在**：手机端自己就是 **OneBot 11 应用端**，一跳一协议。
`J2ME 手机 ←OneBot 11 over WebSocket→ 协议端`。
桥、私服、私有行协议**已经全部退役**，代码只剩 `src/` 这一套。

### 判定「到了」的三条

| # | 判据 | 状态 |
|---|---|---|
| 1 | `jar tf` 里没有 `javax/microedition`；jad 里有三条 `MIDlet-Permissions` | ✅ 已验（`build.bat` 第 5 步强制 + 产物已人工复核） |
| 2 | KEmulator / J2ME Loader 里连上真实协议端，`get_login_info` 拿到 user_id，能收能发私聊与群聊 | ⬜ **未验**（本机没有模拟器，也没接协议端；这是唯一还差的验收） |
| 3 | `src/` 下不存在对 `Protocol` / `NetThread` / `Session.login` 的引用 | ✅ 已验（grep 干净，唯一命中是 `Sec-WebSocket-Protocol` 这个 HTTP 头名） |

---

## 2. 硬约束

违反任何一条，产物都跑不起来。

### 2.1 语言：CLDC 1.1 子集 + 老语法

只用 `java.lang` / `java.util` 的 CLDC 部分和 `javax.microedition.*`。

**不存在**：泛型、增强 for、`StringBuilder`、`String.isEmpty()`、`java.util.Base64`、
`HashMap`、`SecureRandom`、`java.util.regex`、`Thread.setDaemon`、`String.split`。
**存在**：`StringBuffer`、`Hashtable`、`Vector`、`ByteArray/InputStream`、
`java.util.Random`、`Long.toString/parseLong`、`Integer.parseInt`。

集合只有 `Hashtable` / `Vector`。`Hashtable` 不存 null，JSON 的 null 用 `Json.NULL` 哨兵。

### 2.2 构建

```bat
check.bat    :: 语法检查 + 全部离线自测(173 项断言)
build.bat    :: 编译 + 打包 + 校验 + 生成 jad
```

核心是这条(和它周围的两个坑)：

```
javac -encoding UTF-8 -source 8 -target 8 -Xlint:-options \
      -sourcepath src -implicit:none \
      -cp bin\stubs -d bin\classes @bin\sources.txt
```

- `-target 8` 不是可选项：class 文件必须 v52，J2ME Loader 的 dexer 拒绝更高版本。
- **`tools\stubs` 必须先单独编成 `bin\stubs`**（那里只有 .java，没有 .class），
  再当普通 classpath 用。见 §6-1。
- **`-sourcepath src -implicit:none` 不能省**。见 §6-1。

**验证纪律（最重要的一条）**：`-source 8` 只保证**语法**不越界，不保证 API 在 CLDC 上存在
（javac 链接的是 JDK 的 rt，不是 CLDC）。所以纯逻辑类都必须能在桌面 JDK 上跑自测。
当前覆盖 `Json / Base64 / WsFrame / Segment / EventParser / Api / model`，见 `test/`。

### 2.3 权限

`tools/make-jad.ps1` 生成的三条必须都在：

```
MIDlet-Permissions: javax.microedition.io.Connector.socket,\
 javax.microedition.io.Connector.http, javax.microedition.rms
```

（socket 缺了连不上；http 缺了头像与聊天图片下载不了；rms 缺了拿不到 `RecordStore`。）

### 2.4 jar 里不能出现 `javax/microedition`

一旦混入，设备报 `MIDlet cannot be cast to javax.microedition.midlet.MIDlet`。
`build.bat` 第 5 步会扫描并失败。

**没有 preverify**（需要 WTK）。KEmulator / J2ME Loader 能吃未 preverify 的 jar，真机不行。

---

## 3. 已定决策（不要重开）

| 项 | 决定 | 为什么 |
|---|---|---|
| 传输 | **WS over `SocketConnection`** | 现有代码本来就裸 socket，加一层 WS 是增量最小；SSE 要走 `HttpConnection` + 分块编码，是全新路径 |
| `Sec-WebSocket-Accept` | **不校验** | 那个头是客户端验服务器的，忽略即可，省掉一个 SHA-1 实现 |
| 客户端掩码 | `java.util.Random` | CLDC 无 `SecureRandom`；RFC 只要求随机 |
| 帧编解码 | 独立成 `net/WsFrame`，**纯 java.io** | 帧层读错一个字节，报错会出现在离原因很远的地方。独立才能离线自测 |
| JSON | 自写流式解析 | CLDC 无泛型无反射 |
| 大响应 | **`data` 交给 Sink 边读边丢，不进 byte[]** | `get_friend_list` 没分页，几百好友就是几百 KB |
| 请求并发 | **串行队列，同一时刻只有一条在飞** | JSON 没便宜路"先读类型再读内容"：遇到 `data` 时 `echo` 还没读到，只能靠"当前请求唯一"来定 Sink。代价是列表期间发不了消息，收益是不会把好友列表灌进别人的回调 |
| 响应超时 | 看门狗 20s 判失败并放行队列 | 串行队列最怕某条响应永远不来 |
| 好友分组 | `get_friends_with_category`，失败降级 | 不在标准内，必须能力探测 |
| 历史 | `get_*_msg_history` 回填最近 20 条 | OneBot 不补断线期间的消息，历史接口是唯一补法 |
| 心跳 | WS ping/pong **加** `meta_event` heartbeat | 双保险 |
| 联系人身份 | **`Friend.key()`（`u123`/`g456`）做会话键** | QQ 昵称会重名会改，id 不会。界面显示用 `displayName()` |
| 标签页 | 消息 / 好友 / 群 / 我的（4 个） | 旧版"动态""搜索"依赖私有协议的 FEED/SEARCH，OneBot 没有对应能力，留着是空壳 |
| 目录结构 | 平铺 J2ME：`src/` + `res/` + 构建脚本在根 | 仓库主人选定 |

---

## 4. 契约：OneBot 11

**标准内**：`send_private_msg`、`send_group_msg`、`delete_msg`、
`get_login_info`、`get_friend_list`、`get_group_list`、`get_group_info`、
`get_stranger_info`、`get_status`、`get_version_info`。
事件 `post_type`：`message`、`message_sent`、`notice`、`request`、`meta_event`。

**标准外**（必须探测，不支持就降级并写进 UI）：
`get_friends_with_category`、`get_group_msg_history`、`get_friend_msg_history`。

`get_friend_list` 的响应**只有** `user_id` / `nickname` / `remark`——没有分组，没有在线状态。
别去找。

**部署前提**（写进 README，不是代码职责）：
1. 上报格式必须是 `array`；
2. 「上报自身消息」必须打开；
3. WS 可达（独立 `websocketServers` 或 `httpServers.enableWebsocket`）；
4. 只能 `ws://`，J2ME 没有 TLS。

---

## 5. 现在的结构

```
j2qq/
├─ src/com/qq/client/
│  ├─ QQMidlet.java      入口：Demo / 有地址直接连 / 否则去连接页
│  ├─ Session.java       会话中枢（事件分发、联系人、会话、发送、落盘）
│  ├─ Settings.java      上游地址与 token
│  ├─ model/             Friend / Group / Message / Presence
│  ├─ net/               OneBotWs(连接) WsFrame(帧) Json Base64 ImageLoader FileUtil Sender
│  ├─ onebot/            Api(动作+echo) EventParser(事件归一) Segment(消息段)
│  ├─ store/Rms.java     好友/群/自身 持久化
│  └─ ui/                UI Screen Widget Field Button ... + screens/ 7 个界面
├─ res/                  icon.png / icon.jpg
├─ test/                 JsonSelfTest / WsFrameSelfTest / OneBotSelfTest / ApiSelfTest
├─ docs/                 frp-tunnel.md + protocol-j2qq-legacy.md(旧协议存档)
├─ tools/stubs/          MIDP 桩库(只编译不打包)
├─ tools/make-jad.ps1    jad 生成
├─ bin/                  构建输出(gitignored)
├─ build.bat  check.bat
└─ legacy/               旧私服/桥/部署脚本(见 §5.1,**gitignored**)
```

### 5.1 关于 `legacy/`

按原始清洗规则，旧代码本该归档进仓库；实际做法是**留在磁盘但不入库**
（`.gitignore` 排除）。原因：那里有旧签名材料、内网地址与部署脚本，
体积也远大于活代码，公开仓库不该带。仓库历史是重新初始化的，
第一版带密钥的快照已被丢弃。

### 5.2 相对原计划的偏离（都是有意为之）

| 原计划 | 实际 | 为什么 |
|---|---|---|
| 保留 17 个 UI 类 | 16 个 | `MainScreen` 没有任何地方 push 它，是键盘时代的旧壳，与 `HomeScreen`+标签重复。留着就是不可达代码 |
| 保留 `Hash` / `Sha256` / `Protocol` / `NetThread` | 全部归档 | 私有协议专用，OneBot 下没有对应概念 |
| `AddFriendScreen` / `SpaceScreen` | 归档 | 好友申请与空间是私有协议的自研功能，OneBot 11 没有 |

---

## 6. 已知坑（每条都能省半小时）

1. **javac 会把桩库源码编进输出目录。** `-sourcepath` 默认继承 `-cp`，
   于是 javac 在 `tools/stubs` 里找到 `javax.microedition.*` 的**源码**并编译进 `-d` 目录，
   最后整个 MIDP 桩进了 jar。两个修法都要：先把桩单独编成 `bin/stubs` 当 classpath，
   **并且**加 `-sourcepath src -implicit:none`。
2. **`Api.readEnvelope` 必须真的消费掉开头那个 `{`。** 只 `skipWs()` 探一下、
   然后直接读键名，`parseString` 会撞上 `{` 抛"期望引号"。症状是**每条响应都解析失败**。
3. **`data` 物化了就必须有人接。** 曾经在 `readEnvelope` 里按"是不是流式请求"
   决定要不要交给 Sink，结果非流式请求的 `data` 被塞进字段表、`collect` 那个 Sink 永远拿不到，
   `get_login_info` 回调收到的是 `Json.NULL`。正确做法是：**只要有 Sink 就交给它**，
   物化与否由 Sink 自己（`collect` 物化 / 列表 Sink 用 `streamArray`）决定。
4. **`message_sent` 会被静默吞掉。** 按 `post_type == "message"` 分发的话，
   别的终端（电脑 QQ）发的消息在手机上永远看不到。`EventParser` 把两者都归到 `KIND_MESSAGE`。
   私聊里 `user_id` 可能是"我"，对方在 `target_id`。
5. **读帧必须按长度读满。** 旧 `NetThread.readLine` 用固定 2048 字节缓冲，
   超长静默丢弃，还可能在 UTF-8 多字节中间截断。现在 `WsFrame` 按帧长精确读，
   跨分片自动拼接。
6. **`.bat` 必须 CRLF 且纯 ASCII。** LF 换行的 bat 会被 cmd 解析成乱码命令；
   另 `echo [1/6] x -> y` 里的 `>` 是重定向符，会凭空写出一个名叫 `y` 的文件。
7. **头像走明文 HTTP。** `http://q1.qlogo.cn/g?b=qq&nk=<qq>&s=100` 能用；
   QQ 媒体 URL 常是 https，而 J2ME 没有 TLS —— `ImageLoader` 保留"https 换 http 重试一次"的降级。
8. **`Hashtable` 不存 null。** JSON 的 null 用 `Json.NULL` 哨兵。
9. **老机 CPU 慢。** 扫 500KB JSON 可能好几秒，别放 UI 线程（列表解析都在 WS 线程做，
   只有最终 Vector 交给 UI 线程）。
10. **JDK 25 的 `new Long(...)` 会报 deprecated**，但 CLDC 上不能指望 `Long.valueOf`，
    保留构造器写法，用 `-Xlint:-options` 压掉噪音即可。
11. **看门狗线程会让测试 JVM 不退出。** 测试里某条断言抛异常 → main 线程死 → 非守护的
    看门狗线程还活着 → `java` 永不退出 → 批量脚本卡死。测试 `main` 结尾必须显式 `System.exit`。

---

## 7. 状态

### 已完成

| # | 任务 | 判据 |
|---|---|---|
| 1 | 清洗 + 迁移到平铺结构 | `src/` 只剩活代码；旧代码在 `legacy/`（gitignored） |
| 2 | `net/WsFrame` + `net/OneBotWs` | 握手、帧、掩码、分片、ping/pong、重连全部实现；帧层 39 项离线断言 |
| 3 | `onebot/Api` | 请求构造、echo 关联、串行队列、超时、大数组流式；29 项离线断言 |
| 4 | `model/` + `onebot/EventParser` + `Segment` | 私聊/群/自身消息/撤回/戳一戳/心跳/历史 全覆盖；63 项离线断言 |
| 5 | `store/Rms` | 好友、群、自身信息落 RMS（一条记录一个对象，绕开单条上限） |
| 6 | UI 改造 | 4 个标签页、聊天页、资料页、设置页、连接页；群聊显示发言者 |
| 7 | 删死界面 + 补权限 | jar 无 `javax/microedition`；jad 三条权限 |

### 剩下

| # | 任务 | 判据 |
|---|---|---|
| A | **在模拟器里连真实协议端跑通** | 判据 2。KEmulator 看界面 / J2ME Loader 真连 NapCat |
| B | 真机 preverify + 签名 | 要跑 Symbian 真机才需要；需要一台装了 WTK 的机器 |
| C | （可选）往上翻更多历史、图片发送进度 | 当前历史只回填最近 20 条，图片上限 400KB |

---

## 8. 怎么验证

```bat
check.bat     :: 语法 + 173 项离线断言,应当 2 秒内退出 0
build.bat     :: 产物 bin\J2QQ.jar + bin\J2QQ.jad
```

想手动确认判据 1：

```bat
jar tf bin\J2QQ.jar | findstr javax      :: 应无输出
type bin\J2QQ.jad                          :: 应有 MIDlet-Permissions 两行(续行)
```

---

## 9. 合规

桥接版用第三方协议登录 QQ 有封号风险（这条链路已退役，但风险说明仍适用于协议端一侧），
建议只用小号。在中国大陆面向公众提供即时通讯服务需要 ICP 备案/许可并履行内容管理义务。
README 里保留这段免责。
