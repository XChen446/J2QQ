# J2QQ 项目全景与协作约定（AGENTS.md）

> 给每一个刚进入本仓库的 agent / 开发者。**这是每个会话的首屏上下文**：读完这一篇，你应该知道项目是什么、当前做到哪、哪些红线不能碰、代码如何分层、数据模型长什么样、怎么构建验证、哪些坑已经踩过。
>
> 文档分工：
> - [README.md](README.md)：面向使用者与贡献者的功能、部署、构建和限制说明。
> - [AGENTS.md](AGENTS.md)：本文，项目全景与协作规则。**每个会话先读这篇**。
> - [HANDOVER.md](HANDOVER.md)：详细的决策记录、验收证据和历史踩坑。
> - [docs/protocol-j2qq-legacy.md](docs/protocol-j2qq-legacy.md)：已退役的私有行协议存档，**不要按它改代码**。
>
> 代码是最终事实；文档与代码冲突时，以当前源码为准，并顺手修正文档。

## 0. 一句话

**J2QQ 是运行在 J2ME 手机（CLDC 1.1 / MIDP 2.0 子集）上的 OneBot 11 应用端**：手机通过 WebSocket + HTTP 直连 OneBot 11 协议端，自己收事件、发消息，不再有任何桥、私服或私有行协议。

```
旧: J2ME 手机 --私有行协议(5933/5934)--> Java 桥 --OneBot 11--> 协议端
新: J2ME 手机 --OneBot 11 over WebSocket--> 协议端
```

## 1. 当前状态（先看这一节）

- **重写已经完成**：手机端是 OneBot 11 应用端，旧的桥、私服、私有行协议全部退役。
- 三条验收判据都已达成：
  1. `jar tf` 里没有 `javax/microedition`；jad 里有六条 `MIDlet-Permissions`；
  2. KEmulator nnmod 2.22.1 + 真实协议端验证过 `get_login_info`、私聊/群聊收发；
  3. `src/` 下不存在对 `Protocol` / `NetThread` / `Session.login` 的引用。
- 当前仓库只有 `src/` 是活代码；旧的客户端/桥/私服/部署脚本留在 `legacy/`，**已 gitignore，不在构建和运行路径中，也绝不作为参考实现**。
- 已实现功能：私聊/群聊文本、图片、收藏表情、JSR-135 语音发送与播放；输入栏 `+` 的图库/拍摄抽屉；消息提示音(默认关闭，设置里有 0–100 音量滑条)；历史回填和向上分页；撤回；群通知/戳一戳；会话列表 RMS 缓存、消息置顶/免打扰和冷启动近似未读；好友分组、群列表；群头像和群聊发言人；全屏看图；自带 TLS 1.0–1.3（含会话恢复和 0-RTT）；断线重连；后台保活设置；离线演示模式。
- 唯一门禁是 `check.bat`（最多 475 项断言）；产物只通过 `build.bat` 生成：
  - `bin/J2QQ.jar`：最终 jar；
  - `bin/J2QQ.jad`：含六条权限。
- 仍然受限或未做的事项见 §12；不要因为“顺手”去补兜底逻辑。

## 2. 不能碰的硬约束

### 2.1 CLDC 1.1 子集（最容易踩死的地方）

客户端只能用 CLDC 1.1 里存在的 API，且只能用 Java 8 语法编译。

- 可用：`StringBuffer`、`Hashtable`、`Vector`、`ByteArrayInputStream/ByteArrayOutputStream`、`Integer` / `Long`、`java.util.Random`、`Thread`、`synchronized`/`wait`/`notify`。
- **不可用**：泛型、增强 for、`StringBuilder`、`String.split`、`String.isEmpty`、`HashMap`、`java.util.Base64`、`SecureRandom`、`Random.nextBytes`、`java.util.regex`、`java.util.concurrent`、`Thread.setDaemon`。
- `Hashtable` 不存 null；JSON 的 null 用 `Json.NULL` 哨兵，取不到键时用 `Json.str`/`Json.lng` 等访问器，不要拿返回的 `null` 直接进 `Hashtable`。
- `model/` 包**不能依赖 MIDP**：`Message.img` 声明成 `Object` 而不是 `javax.microedition.lcdui.Image`，就是为了让模型在桌面 JDK 上自测。新增模型字段时保持这条。
- `-source 8 -target 8` 只保证语法，不保证 CLDC 上有那个 API。**每个新类都必须能在裸 JDK 上跑自测**（参照 `test/JsonSelfTest.java` 和 `check.bat`）。
- 语言细节：泛型擦除没了、匿名内部类可以、枚举要小心（CLDC 无 `Enum`，用 `int` 常量）；没有 `String.format` 等桌面便利方法。

### 2.2 构建和字节码（两条历史级坑）

- `check.bat`：唯一门禁，语法检查 + 全部离线自测。提交前必须退出 0。
- `build.bat`：七步产物链：桩库 → 编译 → 资源 → 构建 fixer/checker → jar + ClassFixer → 校验 → jad。**不要手改 jar，也不要跳过 ClassFixer。**
- `tools/stubs/` 只有 .java 源码：必须先用 `javac -source 8 -target 8 -d bin\stubs` 编成 classpath，再编译 `src`，并加 `-sourcepath src -implicit:none`，否则 javac 会把桩库源码一起编进输出目录。
- **最终 jar 里不能有 `javax/microedition` 的 class**（`build.bat` 第 6 步强制检查）。混进去真机会报 `MIDlet cannot be cast to javax.microedition.midlet.MIDlet`。
- **class 文件版本必须 ≤ 48**，并且**不能带 `MethodParameters` 属性**：
  - KEmulator 的 `CustomClassAdapter` 拒绝 ≥ 49 的版本；
  - javac 25 会给匿名内部类构造函数写 `MethodParameters`，KEmulator 的 ASM 没实现 `visitParameter`，会以很远的 `NoClassDefFoundError` 爆出来；
  - `tools/ClassFixer.java` 负责降版本、去掉该属性，并把 javac 8 生成的 `StringBuilder` 常量池引用重写成 CLDC 1.1 的 `StringBuffer`；`tools/ClassCheck.java` 负责验证版本、MethodParameters 和 CLDC 禁用类引用。
- **preverify 由 `build.bat` 第 6 步做**：`tools/proguard/lib/proguard.jar`（ProGuard 6.2.2）+ `-microedition`，`-libraryjars` 用环境变量 `J2QQ_RT8` 指向的 **JDK 8 `rt.jar`** 和 `bin\stubs`（ProGuard 6.2.2 读不了 JDK 25 的 jmod，最高只认 class 57）；`J2QQ_RT8` 没设或文件不存在，构建直接失败。产物 class 仍是 48，多出 CLDC 的 `StackMap` 属性（`StackMapTable` 还在，v48 下 JVM 忽略它）。
- `.bat` 必须 **CRLF + 纯 ASCII**；不要用 LF 保存，也不要在里面写中文注释。修改脚本后注意检查编码。
- 产物在 `bin/`（gitignore）。构建日志、测试证书、临时 jar 都不入库。

### 2.3 权限和清单

`tools/make-jad.ps1` 生成的 jad 必须同时有这六条 `MIDlet-Permissions`：

```
javax.microedition.io.Connector.socket
javax.microedition.io.Connector.http
javax.microedition.rms
javax.microedition.io.Connector.file
javax.microedition.media.control.RecordControl
javax.microedition.media.control.VideoControl.getSnapshot
```

- 前三条是最初的验收项，第四条是语音发送，第五条 `Connector.file` 是 JSR-75 保存到手机/相册浏览，第六条是相机快照。
- 支持三种配置来源，优先级从高到低：
  1. manifest 的 `J2QQ-OneBot`（`ws://...`）和可选的 `J2QQ-Token`；
  2. RMS 里保存的上游地址/token（连接页填写）；
  3. 都没有时进连接页。
- `J2QQ-Demo: true` 会走离线演示模式，不连网络。
- **jar 旁边的同名 `.jad` 会盖掉 manifest 属性**：MIDP 里 JAD 属性优先，`J2QQ-OneBot` / `J2QQ-Demo` 会被读成 null。测试时别把同名 jad 放在 jar 旁边。

### 2.4 协议与降级规则

- 上报格式必须是 **array**（`message` 是消息段数组）；客户端不做 CQ 码字符串解析。
- 必须打开**上报自身消息**；否则电脑 QQ 发的消息不会推给手机。
- WS 的 `ws://` 或 `wss://` 必须可达；HTTP API 与 WS 必须在同一 `host:port`（路径前缀沿用）。
- **协议端部署要求（大字段流式发送）**：协议端必须接受 WebSocket 分片（`CONTINUATION`），并按需调大入站消息/帧上限（如 SnowLuma 适配器的 `maxPayloadBytes`）。该上限按拼装后的整条消息计算，不是客户端单个 32KB 分片；默认 100 MiB 可能不足。即使调大，也绕不过协议端自身的 JSON/字符串上限（例如 Node V8 的 `0x1fffffe8`≈512M 字符）。
- **前提扩展接口**（不是可选项，不做兜底/降级）：
  - `get_friends_with_category`（好友分组）
  - `get_group_msg_history` / `get_friend_msg_history`（历史回填/分页）
  - 不支持的后果只是没有分组名/历史消息；不提示、不切换模式、不造假数据。
- 可选扩展：`fetch_custom_face`（收藏表情 URL 列表；不支持时面板为空）；`get_recent_contact`（仅用于冷启动近似“有新消息”，不支持/占位实现时静默忽略）；`get_record`（语音转码；不支持时退回语音直链，SILK 明确报错）。
- OneBot 11 没有 `get_supported_actions`（那是 OneBot 12）；不要假设能枚举能力。对已知扩展只能直接试，失败按不支持处理。
- **传输按动作裁定**：同一动作只走固定通道，不做 HTTP↔WS 自动 fallback；确需临时改道必须在代码注释或提交信息说明哪条、为什么。

### 2.5 线程规则

`Session` 有四个线程域：

