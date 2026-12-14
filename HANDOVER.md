# J2QQ 交接文档

> 写给接管这个仓库的 agent。**目标、硬约束、已定的决策、待办都在这里；没写在这里的东西都还没被决定过。**
>
> 人读也可以，但优先服务于"下一个 agent 能独立把它做完"。

---

## 1. 这是什么，要变成什么

**现状**：一个 J2ME 的 QQ 仿制品。链路两跳两协议 ——
`J2ME 手机 ←私有行协议(5933/5934)→ Java 桥 ←OneBot 11→ 协议端(NapCat 等)`。
仓库里有三套东西：手机端 `client/`、私服 `server/`、桥 `bridge/`。

**目标**：手机端自己就是 **OneBot 11 应用端（应用端角色）**，一跳一协议。
`J2ME 手机 ←OneBot 11 (WS)→ 协议端`。桥和私服全部退役。

**判定"到了"**（三条同时成立，缺一条都算没做完）：

1. `jar tf` 的输出里没有 `javax/microedition`，`jad` 里有三条 `MIDlet-Permissions`；
2. KEmulator 或 J2ME Loader 里能连上一个真实协议端，`get_login_info` 拿到 user_id，能收能发私聊与群聊；
3. `src/` 下不存在对 `Protocol` / `NetThread` / `Session.login` 的任何引用 —— 私有行协议彻底消失。

---

## 2. 硬约束

违反任何一条，产物都跑不起来。这些不是风格偏好。

### 2.1 语言：CLDC 1.1 子集 + Java 1.3 语法级别

客户端只用 `java.lang` / `java.util` 的 CLDC 1.1 部分和 `javax.microedition.*`。
**不存在的**：泛型、增强 for、`StringBuilder`、`String.isEmpty()`、`java.util.Base64`、
`java.util.HashMap`、`SecureRandom`、`java.util.regex`。
**存在的**：`StringBuffer`、`Hashtable`、`Vector`、`ByteArrayInputStream/OutputStream`、
`java.util.Random`、`Long.toString/parseLong`、`Integer.parseInt`。

集合只有 `Hashtable` / `Vector` 两个。`Hashtable` 不存 null，JSON 的 null 用哨兵表示。

### 2.2 构建：本机没有 WTK，javac 25 也不认 `-bootclasspath`

已实测：

| 事实 | 后果 |
|---|---|
| `javac 25` 报 `目标 25 不支持选项 --boot-class-path` | `client/build.bat` 的 WTK 路线**不可用** |
| `javac 25` 最低 `--release 8`（`--release 7` 被拒） | 不能标定到 CLDC 的 1.3 语法级别 |
| `C:\WTK2.5.2` 不存在，`WTK_HOME` 为空 | `preverify` 无法在本机执行 |

**可行构建**：

```bat
javac -encoding UTF-8 -source 8 -target 8 -Xlint:-options -cp tools\stubs -d bin\classes @sources.txt
```

`-target 8` 不是可选项 —— class 文件必须是 v52，J2ME Loader 的 dexer 不接受更高版本。

**验证纪律（最重要的一条）**：`-source 8` 只保证**语法**不越界，**不保证 API 存在**
（javac 链接的是 JDK 25 的 rt，不是 CLDC）。所以每个新类都必须能在 JDK 上直接跑自测。
`test/JsonSelfTest.java` 是范本：42 项断言，`java -cp bin\test JsonSelfTest`。

**没有 preverify 的代价**：KEmulator / J2ME Loader 能吃未 preverify 的 jar；
真机 Java 手机需要 WTK 的 `bin/preverify`，这一步只能在装了 WTK 的机器上补。

### 2.3 权限：现有 jad 缺 `MIDlet-Permissions`

老 `client/dist/J2QQ.jad` 只有 CLDC/MIDP 声明，没有权限项。真机上 socket / HTTP / RMS 会弹框或直接拒。
新 jad 必须有：

```
MIDlet-Permissions: javax.microedition.io.Connector.socket,\
 javax.microedition.io.Connector.http, javax.microedition.rms
```

（RMS 那条缺了会拿不到 `RecordStore`；socket 那条缺了连不上；http 那条是头像和图片下载。）