- **WS 线程**：读帧、解析事件（`OneBotWs` / `Api`）。
- **WS 发送线程** 由 `Api` 管理，串行处理请求、流式编码和响应超时。禁止在 UI 线程同步写帧。
- **HttpApi 工作线程**：只读请求、列表/资料/历史回调（`HttpApi`）。
- **UI 线程**：所有对 `friends` / `groups` / `chats` / `conversations` 的改动，以及所有界面回调和重绘。

跨线程通过 `Session.postEventAt()` 或 `Session.postAccountEvent()`（内部是 `display.callSerially`）。不要在 WS/HTTP 回调里直接改集合或碰 `ChatScreen`；在回调里先做局部解析，再把结果交给 `postEvent`。`ImageLoader`、`VoiceRecorder` 的回调也在工作线程上，调用方要切回 UI 线程（`ChatScreen` 已有这套处理）。

### 2.6 Git 与开源卫生

- **永远不要 amend 或 rebase 历史**，也不要 force push；清理靠新提交。
- 提交信息统一 `<type>: <中文简述>`（如 `feat: ...`、`fix: ...`、`docs: ...`、`refactor: ...`）。
- **测试用 token / 真实 QQ 号 / 昵称 / 隧道 hostname / 截图不入库**；带 token 的临时 jar 只放 `bin/`（gitignore），测完删除。README 里的地址和 token 必须是占位符。
- `legacy/` 里有旧部署配置和历史凭据，**绝不能被整目录打包**，也不能被代码引用；发布用 git 跟踪内容或 `git archive`。
- 不要把绝对路径、个人邮箱、个人代理环境写进代码或新文档。

### 2.7 版本号与发布（bump 时看这里）

**唯一来源是仓库根目录的 `VERSION`**（单行 `MAJOR.MINOR.PATCH`）。源码、`META-INF/MANIFEST.MF`、`make-jad.ps1` 里都不许再出现版本字面量。

构建注入链：

- `tools/make-version.ps1`：读 `VERSION` → 写出 `bin\MANIFEST.MF`（把 `META-INF\MANIFEST.MF` 里的 `@VERSION@` 占位符替换掉）和 `bin\gen\com\qq\client\BuildInfo.java`；
- `tools/make-jad.ps1`：自己读 `VERSION` 填 `MIDlet-Version`，没有 `-Version` 参数；
- `build.bat` 第 7 步之后跑 `make-version.ps1 -Verify`，校验 jar 内 manifest 与 jad 是同一个版本，不一致直接失败；
- `check.bat` 第 2 步也会先生成 `BuildInfo.java`——`src/` 里没有这个类，只有 `bin\gen` 下有，别在源码里手写它。

运行时怎么知道版本：

- `QQMidlet.getVersion()` 先读 `getAppProperty("MIDlet-Version")`（MIDP 里 **JAD 优先于 manifest**），属性缺失时退回 `BuildInfo.VERSION`；设置页「关于」和「我的」里的关于弹窗显示的就是它。
- `AppInfo.USER_AGENT` = `J2QQ/<VERSION> (J2ME; CLDC-1.1)`，由 `BuildInfo.VERSION` 拼出来，HTTP 请求和 WS 握手都用它。

**bump 版本号的步骤**（顺序不能少）：

1. 只改 `VERSION`（例：`2.0.0` → `2.1.0`）；`META-INF/MANIFEST.MF` 里的 `@VERSION@` 不要动。
2. 跑 `check.bat` 与 `build.bat`，都要退出 0（`build.bat` 自己会 `-Verify`）。
3. 提交；再打 tag `v<VERSION>` 并 push（例：`git tag v2.1.0 && git push origin v2.1.0`）。
4. `gh workflow run release.yml -f tag=v2.1.0`；`release.yml` 会先校验 tag 与 `VERSION` 一致，不一致直接失败。

注意：

- `VERSION` 必须是 `MAJOR.MINOR.PATCH`，脚本用正则拒绝别的写法。
- 不要手改 `bin\MANIFEST.MF`、`bin\J2QQ.jad` 或 jar 里的 `MIDlet-Version`——那只是注入结果，下次构建就被覆盖。
- `tools/diag/MANIFEST.MF` 里的 `1.0.0` 是诊断小程序自己的清单，与主版本无关。
- 改了注入脚本或 manifest 模板后，`build.bat` 末尾的 `-Verify` 是最后一道闸。

## 3. 目录地图

```
j2qq/
├─ src/com/qq/client/
│  ├─ QQMidlet.java        MIDlet 入口；启动决策（Demo / 直连 / 连接页）
│  ├─ AppInfo.java         应用自报身份；USER_AGENT 由 BuildInfo.VERSION 拼出
│  ├─ BuildInfo.java       构建生成（bin\gen），版本号来自根目录 VERSION
│  ├─ Session.java         会话中枢：连接、联系人、会话、事件分发、发送、缓存调用
│  ├─ Settings.java        上游地址、token、keepAlive（RMS j2qq_upstream）
│  ├─ model/
│  │  ├─ Friend.java       私聊好友/群的会话主体；key() 会话键；行编解码
│  │  ├─ Group.java        get_group_list 的群列表项；toFriend()
│  │  ├─ Message.java      聊天气泡模型；ST_* / MEDIA_*；图片/语音字段
│  │  ├─ ForwardEntry.java get_forward_msg 的单条转发记录
│  │  ├─ GroupMember.java  群成员只读模型(宫格/群内名片)；群名片优先
│  │  ├─ QzoneFeed.java      空间好友动态卡片
│  │  ├─ QzoneFeedPage.java  空间动态分页
│  │  ├─ QzoneDetail.java    说说详情/评论
│  │  ├─ QzoneComment.java   空间评论
│  │  ├─ QzonePost.java      自己空间说说
│  │  ├─ QzonePostPage.java  自己空间分页
│  │  ├─ QzoneProfile.java   空间资料
│  │  ├─ QzoneRawFeed.java   空友爱看/主页原始 feed 包装
│  │  ├─ Conversation.java 会话列表缓存：key/time/unread/lastSeen/preview/hasNew/pinned/muted
│  │  └─ Presence.java     在线状态常量与自身状态推导
│  ├─ net/
│  │  ├─ OneBotWs.java     WS 连接线程：握手、事件、发送队列、重连
│  │  ├─ WsFrame.java      WS 帧编解码（纯 java.io，可离线测试）
│  │  ├─ Json.java         自写流式 JSON 解析（无反射/泛型）
│  │  ├─ Base64.java       自写 Base64
│  │  ├─ Sender.java       发送接口（OneBotWs 实现）
│  │  ├─ ImageLoader.java  异步图片/头像/原始字节加载；三个 StepPool
│  │  ├─ NativeGifPlayer.java 全屏看图的可选 MMAPI image/gif 原生播放
│  │  ├─ StepJob.java      `step/isDone/result/close` 任务接口
│  │  ├─ StepPool.java     固定 worker + park/resume + parked 上限
│  │  ├─ HttpJob.java      HTTP StepJob（平台 HttpConnection）
│  │  ├─ HttpsJob.java     HTTPS StepJob（自带 TLS）
│  │  ├─ HttpFetch.java    HTTPS GET（TLS + 极简 HTTP，支持 0-RTT）
│  │  ├─ StreamPayload.java 流式发送原始字节源接口
│  │  ├─ StreamSender.java  流式文本帧发送接口
│  │  ├─ TextStream.java    prefix + 现场 Base64(payload) + suffix 流
│  │  ├─ MediaType.java     媒体魔数/后缀嗅探
│  │  ├─ MediaDownloader.java 远程媒体流式写本地临时文件
│  │  ├─ NotifyTone.java    MMAPI playTone 提示音(两音,300ms 节流)
│  │  ├─ VoicePlayer.java   JSR-135 播放(AMR/WAV/MP3 + PlayerListener)
│  │  ├─ VoiceRecorder.java JSR-135 录音线程与生命周期
│  │  ├─ FileStreamPayload.java 本地文件型 StreamPayload(按块读/关闭删除)
│  │  └─ FileUtil.java     本地文件（保存媒体等）
│  ├─ onebot/
│  │  ├─ Api.java          WS 动作/echo 匹配/Sink/Result；发送与撤回
│  │  ├─ HttpApi.java      HTTP/1.1 只读动作：keep-alive、chunked、Bearer、退避
│  │  ├─ EventParser.java  事件归一（message/message_sent/notice/meta/历史消息）
│  │  ├─ QzoneParser.java   QZone 扩展响应 → 轻量模型
│  │  └─ Segment.java      消息段数组 ↔ 显示文本；媒体段 URL/类型；出站段构造
│  ├─ tls/
│  │  ├─ TlsConnection.java TLS 1.0–1.3 握手 + 记录层
│  │  ├─ TlsSession.java / TlsSessionCache.java 会话恢复
│  │  ├─ P256.java / Ecdsa.java / Pss.java / TlsCert.java
│  │  ├─ Aes.java / AesGcm.java
│  │  └─ Sha256/Sha1/Md5/Hmac/Hkdf/TlsPrf.java
│  ├─ store/Rms.java       RMS 持久化：friends/groups/self/chats/faces
│  └─ ui/
│     ├─ UIManager.java    全屏 Canvas 与屏幕栈/弹层/原生 TextBox 协作
│     ├─ Screen.java / Widget.java / Button / Field / Label / CheckBox / ListView / UI / AvatarView
│     └─ screens/
│        ├─ HomeScreen.java      主界面 + 五个标签（Tabs）
│        ├─ Tabs.java            消息 / 好友 / 群 / 空间 / 我的；空间聚合页
│        ├─ ChatScreen.java      聊天页：气泡、历史、看图、语音、撤回菜单
│        ├─ ConnectScreen.java   连接页
│        ├─ ProfileScreen.java   资料页
│        ├─ SettingsScreen.java  设置页
│        ├─ PickerScreen.java    相册/文件选择
│        ├─ CameraScreen.java    相机实时取景/拍照/录像/确认页
│        ├─ MediaPlayerScreen.java 聊天视频/音频播放页(落盘/播放/停止/重播)
│        ├─ QzoneScreen.java    空间动态列表/说说详情(只读)
│        ├─ QzoneOwnScreen.java 我的空间:资料/说说/删除/改权限
│        ├─ QzoneComposeScreen.java 发说说(文字+图片+可见范围)
│        ├─ QzonePublicScreen.java 空友爱看原始推荐 feed 子集
│        ├─ ForwardPickerScreen.java 转发目标选择页
│        └─ ForwardViewScreen.java 转发的聊天记录只读页
├─ test/                  可在桌面 JDK 直接跑的离线自测
├─ tools/stubs/           MIDP 桩库（仅编译用，不打包）
├─ tools/ClassFixer.java  降版本/去 MethodParameters/重写 StringBuilder
├─ tools/ClassCheck.java  校验版本/属性/CLDC 引用
├─ tools/make-jad.ps1     生成 jad
├─ META-INF/MANIFEST.MF   MIDlet 清单
├─ docs/                  历史协议与研究稿（见 §13）
├─ legacy/                旧私服/桥/部署脚本（gitignore，勿用）
├─ bin/                   构建产物/临时测试文件（gitignore）
├─ build.bat / check.bat
└─ README.md / HANDOVER.md / AGENTS.md
```

## 4. 启动、连接与事件流

### 4.1 启动

`QQMidlet.startApp()` 的决策顺序：

1. 读 `Settings.load()`（RMS 里的上游地址/token/keepAlive）；
2. 读 manifest 的 `J2QQ-OneBot` / `J2QQ-Token`，非空时覆盖 RMS 配置（零配置分发）；
3. `session.prepareCache(Settings.upstreamUrl)` 先按上游地址校验/清理 RMS 缓存（上次清库中断留下的 `j2qq_invalid` 标记也在这里补清）；
4. 若 `J2QQ-Demo: true` → `session.seedDemo()` + `HomeScreen`；否则有上游地址 → `HomeScreen` 并立刻 `session.connect(url, token)`；都没有 → `ConnectScreen`。
5. **缓存不在启动时直接上屏**：`handleLogin` 拿到 `get_login_info` 的 self_id 后，与 `Rms.loadSelf()` 比较；一致才在 `EVT_LOGIN_OK` 的 UI 分发里 `loadCached()`，不一致发 `EVT_ACCOUNT_RESET` 清库。确认前不显示旧缓存、`selfVerified=false` 时发送一律失败。

`pauseApp()`：默认保持连接；设置里关掉「后台保持连接」后才断网，`startApp()` 再走轻量重连。

### 4.2 连接和加载顺序

`Session.connect()` 同时构造 `HttpApi`（HTTP 读取）和 `OneBotWs`（WS 事件/发送），然后 `ws.start()`。`Session.onOpen()`：

- 首次连接（`!fullLoaded`）→ `fullLogin()`：`get_login_info` → 得到 self_id/昵称 → 再拉 `get_status` / `get_version_info` / `get_friend_list` / `get_group_list` / `get_friends_with_category`；
- 重连（`fullLoaded`）→ `reconnectProbe()`：只发 `get_login_info`；self_id 不变就只恢复在线态，不重拉列表/分组/版本；self_id 变了才走完整加载；
- 首次完整加载以 `friendsLoaded && groupsLoaded` 都成功标记 `fullLoaded`。
- 自动断线递增 `dataEpoch`，登录、状态、空间请求继续按连接校验。聊天消息、撤回、发送回执、历史与收藏表情按 `accountEpoch` 投递，主动断开或换号时才作废。WS listener 还比较 `holder[0] == ws`，避免旧连接调用到新 `Api`。
- `selfVerified` 只在 UI 分发 `EVT_LOGIN_OK` 时置 true；`connected()` 和所有 send 入口都检查它。

### 4.3 事件与响应

- **WS 线程**：`OneBotWs` 读帧 → `Json` → `EventParser.parse()` → 按事件类型投递到 UI。
- **HTTP 线程**：`HttpApi` 的响应在回调里解析；大列表/历史用 `Sink` 流式消费或 `collect` 物化局部 Vector，再 `postEvent`。
- **UI 线程**：`Session.dispatch()` 更新 `friends/groups/conversations` 并通知当前 `ChatScreen` / `HomeScreen`。
- 发送：`ChatScreen` 先插入本地的“发送中”气泡；`Session` 调 `Api` 发 WS 动作。WS 响应必须原样回传请求的 `echo`；`Api.readEnvelope` 先把 `data` 物化，`finish` 只在 echo 匹配后交给 Sink（错 echo 的 data 不会污染当前请求，空 echo 也不放行）。气泡不按"[图片]"等文案认领；回显先到时作为独立消息存在，等 `EVT_SEND_OK` 的 localId+message_id 到 `markSent` 时按协议编号合并并删重复。
- 事件号定义都在 `Session` 顶部（`EVT_LOGIN_OK`、`EVT_MSG`、`EVT_HISTORY`、`EVT_HISTORY_OLDER` 等）；新增事件必须同步分发和 UI 处理。

## 5. 数据/领域模型（当前实现）

> 这一节是当前代码的事实描述，给模型评审/改造提供底图。不要把它当成“设计已经完美”的背书。

### 5.1 实体

| 类 | 关键字段 | 身份/职责 | 持久化 |
|---|---|---|---|
| `Friend` | `long id`、`int kind`（0 私聊/1 群）、`name`、`remark`、`unread`、`status`、`category` | 会话主体，同时表示好友和群；`key()` 返回 `u<id>` / `g<id>`，**会话唯一标识是 key，不是昵称**；`idOf/kindOf/placeholderName` | `toLine/fromLine`：id、kind、name、remark、category；保留转义（反斜杠 / 制表符 / 换行） |
| `Group` | `long groupId`、`String groupName`、`int memberCount` | 仅表示群列表项；生命周期与会话不同（登录时全量拉取 vs 消息触发创建）；`toFriend()` 转成群会话 | `toLine` = groupId、memberCount、Friend.toLine |
| `Message` | `text`、`me`、`time`（秒）、`localId`（本地乐观气泡标识）、`id`（协议 message_id，可 null）、`seq`（long）、`state`、`media`、`mediaUrl`、`imgState`、`imgW`、`imgH`、`img`、`gif`、`failWhy`、`sender`、`senderId`、`rawSegments`（≤32 段/约32K字符）、`rawSegmentsTruncated`、sender 快照（`senderNickname/senderCard/senderRole/senderLevel/senderTitle`）、事件元数据（`subType/messageType/rawMessage/font/messageFormat`、匿名三字段） | 一条聊天气泡；`state` 为 `ST_NORMAL/RECALLED/SYSTEM/SENDING/FAILED`；`media` 为 `MEDIA_TEXT/IMAGE/FILE/VOICE`；`countable()` 排除系统行/撤回行和空文本；`localId` 与 `id` 分离，回显/回执只更新协议字段 | 不持久化；只活在 ChatScreen 的消息列表里 |
| `Conversation` | `key`、`preview`、`time`、`unread`、`lastSeen`、`hasNew`、`pinned`、`muted` | 会话列表轻量缓存；`unread` 只有本次运行内准确；`hasNew` 是跨重启保留的近似未读标志；`pinned`/`muted` 为本地会话设置 | `toLine/fromLine`：前 6 列同旧格式，后两列 pinned/muted 可选；旧 5/6 列行仍可读且默认 false；preview 压成单行 |
| `Presence` | 常量 `OFFLINE/ONLINE/BUSY/AWAY/UNKNOWN` | 好友列表没有在线状态，好友一律 `UNKNOWN`；自身状态由 `get_status` 的 online/good 推导 | 不持久化（`Friend.status` 也只是内存字段） |

补充规则：

- 模型中的“空”与“缺失”：字段多为 `String` 或 `long`，没有统一的 Optional；`Message.id == null` 表示没有 message_id，`seq == 0` 表示协议端未给；`Message.time <= 0` 时 `EventParser` 用客户端当前时间补上。
- `Message.sender` 只在**群聊且非自己**的消息里由 `EventParser` 填充；`senderId` 对所有消息尽力保留（群聊匿名消息清零），自己发的群消息预览会回退到 `Session.user`。sender 快照字段（`senderNickname` 等）对所有消息尽力保留，私聊也有。
- `Message.rawSegments` 直接引用解析出的 message 段数组（不存整个事件）；单条超过 32 段或原始段树超过约 32K 字符不保留并置 `rawSegmentsTruncated=true`，留待 `get_msg` 兜底。
- 群聊会话预览格式为 `发送者: 内容`（QQ 习惯）；私聊预览就是文本；撤回/系统行不参与预览。
- `Message.countable()` 排除 `ST_SYSTEM` / `ST_RECALLED` 和空文本。
- `ChatScreen.getLastPreview()` 负责生成最近一条可计数消息的预览；实时消息、历史回填、RMS 缓存最终都走同一个方法。

### 5.2 RMS 持久化

`store/Rms.java` 只有字节搬运，行编解码在 model 层，方便桌面自测。七个 RecordStore：

| store | 内容 | 上限/格式 |
|---|---|---|
| `j2qq_friends` | `Friend` 行 | 最多 4000 条；一行一个对象 |
| `j2qq_groups` | `Group` 行 | 最多 4000 条 |
| `j2qq_self` | `selfId\t nickname` | 1 条 |
| `j2qq_chats` | `Conversation` 行 | 最多 300 条 |
| `j2qq_faces` | 收藏表情 URL | 最多 200 条 |
| `j2qq_meta` | 缓存归属的上游地址 | 1 条 |
| `j2qq_invalid` | 清库中途掉电标记 | 清完所有账号库后才删除 |