### 2.4 jar 里不能出现 `javax/microedition`

桩库只用 `-cp` 编，不会被复制进输出。旧 `client/build-nopreverify.bat` 第 37–47 行专门检查过这条，
因为一旦混入，J2ME Loader 会报 `MIDlet cannot be cast to javax.microedition.midlet.MIDlet`。

---

## 3. 已经定下的决策（不要重开）

| 项 | 决定 | 为什么 |
|---|---|---|
| 传输 | **WS over `SocketConnection`**，地址形如 `ws://host:port/path` | 现有代码本来就用裸 socket，加一层 WS 是增量最小；SSE 要走 `HttpConnection` + 分块编码，是全新路径且老机 HTTP 实现怪癖更多 |
| `Sec-WebSocket-Accept` | **不校验** | 那个头是客户端用来验服务器的，客户端忽略即可 —— 省掉一个 SHA-1 实现 |
| 客户端掩码 | `java.util.Random` | CLDC 无 `SecureRandom`；RFC 6455 只要求掩码随机，不要求密码学强度 |
| JSON | 自写流式解析（已存在 `src/.../net/Json.java`） | CLDC 无泛型无反射；值类型映射 object→`Hashtable`、array→`Vector`、整数→`Long` |
| 大响应 | **WS 层暴露 `InputStream`，不先读成 `byte[]`** | `get_friend_list` 没有分页，真实账号几百好友即几百 KB；整棵树进堆会炸 |
| 好友分组 | `get_friends_with_category`，失败降级到无分组 | 不在 V11 标准（见 §4.1） |
| 历史 | `get_*_msg_history` 往回翻，替代"离线缓冲" | OneBot 不补断线期间的消息，历史接口是唯一补法 |
| 心跳 | WS ping/pong **加** `meta_event` heartbeat | 双保险，旧实现只做了一层 |
| 多终端一致 | 靠协议端广播 + 打开「上报自身消息」 | 协议端会把事件发给每个已连接的应用端（这是既定行为，不需要我们实现），但 `message_sent` 是否推送取决于协议端开关 |
| 目录结构 | **平铺传统 J2ME**：`src/` + `res/` + 构建脚本在根 | 已由仓库主人选定 |

---

## 4. 契约

### 4.1 上游：OneBot 11

**标准内**（实查 `botuniverse/onebot-11` 的 `api/public.md`，不要再凭印象）：
`send_private_msg`、`send_group_msg`、`send_msg`、`delete_msg`、`get_msg`、`get_forward_msg`、
`get_login_info`、`get_stranger_info`、`get_friend_list`、`get_group_list`、`get_group_member_list`、
`get_group_member_info`、`get_status`、`get_version_info`。
事件 `post_type`：`message`、`message_sent`、`notice`、`request`、`meta_event`。

**标准外，必须做能力探测**：

| 接口 | 提供什么 | 用途 |
|---|---|---|
| `get_friends_with_category` | 好友分组（`categoryId` / `categoryName` / `friendList`） | 分组树 |
| `get_group_msg_history` | 群历史消息 | 进群时补上下文 |
| `get_friend_msg_history` | 私聊历史消息 | 断线重连后补消息 |

`get_friend_list` 的响应**只有** `user_id` / `nickname` / `remark` 三个字段 —— 没有分组字段，别找。

探测方式：启动时试调一次，`retcode != 0` 或 `status != ok` 就切到降级模式并把结论写进 UI。
这三个接口的存在性差异，**在 README 里声明为前提条件**即可，不在代码里做各家适配。

**部署前提**（写进 README，不是代码职责）：

1. 协议端的上报格式必须是 `array`（`message` 字段为消息段数组）；
2. 「上报自身消息」必须打开，否则多终端看不到彼此发出的消息；
3. WS 必须可达 —— 可以是独立的 `websocketServers` 节点，也可以是 `httpServers` 节点上
   打开 `enableWebsocket` 复用同一端口与 token。两者对客户端都是同一个 `ws://` URL。

### 4.2 下游：UI 层

UI 是自绘 Canvas，`UIManager` 管界面栈，`Screen` 基类 + `Widget` 体系。
**数据来源换掉，绘制逻辑保留** —— 这部分是资产，重写它只会更慢更容易出兼容问题。