- 每个对象一条记录（不是整个列表一条），绕开某些机型 RMS 单条记录 64KB 的限制，也让一条坏记录只影响一条。
- 写：`writeAll` 先 `clear`，第一条写 `#J2QQ-CACHE 1\t<条数>` 头，再逐条 `addRecord`；读：`readAll` 校验条数，不匹配（半份写入）就整份丢弃，旧版无头数据仍兼容读取。**没有 schema 版本/迁移**：`fromLine` 只按当前字段数解析，字段变化要自己兼容或清空重建。
- 所有缓存保存由 `Session` 的单写线程执行，调用线程先生成不可变行快照；`enqueueSave` 会把同类“还没开始”的旧任务丢掉只留最新一份（wait=true 的除外），朋友/群在上限 4000 内才序列化；会话缓存 500ms 窗口内合并一次写盘；`Rms.LOCK` 只做最终 I/O 串行化，不要绕过 `Rms`/`Session` 直接写。
- `clearAccountData` 先写 `j2qq_invalid` 标记，再按 chats/faces → friends/groups → self 的顺序清；中途掉电下次 `prepareCache` 会重试。`Session.loadCached()` 已不在 startApp 调用，只在 `EVT_LOGIN_OK` 且 self_id 一致时恢复。
- `Settings` 独立使用 `j2qq_upstream`，格式为 `url\n token\n keepAlive\n notifySound\n notifyVolume`（第 4/5 列可选，旧 3 列行默认提示音关、音量 60）；**token 明文存 RMS**（J2ME 没有密钥库；这是已知限制）。
- 会话正文不入 RMS；重启后进入聊天页再走历史接口回填。`Conversation` 只够消息页冷启动画一行。
- 读缓存后 `Session.loadCached()` 把 friends/groups/self/chats/faces 填入内存集合；若协议端数据成功返回，会覆盖并重新保存。冷启动时旧 `unread>0` 先降成 `hasNew=true`（现在该标志也入行，不会因下次保存变 0 而丢红点）。

### 5.3 Session 运行时状态

- `public Vector friends`（Friend，私聊联系人）、`public Vector groups`（Group）、`public Vector favoriteFaces`（String URL）。
- 私有 `Hashtable chats`（key → ChatScreen）、`Hashtable conversations`（key → Conversation）。
- `long qq`、`String user`、`int status`、`String versionInfo`、`boolean demoMode`、`boolean fullLoaded`。
- `ChatScreen` 的消息列表（`Vector msgs`）是界面层状态；Model `Message` 本身不持有列表归属。
- `Friend` 的持久化行**不包含** `unread`/`status`；这些是运行时状态。

### 5.4 当前模型里值得在评审中确认的点

- 身份：`Friend.key()` 的 `u/g` 前缀是唯一键；某些地方直接 `Long.parseLong(key.substring(1))`，非法 key 会得到 0；协议端 id 是 int64。
- 模型与 UI：`Message` 同时携带协议字段（id/seq/mediaUrl/senderId）和 UI 状态（img/imgState/failWhy/state）；图片解码对象用 `Object` 存。要在“可测试”和“职责清晰”之间取舍。
- 语义：`unread` 仅本次运行准确，`hasNew` 是近似并随 `Conversation` 行持久化；冷启动显示“有新消息”而不是准确数字。`pinned` 只影响消息列表排序与行底色；`muted` 保留 `unread` 但只显示灰点、`unreadContribution()` 返回 0（不计入 tab 总数），取消免打扰后恢复计数。
- 持久化：没有 schema 版本；`writeAll` 先清空重写，靠首条计数头检测半份快照并丢弃；RMS 里 token 明文。
- 规模：每会话最多 500 条消息（满窗停止继续翻页）、ChatScreen 缓存目标 24 个（界面栈中/待发的不逐出，极端可超）；图片解码缓存约 2MB、原始字节约 2MB、失败项 30s 过期；会话列表 300、收藏 200、联系人 4000 是落盘上限。

## 6. OneBot 11 契约与传输分工

### 6.1 用到的标准动作和事件

- WS 动作（发送/撤回）：`send_private_msg`、`send_group_msg`、`delete_msg`。
- HTTP 动作（只读）：`get_login_info`、`get_status`、`get_version_info`、`get_friend_list`、`get_group_list`、`get_friends_with_category`、`get_group_info`、`get_stranger_info`、`get_group_member_list`、`get_group_member_info`、`get_group_msg_history`、`get_friend_msg_history`、`get_msg`、`get_forward_msg`；资料页还会尽力调用扩展动作 `get_group_file_system_info`（群文件统计）与 `get_profile_like`（名片赞）；语音播放会尽力调用 `get_record`（把 SILK 转成 AMR/WAV/MP3，失败退回直链）。
- 事件：`message`、`message_sent`、`notice`、`request`、`meta_event`（含 heartbeat/lifecycle）。`message` 和 `message_sent` 都归一为 `KIND_MESSAGE`；`message_sent` 的私聊对方在 `target_id`；群消息忽略 `target_id`。
- `get_friend_list` 只有 `user_id` / `nickname` / `remark`：没有分组、没有在线状态。
- 历史接口返回的条目没有 `post_type`，但字段形状和 message 一样；`EventParser` 也接受这种条目（必须走同一套解析，否则会是两套消息模型）。

### 6.2 WS + HTTP 分工（不要改回纯 WS）

| 通道 | 使用场景 | 关键性质 |
|---|---|---|
| WS (`OneBotWs` + `Api`) | 事件推送、发送/撤回 | 一条长连接；请求串行队列；写完后等待响应 20s；发送不自动重试 |
| HTTP (`HttpApi`) | 登录信息、状态、版本、好友/群/分组/资料、历史 | 独立 keep-alive 单连接；一问一答；20s 超时；大列表/历史不堵 WS 发送 |

- HTTP 端点从上游地址推导：`ws://host:port/prefix` → `http://host:port/prefix/<action>`；`wss://` → `https://`；端口沿用，缺省 80/443。**HTTP 和 WS 必须同 host:port 及路径前缀。**
- HTTP 请求头：`Bearer token`（有 token 时）、`User-Agent: J2QQ/<VERSION> (J2ME; CLDC-1.1)`（`AppInfo.USER_AGENT`，版本由构建注入）；支持 `Content-Length` / `chunked`；响应 `data` 可以交给 Sink 流式消费，不物化成一棵堆树。
- HTTP 只读请求对 `403/408/425/429/5xx` 按 3s/5s/10s 退避重试；网络错误重开一次；WS 发送和撤回**不自动重试**（避免重复消息）。
- 重连先 `get_login_info` 探活：self_id 没变就跳过列表/分组/版本，只恢复在线态。
- WS 响应必须带请求的 `echo` 且完全相同；空 echo / 错 echo 都不能完成当前请求。`data` 先物化再在 `finish` 中交付，不再边读边喂 Sink。
- 没有 SSE。事件已经有 WS；不要为了“省一条连接”把读取动作塞回 WS。
- **WS 大字段流式发送（分片 + 文件源，已接入录像发送）**：`StreamPayload` 提供原始字节长度+按块读取+幂等关闭；`Api.callStream(action, params, sink, payload)` 在 params 的文件字段放 `Api.streamRef()`（`base64://` + `STREAM_MARKER`），`Api` 照常排队/分配 echo，发送时把占位符替换成 `TextStream`（JSON 前后缀 + 现场 Base64 + 后缀）交给 `StreamSender`。`OneBotWs.sendTextStream` 把文本流切成 32KB 的 WebSocket 分片（首帧 TEXT FIN=0、续帧 CONTINUATION、末帧 FIN=1），每片独立掩码；**分片之间释放对象锁**，因此心跳/Pong 控制帧可在分片间插入，读取/掩码与锁只覆盖单个分片。分片期间禁止插入数据帧（TEXT/BINARY/CONTINUATION），控制帧放行。`TextStream` 用 `Base64.encode(byte[], off, len, dst, dstOff)` 直接写固定 4KB 输出缓冲，不经过 String/StringBuffer；`StreamPayload.close()` 定义源释放，`Api` 在发送完成、失败或放弃排队时关闭且只关一次；`OneBotWs.sendTextStream` 在分片中途写失败时调用 `abortConnectionFor(state)`，避免下一条请求落进残帧。写入期间 `Api` 的响应超时暂停计时（`Pending.sending`），发送完成后重新计时。
- **图片说说** 使用 `Api.callWithImages` 和 `TextStream.forImages`，每张图片独立补齐 Base64，整条请求共享同一个 echo 和连接令牌。
- **文件型录像发送**：`FileStreamPayload` 用 JSR-75 `FileConnection` 按块读临时文件（`length()` 来自 `fileSize()`），关闭时删除临时文件；`Api.sendPrivateStream/sendGroupStream` 封装流式发送动作；`Session.sendVideoFile(key, fileUrl, localId)` 打开 payload 并构造 `Segment.videoSegment(Api.streamRef())`；`CameraScreen` 的 `RecordControl` 直接写 `FileUtil.createTempFile("j2qq_", "3gp")` 的 `OutputStream`，确认页从同一文件回放，发送时交给 `sendVideoFile`，不再用 `ByteArrayOutputStream`/`byte[]` 持有整段录像（旧 `Session.sendVideo(byte[])` 仅保留兼容入口）。

### 6.3 历史分页（容易改坏的细节）

- 初始一页不传游标，取最近 20 条；向上翻页一次 50 条；返回按 time 升序重排（私聊的 message_seq 不保证单调）。
- 首批历史与打开前收到的实时消息按 time **稳定合并**（不能把整页 prepend 到最前，否则 B 先到、历史 A/B/C 会变成 A/C/B）；系统行保持相对位置。
- 每会话窗口 500 条；`maybeLoadOlder` 在 `msgs.size() >= MAX_MESSAGES` 时明确 `noMoreOlder=true` 并不再请求（否则前插一页马上被 `trimToWindow` 从头部裁掉，游标原地打转）。
- 向上翻页同时传当前最旧一条的 `message_id` 和 `message_seq`（各自真实值，**不要强相等**）；响应会包含游标本身，按 `message_id` 去重；`seq` 缺失时才按 `message_id` 解析兜底。
- 返回量 < 50 视为没有更早的；到顶后**松手安静 250ms** 才请求；一次手势最多一页；`loadingOlder` 防重入；不做固定 2s 冷却。
- 插入更早页时保留现有列表顺序（系统行不能被 time=0 排到最前）；前插后保持旧 `scrollPx`（不要加新增高度）让旧首条留在原屏幕位置；满页但全重复时停止请求。
- 这个动作天然串行，HTTP keep-alive 单连接已经够；不要改走 WS（WS 不会减少 action 数，反而和发送共用串行队列）。

### 6.4 扩展接口和“不兜底”约定

- `get_friends_with_category` / `get_group_msg_history` / `get_friend_msg_history` 是 README 声明的前提条件。代码里没有降级分支；失败时只是没有分组/历史；不要加“猜协议端”或“退回 WS”的代码。
- `fetch_custom_face`（可选）：数据是图片 URL 字符串数组；客户端自己下载（自带 TLS 取 qpic），以 `base64://` 放进 image 段发送。URL 直发不可靠。不支持时面板为空。
- `get_recent_contact`（可选）：冷启动与 `lastSeen` 比较得到 `hasNew` 近似；协议端可能只有占位实现（返回空数组），不能据此判断真实未读。
- `get_record`（可选）：语音播放时先试，`out_format` 按设备 MMAPI 支持的音频类型选 `amr` / `wav` / `mp3`；返回 base64 解码后播放。失败/不支持时退回 record.url 直链并嗅探魔数，仍不行则明确提示（不静默当成空消息）。
- 资料页扩展（可选）：`get_group_member_list` / `get_group_member_info` 是标准 OneBot 11 动作，分别用于群成员宫格和群内名片/头衔/角色/等级；`get_group_file_system_info` / `get_profile_like` 以及 `get_group_info` 的 `group_remark` / `group_memo` / `group_create_time` / `group_level` / `group_description` / `group_all_shut` 属于 SnowLuma/NapCat 扩展。字段缺失或动作失败时对应行/卡片直接不显示，绝不填 0 或假值；手机号、邮箱、地区等隐私字段不读取、不展示。
- 旧私有协议、私服登录、好友请求、动态/空间等已经退役；没有“兼容开关”。

## 7. TLS / wss

- **客户端自带 TLS（`tls/` 包）**，不要用 `HttpsConnection` 或 `SecureConnection`：CLDC 没有能支撑 WebSocket 的系统 TLS；KEmulator 的 Connector 也没有 `ssl://`。
- 一个 ClientHello 同时给出 TLS 1.3 / 1.2 / 1.1 / 1.0，由服务端选版本。套件：
  - TLS 1.3：`TLS_AES_128_GCM_SHA256`；
  - TLS 1.2/1.1/1.0：`ECDHE_{RSA,ECDSA}_AES128_{CBC_SHA256,CBC_SHA,GCM_SHA256}`。
- 支持 SNI、P-256 ECDHE、Extended Master Secret、RSA PKCS#1 v1.5 / RSA-PSS / ECDSA 验签。
- 会话恢复：TLS 1.3 PSK ticket、TLS 1.2 session id / RFC 5077 ticket；`TlsSessionCache` 按主机缓存；重连自动尝试。
- 0-RTT：有 `max_early_data_size` 时 `HttpFetch` 把 GET 作为 early data 发出；服务端不接受时握手完成后重发；`TlsConnection.setEarlyData()` 是入口。
- `ImageLoader` 的 `https://` 走自带 TLS（`HttpsJob` → `HttpFetch`），`http://` 走平台 `HttpConnection`；**旧的 https→http 降级已删**，不要加回来。
- **限制**：只验证书有效期（notBefore/notAfter），不校验证书链（J2ME 没有根证书库）；`TlsConnection.setPinSha256()` 预留指纹 pin 入口但未接 UI；不支持客户端证书、ALPN/HTTP/2。
- **BigInteger 来源**：TLS 使用同包的 `com.qq.client.tls.BigInteger`，vendored 自 Bouncy Castle Java ME BigInteger（MIT 风格，见 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)）；不依赖 `java.math`。已移除其 `SecureRandom` 分支和 `toString` 中对 CLDC 1.1 缺失的 `Integer/Long` 重载的引用；TLS 自测直接运行该实现。
- Cloudflare 命名隧道若开了托管质询，请求必须带 `User-Agent`；`OneBotWs` / `HttpApi` 固定发 `AppInfo.USER_AGENT`（`J2QQ/<VERSION> (J2ME; CLDC-1.1)`，版本由构建注入，见 §2.7）。
- 改 TLS 必须跑 `check.bat` 的第 5 步：JDK `SSLServerSocket` 的版本/套件矩阵 + OpenSSL `s_server` 0-RTT（约 28 项）。
- **KEmulator 启动**需要至少：
  ```
  --add-opens java.base/java.net=ALL-UNNAMED --add-opens java.base/java.io=ALL-UNNAMED
  ```
  否则它反射 `Socket$SocketInputStream` 的私有字段会被模块系统拒绝。开发环境 JDK 25 + nnmod 2.22.1 的实际启动命令还带了 `java.lang/java.lang.reflect/java.lang.ref/java.util/java.nio/jdk.unsupported/sun.misc/java.desktop` 的 `--add-opens` 与 `--enable-native-access=ALL-UNNAMED`；若遇到反射异常，按这个方向补。

## 8. UI 与交互（自绘 Canvas）