---

## 5. 现状 → 目标结构

### 5.1 目标目录（平铺 J2ME）

```
j2qq/
├─ src/com/qq/client/          活代码
│  ├─ QQMidlet.java            入口
│  ├─ Session.java             事件分发中枢
│  ├─ model/                   Friend / Group / Chat / Message
│  ├─ net/                     OneBotWs / Json / Base64 / ImageLoader
│  ├─ onebot/                  Api / EventParser / Segment
│  ├─ store/                   Rms
│  └─ ui/                      保留的 17 个类（10 个控件/框架 + 7 个 Screen）
├─ res/                        icon.png / icon.jpg
├─ test/                       JsonSelfTest 等可跑在 JDK 上的自测
├─ docs/                       protocol-j2qq-legacy.md（历史）+ frp-tunnel.md（现役）
├─ tools/stubs/                MIDP 桩库（语法检查必需）
├─ tools/proguard/             可选，混淆
├─ bin/                        构建输出（classes / jar / jad）
├─ META-INF/MANIFEST.MF
├─ build.bat  check.bat
├─ README.md
└─ HANDOVER.md                本文件
```

### 5.2 迁移表

| 现在 | 目标 |
|---|---|
| `client/src/com/qq/client/**` | `src/com/qq/client/**` |
| `client/META-INF/MANIFEST.MF` | `META-INF/MANIFEST.MF` |
| `client/icon.png`、根 `icon.jpg` | `res/` |
| `client/*.bat`、`client/*.ps1` | 根下重写成一份 `build.bat` + `check.bat` |
| `tools/stubs/**` | 原地不动 |
| `app/src/**`、`app/test/`、`app/check.bat` | 重写种子：是 `src/` `test/` `check.bat` 的雏形 |
| `docs/protocol.md` | `docs/protocol-j2qq-legacy.md`（唯一历史文档） |
| `docs/frp-tunnel.md` | `docs/`（现役，不动） |
| `client/server.txt`、`Settings` 里的收发逻辑 | 改为 `upstream.url` + `upstream.token` 两个字段 |

### 5.3 清洗规则（**尚未执行**，仓库主人要求先落到文档）

已逐项核账：767 个文件里 **699 个应归档或删除**，**保留 68 个**。
建议 `git init` 后先打基线，再按规则处理；标"删除"的不要进归档目录。

| 规则 | 覆盖 | 处置 |
|---|---|---|
| `bridge/`、`server/`、`deploy/`、`test/` | 126 | 归档 |
| `client/{classes,classes-l,out,verified,dist,dist-demo}/` | 504 | 归档（旧产物） |
| 私有协议与死界面 9 个 java：`Protocol` `NetThread` `Hash` `Sha256` `LoginScreen` `RegisterScreen` `QrLoginScreen` `SpaceScreen` `AddFriendScreen` | 9 | 归档 |
| `client/{proguard-midlet.pro, sign-symbian.ps1, j2qq-keystore.p12}` | 3 | **删除**（含签名私钥，不留在归档里） |
| `docs/` 除 `protocol.md` 与 `frp-tunnel.md` 之外的全部 | 17 | **删除**（旧组件部署配方 2 份 + 别项目串入 15 份） |
| `tools/` 除 `stubs/`、`proguard/`、`mkicon.ps1`、`diag/` 源码之外的全部 | 40 | 归档（含 21 个 `diag` 编译产物、7 个别项目脚本、6 个 NapCat 排障脚本、中继工具） |
| **合计** | **699** | |

**保留 68 个文件**（含 `docs/` 的 2 份），其中真正的活代码是 `client/src` 的 23 个 Java。
最重的两块是 `ui/screens/ChatScreen.java`（931 行）与 `ui/screens/Tabs.java`（887 行）。

### 5.4 唯一保留的历史文档：`docs/protocol.md`

私有行协议 v1.0 的完整规格（`REG` / `LOGIN` / `ADDF` / `FR_ACK` / 状态码 / 转义规则）。
代码要退役它，文档要留着，两个理由：