- 全屏 `Canvas`（`UIManager`）；目标 360×640 触屏优先。主界面五标签：**消息 / 好友 / 群 / 空间 / 我的**；另有连接页、资料页、设置页、相册/文件选择页。
- `SettingsScreen`：新增「消息提示音」开关（默认关）与「提示音音量」滑条（0–100，触屏按下/拖动/松开，松开即 `Settings.save()`）；两行都在 `j2qq_upstream` 的末尾两列持久化。旧版本地配置缺列时保持默认关闭/60%。
- 空间聚合（第五标签）：`SpaceTab` 四行入口「空间动态 / 主页动态 / 我的空间 / 空友爱看」，分别打开 `QzoneScreen`、`QzonePublicScreen(true)`、`QzoneOwnScreen`、`QzonePublicScreen()`；「我的」不再放 QZone 行。底栏改为五等分，新增行星图标。
- 更新检查（`UpdateCheck`）：`QQMidlet.startApp()` 非演示模式下开后台线程 GET `api.github.com/.../releases/latest`（`HttpFetch.httpsGet`，自带 TLS，16KB 上限），只更新静态结果（`hasUpdate/latest/releaseUrl`），**不弹窗**；有更新时底栏「我的」和「我的」页的「关于」行各画一个红点（`EVT_UPDATE` 触发重绘），点「关于」弹确认框，确定走 `platformRequest` 打开 release 页；失败/离线/限流静默，下次启动再试。`isNewer/parseLatest/stripV` 是纯逻辑，`UpdateSelfTest` 覆盖。
- 空间动态（阶段 1，只读）：「空间」→「空间动态」打开 `QzoneScreen`；`get_qzone_feeds` 每页 5 条，卡片显示头像/昵称/时间/正文/图片/点赞评论数；点卡片用 `get_qzone_msg_detail` 拉一级评论。`QzoneParser` 只取结构化字段、忽略 `html`；`like_count/comment_count` 为 null 显示「—」，`tid` 为空不请求详情。`Session.requestQzone` 是通用扩展 action 入口，响应回调来自 WS 读线程，写失败和超时由发送线程回调，页面自己切回 UI。
- 我的空间（阶段 2）：「空间」→「我的空间」→ `QzoneOwnScreen`；`get_qzone_profile` 显示名称/说明，`get_qzone_msg_list` 每页 5 条自己的说说；点说说弹菜单删除（`delete_qzone_msg`）或公开/仅自己（`set_qzone_msg_right`，1/64）。「发说说」→ `QzoneComposeScreen`：`Field` + 原生 TextBox，`PickerScreen` 选图最多 9 张以 `base64://` 放进 `send_qzone_msg.images`，可见范围 1/4/64；成功后刷新。视频说说没有 action，不做。
- 空间互动（阶段 3）：详情底部固定「赞 / 评论」；`like_qzone` 带 tid/target_uin/abstime，点赞成功本地加一（仅反馈）；「评论」→ `QzoneCommentScreen` 用 `comment_qzone` 发一级评论；点评论弹菜单「回复 / 拉黑此人 / 取消」，回复二级评论用 parent_comment_id/parent_comment_uin + reply_uin/reply_name，拉黑调 `set_qzone_ban(user_id, enable=true)`。`QzoneComment` 增加 parent 字段。
- 评论空页：首批为空但 `comment_num>0` 时页脚仍可点；空续页显示「本页没有新评论，点按重试」，计数用详情 `comment_num`。
- 评论分页：详情首批 20 条；返回满页且未达 `comment_num` 时页脚显示「加载更多评论」，点击以 `pos=comments.size()` 续取并追加；`commentPaging` 防重入，`detailSeq/connectionEpoch` 绑定迟到回执。
- 分享卡片（阶段 4）：详情底部第三键「分享」→ `get_qzone_feed_detail(tid)` 取原始 feed → `get_qzone_share_ark(feed)` 生成 `ark`；若 `requires_confirmation=true` 用 `UIManager.confirm()` 展示 notice，用户确认后再选会话；否则直接 `ForwardPickerScreen`，把 `Segment.jsonSegment(ark)` 交给 `Session.sendRawSegments` 发送。主页原始动态和空友爱看推荐流见阶段 5/6。
- 空友爱看（阶段 5）：「空间」→「空友爱看」→ `QzonePublicScreen`；先 `get_qzone_public_capabilities`，再 `get_qzone_public_feeds` 分页；原始 cell feed 只解析 `cell_user_info.user.uin/nick` 与 `cell_common.union_id.feed_id`，不猜正文/图片；点条目弹「推 / 赞 / 关注 / 取消」，raw feed 原样回传对应 action。主页原始动态见阶段 6。
- 主页动态（阶段 6）：「空间」→「主页动态」→ `QzonePublicScreen(true)`；`get_qzone_home_feeds` 分页，解析原始 feed 的作者/feed_id，只展示句柄；点条目弹「分享到聊天 / 取消」，直接用原始 feed 调 `get_qzone_share_ark`，再走 `ForwardPickerScreen` + `Segment.jsonSegment`。原始正文/图片没有稳定结构化 schema，不猜内容。
- QZone 实测（cookie 就绪后）：全部动作返回 ok。`get_qzone_feeds` 忽略 `count`，每页固定 7 条；`cursor` 与 `page_num=2` 等价。`get_qzone_msg_list` 的 `pos` 到 `total` 为止。`get_qzone_msg_detail` 必须传 `target_uin` 且不小于 1。列表接口的 `comment_count` 恒为 null，评论数只能取详情 `comment_num`。广告条目为 `appid=6600` / `uin=0` / `tid` 空，解析时丢弃。评论正文的 `@{uin:...,nick:...}` 由 `QzoneParser.stripAtMarkup` 转成 `@昵称`。
- 消息列表：长按会话行(500ms)弹「置顶聊天/消息免打扰」菜单。置顶会话排在最前、行背景略深；免打扰会话保留 `unread`，但行内红点/数字降为灰点且不计入底部 tab 总未读，取消免打扰后恢复。两者都是本地会话设置（无 OneBot 动作、不跨设备同步），随 `Conversation` 写 RMS。
- `ProfileScreen`：浅蓝渐变封面 + 身份卡（96/80px 头像、昵称、QQ/群号胶囊）。内容在标题栏与底部按钮之间滚动（触摸拖动/上下键）；个人资料显示 QQ 号 / QID / 名片赞 / 性别 / 年龄 / 等级 / 会员 / 个性签名 / 状态 / 注册时间；群资料显示群号 / 成员进度 / 群备注 / 群公告(`group_memo`) / 群简介 / 建群时间 / 群等级 / 全员禁言 / 群文件统计，以及最多 15 个成员头像宫格。从群聊进入成员资料会补群角色 / 群名片 / 群头衔 / 群等级 / 入群时间；点宫格里的成员可继续打开其资料。缺失字段不生成假行。
- `ChatScreen` 的主要行为：
  - 左右气泡 + 头像；群聊气泡显示发言人，群聊头像圆形，私聊/好友/用户头像方形（回退首字同样分圆/方）。
  - 长按任意消息弹通用菜单（多选/引用/保存/撤回/重发，按类型与可用性）；多选模式在消息右侧打勾、标题显示「已选 N 项」、输入栏换为选择态底栏，己方气泡左移 24px 让出勾选列，底栏「逐条转发」进入目标选择页后按原段或 get_msg 逐条重发；「合并转发」拼 node 段后发送；「保存到手机」逐条 loadRaw→FileUtil 落盘并显示进度/失败汇总；「收藏」调 create_collection；底部/返回可退出。长按菜单还含「设为精华」的尽力而为入口。长按别人头像把 `@昵称 ` 插入输入框，发送时由 `Segment.textWithMentions` 组装成 `at` 段（群聊用 `senderId`，私聊用对方 id；id 无效退化为普通文本）。引用回复在输入栏上方显示预览条，发送时首段为 `reply` 段；`EVT_SYS` 的失败提示由 UI `alert` 显示。
  - 多图消息按图片槽纵向排列并逐张加载；带 forward 段的消息画成「聊天记录」卡片，点开拉取 `get_forward_msg`，只读页按条显示头像、名称、时间和正文；嵌套的聊天记录画成可继续点开的子卡片，JSON 的 `com.tencent.multimsg` 卡片会解出 resid 后再拉一层；XML `viewMultiMsg` 卡片显示标题并在无 resid 时明确提示不可展开。
  - QQ 内置 face 按 `FaceMap` 显示名称（未知 id 回退 [表情]）；群聊发言人带角色/头衔/等级标签；分享/音乐/卡片等特殊段有文字摘要。
  - 收到的消息带 `reply` 段时，气泡顶部显示引用条（引用消息名+预览）；点引用条跳到对应消息并居中。
  - 进聊天页回填最近 20 条（打开前已有实时消息也会按时间稳定合并）；滚动到顶松手 250ms 后向上翻一页 50 条；去重、保持旧首条视口、`loadingOlder`；每会话 500 条窗口满后明确停止翻页。
  - 点图片全屏看原图（黑底、等比缩放、不放大、再点/按键退出，原图未缓存时异步升级）；若是 GIF，气泡左下角显示半透明灰底 `GIF` 小角标；优先尝试 MMAPI `image/gif` + `VideoControl` 原生播放，不支持就在全屏底部黑条灰字提示“本机不支持 GIF 动画，显示首帧”并保留静态首帧；聊天列表里的 GIF 不自动播。别人撤回显示灰字。
  - 图片/文件可从长按通用菜单保存，`MEDIA_FILE` 点按走外部/保存；`MEDIA_VOICE` 画成语音条（播放/停止图标 + 波形 +「语音/加载中/播放中」），点按播放，播放中再点停止；优先 `get_record` 转码，失败退回直链，SILK 明确提示不支持。
  - 发送区左侧是自绘**麦克风按钮**：**短按 <500ms** 进语音模式（输入框→「按住 说话」），**长按 ≥500ms** 打开图片选择；发送按钮右边有 **+**，点开后在输入栏上方弹出小抽屉：第一行 **图库**（打开 `PickerScreen`，只列图片），第二行 **拍摄**（push `CameraScreen`）。点抽屉外、按返回或进入语音模式都会关闭；语音模式下 `+` 随输入栏隐藏。语音模式下左侧按钮显示「键盘」，点它或返回键退出语音模式。
  - `CameraScreen`：用 `capture://video` + `VideoControl.USE_DIRECT_VIDEO` 在 UIManager Canvas 上取景（失败退 `capture://image` 且禁用录像）；轻点拍一张（`getSnapshot`），按住超过 350ms 用 `RecordControl` 录像、松手 stop+commit；录像最长 60 秒、不设体积上限。拍照确认页展示 JPEG，录像确认页用 Player + VideoControl `setLoopCount(-1)` 循环回放；取景页顶部只显示「拍摄」；底部左侧是 X 取消（回聊天）、中间是圆形快门（点按照片/长按录像/松手停止）、上方一行提示（轻点拍照 · 长按录像 / 录制中 / 不支持录像），取景区域本身轻点/长按也可触发。确认页才有左上「< 返回」回取景与右下「发送」。JSR-135 不提供通用的闪光灯/画面比例/美颜/切换摄像头 API，所以这些按钮不显示也不做假开关。返回键在确认页也回取景；离页释放 Player。拍照走 `Session.sendImage`，录像直接写 JSR-75 临时文件（`FileUtil.createTempFile`），确认页用 `FileConnection` 的 `InputStream` 循环回放；发送走 `Session.sendVideoFile` → `FileStreamPayload` → `Api.callStream` → `OneBotWs` 分片流，发送完成后由 `FileStreamPayload.close()` 删除临时文件。取消录像/返回/离页都会中止并删除临时文件；不再有不限大小的 `ByteArrayOutputStream` 录像。本地气泡仍显示 `[视频]`。KEmulator 本机摄像头执行器不可用时会显示「相机不可用」，真机/可用 webcam 才能验证真正取景/录像。
  - 聊天视频/音频播放：`EventParser` 把 `video` 段和音频文件 `file` 段分别归为 `MEDIA_VIDEO`/`MEDIA_AUDIO`；气泡画播放卡片，点按打开 `MediaPlayerScreen`。远程 URL 由 `MediaDownloader` 流式写入 `FileUtil.createTempFile("j2qq_media_", "bin")`（HTTP 用平台 HttpConnection，HTTPS 用自带 TLS），再按 `MediaType` 嗅探类型；Player 从 `FileConnection` 的 `InputStream` 播放，视频用 `VideoControl.USE_DIRECT_VIDEO`；页面顶部返回、底部停止/播放/重播，退出删除临时文件。相机录像的本地临时文件保留在 `mediaUrl`，请求本地 `file:///` 直接播放。普通音频文件按魔数/后缀识别，未知格式明确提示。
  - 播放页控制：底部进度条显示 `当前/总时长`（`Player.getDuration/getMediaTime/setMediaTime`），支持触屏拖动/点按 seek；`ChatScreen.openMediaPlayer` 收集当前会话所有 `MEDIA_VIDEO/MEDIA_AUDIO` 消息为播放列表并传当前下标，播放页显示「上一/播放或停止或重播/下一」；仅当 `Player.getControl("RateControl")` 可用时显示并循环 0.5x/1x/1.5x/2x，失败/不支持则隐藏，不画假按钮。切换媒体/下载中用 `sourceSeq` 丢弃旧下载回调并清理旧临时文件。`FileUtil` 临时目录在大小写盘符后补了小写 `file:///c:/...`、`file:///e:/...` 兜底（KEmulator 映射需要）。
  - 播放页「···」与消息上下文：`MediaPlayerScreen` 构造时接收当前 `Message` 和 `Callback`（`onForward/onFavorite/onLocate`），右上角 `···` 打开底部抽屉：转发给好友/群（返回聊天页进入选择并发起 `ForwardPickerScreen`）、收藏（`session.createCollection`）、保存到手机（`FileUtil.copyToSaved` 流式复制到 `Videos/` 或 `Music/`）、其他应用打开（`platformRequest`）、定位聊天（返回）、取消。QQ 空间/微信/小红书等外部平台不接入、也不画假入口。
  - 语音模式：按住语音条录音，松手发送；上滑 >40px 显示「松开 取消」并取消；最长 60s；上限 512KB；录音失败弹「录音失败/不支持」文案；退出页面/隐藏会取消并丢弃迟到回调。
  - 语音模式下 `+` 随输入框/发送按钮一起隐藏；选择模式使用底部选择栏，不绘制输入栏。
  - 焦点：发送后、表情/收藏后、点消息区后要把焦点回输入框（语音模式不要抢按钮焦点），否则键盘输入不进去。
  - 会话预览：`发送者: 内容`（群聊）；系统/撤回行不算预览。
- 图片/头像加载（`ImageLoader` + `StepPool`）：
  - 三个池：`MEDIA_POOL(2 worker, parked≤4)`（HTTPS 媒体/群头像）、`AVATAR_POOL(2, parked≤2)`（HTTP 用户头像）、`RAW_POOL(1, parked≤2)`（`loadRaw`）。
  - HTTPS body 每 4KB 一块读，慢则 park 回队尾；超过 parked 上限淘汰最老 parked 连接。连接/TLS/响应头仍阻塞，没有 body 总超时。
  - 图片缓存 `cache`、原始字节 `rawCache`、`pending`（Vector 等待者）、`failed`（失败时间）都是静态 Hashtable，**全部共享状态与预算记账受同一把 `ImageLoader.LOCK` 保护**；回调在锁外逐个通知。按容量/估算像素字节淘汰（各约 2MB），失败 30s 后可重试，同一 URL 的多个气泡共享一次下载。`decodeImage` 在解码前读 JPEG/PNG/GIF 头，超过 524288 像素直接拒绝；气泡、全屏图、本地图都走它。
  - 群头像按 QQ CDN 约定 `https://p.qlogo.cn/gh/<群号>/<群号>/100`；用户头像 `http://q1.qlogo.cn/g?b=qq&nk=<QQ>&s=100`。