1. **它是旧架构唯一的契约记录。** 旧客户端那 23 个 UI 类为什么那样取数据、`FL` 行为什么长到
   撞缓冲、为什么状态用 1/2/3 编码，答案都在这份文档里。没有它，交接时只能靠读代码猜。
2. **它是"为什么必须重写"的证据链。** 一个没有账号体系、没有群聊、没有历史查询的自研行协议，
   把两跳两协议的成本压在了最难维护的那一端。

按 `docs/protocol-j2qq-legacy.md` 归档更清楚，但保留原文件名也可以 —— 只要别放进 `src/`。

---

## 6. 已知坑（每条都能省半小时）

1. **`message_sent` 会被静默吞掉。** 若按 `post_type == "message"` 分发事件，`message_sent`
   不匹配任何分支就丢了 —— 后果是别的终端（电脑 QQ）发的消息在手机上永远看不到。
   旧 `bridge/` 的 `QQBridge.onEvent` 就是这个写法。
2. **头像走明文 HTTP。** `http://q1.qlogo.cn/g?b=qq&nk=<qq>&s=100` 是 http，能用；
   但 QQ 媒体 URL 常是 https，J2ME 没有 TLS。旧 `ImageLoader` 的策略是失败后把
   `https://` 换成 `http://` 重试一次，**保留这个降级**。
3. **读帧必须按长度读满。** 旧的 `NetThread.readLine` 用固定 2048 字节缓冲，超长部分静默丢弃，
   还可能在 UTF-8 多字节序列中间截断 —— 表现是"好友列表尾部丢失、长消息乱码"。
4. **`Hashtable` 不存 null。** JSON 的 null 用 `Json.NULL` 哨兵，访问器把哨兵当"没有"。
5. **`client/dist/J2QQ.jad` 里有 `J2QQ-Server: <host>:<port>`** —— 硬编码隧道残留，重写时删掉。
   但 `QQMidlet.applyServerProperty()` 那套"打包时写入零配置地址"的机制值得保留并升级成
   `J2QQ-OneBot: ws://...`。
6. **老机 CPU 慢。** 扫 500 KB JSON 可能好几秒，必须给进度提示、别放 UI 线程。
7. **仓库没有 `.git`。** 任何删除动作之前先 `git init` 并提交基线，否则不可回滚。
8. **JDK 25 的 `new Long(...)` 会报 deprecated 警告**，但 CLDC 上不能指望 `Long.valueOf`，
   保留构造器写法，用 `-Xlint:-options` 压掉无关噪音即可。

---

## 7. 待办与完成判据

按顺序做，每步都有可检查的判据。

| # | 任务 | 完成判据 |
|---|---|---|
| 1 | `git init` + 基线提交 | `git log --oneline` 有一条，`git status` 干净 |
| 2 | 按 §5.3 清洗、按 §5.2 迁移 | `src/` 下 `findstr /s "qq.client.net.Protocol" src\*.java` 无输出 |
| 3 | `net/OneBotWs.java`：握手、帧、掩码、ping/pong、重连 | KEmulator 里连上协议端，日志打出真实 user_id |
| 4 | `onebot/Api.java`：动作调用 + `echo` 关联 + 回调表 | 发出一条 `send_private_msg`，返回 `message_id > 0` |
| 5 | `model/` + `onebot/EventParser` | 收到一条私聊消息，HomeScreen 出现对应会话 |
| 6 | `store/Rms.java` | 重启 MIDlet 后好友列表与分组仍在 |
| 7 | UI 数据源改造（ChatScreen / Tabs / HomeScreen） | 双向收发通，撤回与戳一戳有显示 |
| 8 | 删死界面 + 补权限 | `jar tf` 无 `javax/microedition`；jad 有三条 `MIDlet-Permissions` |

已完成的地基：`net/Json.java`（流式解析 + 序列化）、`net/Base64.java`、`test/JsonSelfTest.java`（42 项断言全过）。
这三个不含任何旧项目的假设，可以直接搬到目标结构里。

---

## 8. 合规

桥接版用第三方协议登录 QQ 有封号风险（现在这条链路要退役，但风险说明仍适用于协议端一侧），
建议只用小号。在中国大陆面向公众提供即时通讯服务需要 ICP 备案/许可并履行内容管理义务。
README 里保留这段免责。