- 语音录音（`net/VoiceRecorder`）：`Manager.createPlayer("capture://audio")` → `realize()` → `getControl("RecordControl")` → `setRecordStream(ByteArrayOutputStream)` → `startRecord()` → `Player.start()`；停止时 `stopRecord()` → `commit()` → `Player.close()`。回调经 `Display.callSerially` 回 UI；`voiceSeq` 丢弃退出后的迟到回调。发送走 `Session.sendRecord()` → `Segment.recordSegment("base64://...")` + WS。
- **KEmulator 的 MMAPI 没有 `capture://audio`**（只有 `capture://image`/`video`）：KEmulator 只能走 UI/错误路径，真实录音只能在带 JSR-135 录音实现的真机上验证；`VoiceSelfTest` 用 `tools/stubs` 的模拟 Player 覆盖线程/生命周期。
- 语音播放（`net/VoicePlayer`）：`ChatScreen` 点语音条后按 `VoicePlayer.chooseOutFormat()` 的结果调 `Session.requestVoiceAudio()` → `HttpApi.getRecord()`（SnowLuma/NapCat 扩展，`out_format` 按设备支持选 `amr` → `wav` → `mp3`）；返回的 base64 解码后由 `VoicePlayer` 在工作线程 `Manager.createPlayer(ByteArrayInputStream, audio/amr|audio/x-wav|audio/mpeg)` → `realize()` → `prefetch()` → `start()`，用 `PlayerListener` 等结束/错误。`ChatScreen` 用 `voicePlaySeq` 丢弃迟到回调，`onHide`/`onConnectionLost` 停止播放。没有 `get_record` 时退回 record.url 直链，按魔数识别 AMR/WAV/MP3；SILK 或未知格式明确报错。KEmulator nnmod 的 MMAPI 支持这三种音频（JavaSound），实测 1 秒测试语音从 `get_record`（`out_format=amr`）到播放完成，页面显示语音条、加载中/播放状态并回到空闲。

- KEmulator 交互注意：**不要点输入框**（会弹出原生 `TextBox`，要靠软键/F1 返回）；输入法不可用，中文只能粘贴；英文数字可直敲，回车发送。
- 主题/尺寸：`UI` 提供颜色/字体/圆角/裁剪工具；新增界面尽量用现有 Widget，不要引入第三方 UI 库。

## 9. 构建、测试和验收

### 9.1 命令

```bat
check.bat    :: 语法检查 + 最多 475 项离线断言；0-RTT 用例需要环境里有 openssl，没有则 SKIP
build.bat    :: stubs -> 编译 -> jar -> ClassFixer -> 校验 -> jad
```

- `check.bat` 五步：编译 stubs → 编译 src（语法）→ 编译 test → 跑 11 个非 TLS 自测 → TLS 自测（`TlsSelfTest` 28 项）。总断言上限 475：
  - Json 47、WsFrame 44、OneBot 153、Api 54、HttpApi 45、Conversation 15、Voice 18、GifSupport 4、Qzone 25、Update 13、Connection 29、TLS 28。
- `build.bat` 七步：stubs → compile client（含 `make-version.ps1` 注入 `BuildInfo.java`/`MANIFEST.MF`） → resources → ClassFixer/ClassCheck → jar + class fix → ProGuard `-microedition` preverify + verify（无 `javax/microedition` + ClassCheck） → jad + `make-version.ps1 -Verify`（版本号一致性）。
- 成功标准：`check.bat` 退出 0；`build.bat` 退出 0；生成 `bin/J2QQ.jar` 和 `bin/J2QQ.jad`。
- 手动复核：

```bat
jar tf bin\J2QQ.jar | findstr javax     :: 应无输出
type bin\J2QQ.jad                       :: 应含 MIDlet-Permissions(socket/http/rms/file/RecordControl/VideoControl.getSnapshot)
```

### 9.2 获取模拟器和验证环境

本仓库不附带模拟器、协议端或真机，需要从外部获取：

- **JDK**：**JDK 24+** 构建工具（`ClassFixer`/`ClassCheck` 使用 `java.lang.classfile`；本仓库在 JDK 25.0.3 验证）；客户端源码仍以 `-source 8 -target 8` 编译。JDK 8/17/21 不能直接跑完整 `build.bat`。下载：[Eclipse Temurin](https://adoptium.net/temurin/releases/)。
- **JDK 8 的 `rt.jar`（构建必需）**：`build.bat` 第 6 步的 ProGuard preverify 要用它（ProGuard 6.2.2 读不了 JDK 25 的 jmod）。装任意 JDK 8（Temurin 8 即可），把 `jre/lib/rt.jar` 的路径设进环境变量 `J2QQ_RT8`（例：`set J2QQ_RT8=D:\jdk8\jre\lib\rt.jar`）；没设或文件不存在时 `build.bat` 直接失败。
- **OpenSSL（可选）**：`check.bat` 的 0-RTT 用例需要；Windows 可装 [Git for Windows](https://git-scm.com/download/win)（自带 `openssl`），没有时该组 SKIP，其余自测照跑。
- **KEmulator nnmod**：日常 UI/逻辑迭代。下载 [GitHub](https://github.com/shinovon/kemulator) / [下载页](https://nnproject.cc/kem/) 的 Windows x64 包，解压后得到 `KEmulator.jar`；分辨率设 360×640，开触屏/指针；JDK 17+ 必带 `--add-opens`（见 §7）。
- **J2ME Loader（Android）**：端到端连协议端。下载 [GitHub releases](https://github.com/nikita36078/J2ME-Loader/releases)，安装 APK，把 `bin/J2QQ.jar` 拷到手机；设 360×640。
- **OneBot 11 协议端**：端到端验证需要 NapCat / Lagrange / go-cqhttp 等；按 §6 配成 array 上报、打开「上报自身消息」、ws/wss 可达，并让 HTTP 与 WS 同 host:port。
- **真机**（如 Symbian/Nokia 700）：需要 jar 签名（preverify 已由构建完成）；没有真机时不要声称验证过录音/网络。
- `check.bat` / `build.bat` 是 Windows 批处理；macOS/Linux 按脚本里的 `javac` 命令手动执行。
- KEmulator 的 MMAPI 没有 `capture://audio`，输入法不可用，点击输入框会弹原生 TextBox。
- 测试 token 不写进仓库；临时 manifest/jar 只在 `bin/`，测完删除。

## 10. 已踩过的坑（不要再改回去）

**构建/字节码**

1. 直接让 javac 在 `src` 里解析桩库，会把 `javax.microedition.*` 编进输出目录；必须先编译 `bin/stubs` 并加 `-sourcepath src -implicit:none`。
2. 匿名内部类在 javac 25 下带 `MethodParameters`，KEmulator 的 ASM 会抛 `visitParameter` → 远处的 `NoClassDefFoundError`；`ClassFixer` 已剥离。
3. class 版本必须 ≤48；≤48 同时兼容 KEmulator 和 J2ME Loader。
4. `.bat` 必须是 CRLF + 纯 ASCII。

**WS / HTTP / 协议**

5. `Api.readEnvelope` 必须消费开头的 `{`，否则后续响应全错位。
6. HTTP 的 `data` 只要存在 Sink 就交给它；`collect` 物化/列表 Sink 流式消费；响应解析完要把剩余 body drain 掉，否则 keep-alive 下一条响应错位。WS 的 `Api` 不走这条：先读完整信封、核对 echo 后才在 `finish` 交付 data。
7. `message_sent` 和 `get_*_msg_history` 的条目都要被 `EventParser` 归一；只按 `post_type == "message"` 会静默吞掉电脑端消息。
8. `message_sent` 私聊的 `user_id` 可能是“我”，对方在 `target_id`；群消息的会话键用 `group_id`。
9. 自己的消息可能本地乐观气泡 + 服务器回显各一条：回显先到时先作为独立消息，等 `EVT_SEND_OK` 的 localId+message_id 在 `markSent` 里按协议编号合并并删重复；不能用占位文案+时间窗认领。
10. 历史游标必须同时传真实的 `message_id` 和 `message_seq`；有的协议端只认其中一个（实测认 id、忽略 seq，拿 seq 当 id 会返回空）；seq 缺失时才用 id 解析兜底。
11. WS 帧必须按长度读满，跨分片拼接；不要用 `available()` 猜帧边界。
12. HTTP 的 403 也值得重试（Cloudflare 边缘 1034/挑战，换边缘可能过）；但 WS 发送不能自动重试。

**TLS**

13. TLS 1.2 的 PRF 对所有套件都是 P_SHA256；`sha256Suite` 只影响记录层 MAC 哈希。
14. 不提供 DHE/RSA 密钥交换（SunJCE 的 premaster 格式有分歧）；只提供 ECDHE。
15. TLS 1.2 会话恢复要求 Extended Master Secret；缺了 JDK 服务端会中止缩略握手。
16. TLS 1.2 `session_ticket` 扩展体就是票据原文；TLS 1.3 `pre_shared_key` 的 binders 向量长度是 2 字节。
17. 缩略握手的 Finished 顺序：服务端先 Finished、客户端后 Finished；客户端 Finished 覆盖服务端 Finished。
18. 0-RTT 的 `EndOfEarlyData` 仍用 0-RTT 密钥加密，发完才切回握手密钥；`client_early_traffic_secret` 用完整 ClientHello（含 binder）的 transcript hash。
19. KEmulator 的 Connector 没有 `ssl://`，系统 TLS 不可用；不要尝试切到平台 TLS。
20. JDK 17+ 跑 KEmulator 要 `--add-opens`（至少 `java.net` / `java.io`）。

**UI / 模型 / 存储**

21. `Hashtable` 不存 null；JSON null 用 `Json.NULL` 哨兵。
22. 后台发送线程会阻止测试 JVM 退出：自测 `main` 结尾显式 `System.exit()`。
23. 焦点会跑：发送/表情/点击消息区后把焦点还给输入框；语音模式不要乱抢。
24. 长按输入框不再触发语音；语音入口是麦克风按钮：短按语音模式、长按相册。
25. `ImageLoader` 的已缓存图/原始字节按容量和估算像素字节淘汰（各 2MB 上限），失败项 30s 后可重试；相同 URL 的等待者共享结果且全程受锁保护，改图片池时不要改坏这次语义；解码统一走 `decodeImage` 的像素上限。
26. RMS 写由单写线程排队并先写条数头；半份快照会被读端丢弃。`Rms.LOCK` 仍不能绕，线程不能直接写可变对象。
27. `Conversation.toLine` 的 preview 没有转义，而是压成单行；不要把未清洗的换行写进记录。
28. 会话正文不落盘；`unread` 只在本次运行准确；冷启动 `hasNew` 是近似，不是未读数。`Conversation.toLine` 现在写 8 列(第 6 列 hasNew、第 7 pinned、第 8 muted)，`fromLine` 兼容 5/6 列旧行并默认不置顶/不免打扰。
29. `Api` 的 WS 响应先完整读信封再校验 echo；不能为了“省内存”恢复读取 data 时立刻喂 Sink 的写法，错 echo 会污染当前请求。
30. 聊天页不能按占位文案认领发送回显；回显先到只能作为独立消息，等 localId+message_id 回执再合并。未确认账号(`!selfVerified`)时任何 send 入口都拒绝。
31. 清库前无标记、或先删 self 后删 chats，都会有掉电窗口：会丢旧 self 后无法识别残留聊天。当前顺序 + `j2qq_invalid` 标记不要改回去。
32. 500 条窗口满时必须停止历史分页；不要沿用“前插后再从头部裁掉”的循环。
33. WS 掩码解码的偏移不能用 `remaining - got` 反推：读大帧分多次 read 时它会变成错误相位，导致整段字节错位；`WsFrame.Payload` 现在用当前帧内已读字节数 `consumed` 做掩码偏移，并在续帧重置。`WsFrameSelfTest` 的 50KB 流式掩码帧用例覆盖此路径。
34. 流式文本帧不能在一把锁里整段写完：`OneBotWs.sendTextStream` 必须按 32KB 分片，每片写完释放锁，心跳/Pong 才能插入；分片期间 `WriteState.fragmented` 拒绝普通数据帧。若把整段写回一个锁，1MB/慢网就能把 `writeFrame(OP_PING)` 堵到整个发送结束（实测 3029ms → 分片后 105ms）。

## 11. 修改流程和完成判据

1. 先读本文件要求的相关章节；改模型/缓存读 §5，改 WS/HTTP 读 §6，改 TLS 读 §7，改 UI/语音/图片读 §8。
2. 找到合适的层：动作 → `Api`（WS）或 `HttpApi`（HTTP）；事件字段 → `EventParser`；消息段 → `Segment`；实体/持久化 → `model/` + `Rms`；界面 → `ui/screens/*`。
3. 新增动作必须补自测：
   - WS → `ApiSelfTest`；
   - HTTP → `HttpApiSelfTest`；
   - 事件/消息模型 → `OneBotSelfTest` / `JsonSelfTest`；
   - 会话缓存 → `ConversationSelfTest`；
   - 语音 → `VoiceSelfTest`（stub Player）；
   - QZone → `QzoneSelfTest`（schema fixture）；
   - TLS → `TlsSelfTest`。
4. 更新相关文档：README（用户可见行为）、HANDOVER（决策/验收证据）、本文件（模型/约束/坑）。文档与代码不一致时以代码为准并改文档。
5. 跑 `check.bat`；改构建/字节码时再跑 `build.bat`；检查 jar 无 `javax/microedition`、jad 权限六条。
6. 提交前确认 `git status` 只有预期改动；不提交 `bin/`、`legacy/`、日志、证书、带 token 的 jar、真实账号信息；不改写历史。

**判断“该不该做”的几条**：

- 新功能如果依赖协议端扩展，先在 README/本文声明为前提，不做静默降级；如果确实可选，失败必须是空/明确提示，不能是假数据。
- 不要为了“看起来完整”添加兜底分支；本仓库的原则是区分“不支持”与“出错”，不要糊成一种。
- 没有自测的新纯逻辑类不要合；`-source 8` 不是 CLDC 兼容证明。
- UI/语音/图片加载改完要在 KEmulator 里走真实页面（或真机）；离线测试只能覆盖逻辑，不覆盖画布和 MIDP 行为。

## 12. 已知限制 / 待办

- 真机还需要 jar 签名（preverify 已由构建完成）；目前只在 KEmulator/J2ME Loader 验证。
- 图片发送进度/上限提示：现在超过 400KB 直接失败；每会话最多保留 500 条消息（到顶后不能继续翻更早页）、ChatScreen 缓存目标 24 个（界面栈里和有待发消息的页面不逐出，极端情况下可超过 24），`ImageLoader` 缓存按 2MB/2MB 上限淘汰。
- 语音播放依赖 JSR-135 与设备音频解码器：优先 `get_record` 转码；协议端不支持时只能直链播放 AMR/WAV/MP3，SILK 无法在客户端解码。录音只在真机上可验证（KEmulator 无 `capture://audio`）。
- 消息提示音只控制 J2QQ 自己的 `playTone` 音量，不改系统铃声音量，也无法可靠检测手机是否静音/振动；设备没有 JSR-135 tone 时静默不响。
- WS 分片流式发送和录像落盘已接入（`StreamPayload`/`FileStreamPayload`/`TextStream`/`StreamSender`/`Api.callStream`/`WsFrame.writeFragment`/`Session.sendVideoFile`/`CameraScreen`）；`Session.sendVideo(byte[])` 仍保留旧的内存 Base64 入口但相机路径不再使用。
- 真实协议端实测（SnowLuma 2.4.2）：WebSocket 分片可被接受；2 秒测试视频（约 1MB）已成功发送（message_id=595497121）。1.3GB 原始视频（Base64 约 1.82G 字符）在 `maxPayloadBytes=2GiB` 下仍于 SnowLuma 的 JS 入站动作处理阶段失败（V8 单字符串上限 `0x1fffffe8`≈512M 字符）；当前单条 Base64 JSON 发送的原始视频上限约 384MiB。接收事件/媒体下载不受该字符串上限约束。
- 聊天媒体播放器（`MediaPlayerScreen`）与扩展控制：KEmulator 中点击 `[视频]` 可进入播放页；补小写盘符兜底后，KEmulator 能创建临时文件并把 2 秒视频片段完整下载为 1,068,841 bytes；但 KEmulator 的 MMAPI 对该 MP4 视频播放失败（错误页「无法播放 ...」），所以进度`seek`、上一/下一切换、倍速的真实播放效果仍未在模拟器验证。错误页仍显示进度条与上一/下一/播放底栏。`MediaDownloader` 的 HTTPS 路径与真机解码/倍速仍待验。
- 相机页（`CameraScreen`）实时取景、点按照片、长按录像，拍照/录像确认页均支持左上返回、右下发送；依赖设备 MMAPI 摄像头与 JAD 的 `VideoControl.getSnapshot` 授权。KEmulator 本机摄像头执行器不可用（显示「相机不可用」），取景/录像/确认页/视频发送链路只做了代码与构建验证，真机/可用 webcam 待验；视频发送依赖协议端接受 `video` 的 base64 段。
- 接收到的 `at` 段仍只显示 `@QQ号`，没有解析群成员昵称；发送端长按头像已可组装真正的 `at` 段（输入框里显示 `@昵称 `）。
- GIF 不支持聊天列表自动播放。全屏看图会尝试设备 MMAPI 的 `image/gif` 原生播放（源码 `NativeGifPlayer`）；设备不支持时只显示首帧并提示。KEmulator 的 MMAPI 不支持 `image/gif`。
- `get_recent_contact` 在部分协议端是占位实现；冷启动未读只能近似。
- 资料页的群成员宫格最多展示前 15 人；`get_group_member_list` 仍受 HTTP 1MB 响应上限约束，超大群会显示成员读取失败而不是截成假列表。群文件统计/名片赞/群备注/群公告/建群时间等属于协议端扩展，缺失就不显示。SnowLuma 2.4.2 的 `_get_group_notice` 与 `get_essence_msg_list` 当前上游报 TLS 协议告警，所以没有单独的群公告列表/精华消息区；公告文本来自 `get_group_info.group_memo`。群相册需要 album_id，客户端未接入相册列表，不做相册区。
- 无证书链校验；无客户端证书/ALPN/HTTP2；TLS 1.2/1.3 会话恢复与 0-RTT 只按现有自测范围验证。
- 消息正文不持久化；没有本地消息搜索；未读只在本次运行准确。
- **BigInteger 实现**：`com.qq.client.tls.BigInteger` 来自 Bouncy Castle Java ME 源（MIT 风格，第三方声明见 `THIRD_PARTY_NOTICES.md`）；不再依赖 `java.math`。真机仍需验证 WSS 握手和证书路径。
- 转发记录/长消息的内存边界：`get_forward_msg` 有 1MB HTTP 响应体硬上限，解析后仍先物化再按 50 条显示；`rawSegments` 限顶层 32 段且整树约 32K 字符；多图消息每条约保留 4 个缩放图槽，只加载视口附近的槽，离开聊天页释放缩略图。
- `legacy/` 里是旧部署材料（含历史凭据），不能作为发布内容。

## 13. 文档索引

- [README.md](README.md)：安装、部署前提、构建、功能、限制、模拟器说明。
- [HANDOVER.md](HANDOVER.md)：项目历史、决策依据、验收记录、详细 TLS/协议/缓存/历史/语音说明。
- [docs/message-capabilities.md](docs/message-capabilities.md)：消息帧能力、消息操作矩阵、当前实现与已知边界。
- [docs/protocol-j2qq-legacy.md](docs/protocol-j2qq-legacy.md)：旧的私有行协议 v1 存档；**已废弃，仅作历史参考**。
- 旧的 `docs/frp-tunnel.md`（旧网关端口 5934 时代的穿透说明）已移除；现在客户端直连协议端的 `ws://`/`wss://`，不再需要这条网关链路。
- 如果新增文档：放在 `docs/`，并在 README 与本文的文档索引里各加一条链接。
