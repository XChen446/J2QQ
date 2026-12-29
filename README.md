<div align="center">

<img src="assets/banner.svg" alt="J2QQ — 把 OneBot 11 塞回 J2ME 手机" width="100%">

<br>

<a href="#-五分钟上手"><img src="https://img.shields.io/badge/%E5%85%A5%E9%97%A8-5%20%E5%88%86%E9%92%9F-36d1ff?style=flat-square" alt="入门 5 分钟"></a>
<img src="https://img.shields.io/badge/platform-J2ME%20%C2%B7%20MIDP%202.0-5b9dff?style=flat-square" alt="platform">
<img src="https://img.shields.io/badge/java-CLDC%201.1-f89820?style=flat-square" alt="java">
<img src="https://img.shields.io/badge/protocol-OneBot%2011-7ee7ff?style=flat-square" alt="protocol">
<img src="https://img.shields.io/badge/TLS-1.0%E2%80%931.3%20%2B%200--RTT-37e0a0?style=flat-square" alt="TLS">
<img src="https://img.shields.io/badge/%E7%A6%BB%E7%BA%BF%E6%96%AD%E8%A8%80-475%20tests-success?style=flat-square" alt="475 assertions">

<a href="https://github.com/XChen446/J2QQ/stargazers"><img src="https://img.shields.io/github/stars/XChen446/J2QQ?style=flat-square&color=ffd166" alt="stars"></a>
<a href="https://github.com/XChen446/J2QQ/commits/master"><img src="https://img.shields.io/github/last-commit/XChen446/J2QQ?style=flat-square&color=8fa6c8" alt="last commit"></a>
<a href="LICENSE"><img src="https://img.shields.io/github/license/XChen446/J2QQ?style=flat-square&color=b98cff" alt="license"></a>

<h3>你抽屉里那台诺基亚，还没到退休年龄。</h3>

<p>
J2QQ 是一套跑在 <b>2007 年那代功能机</b> 上的 QQ 客户端：<br>
CLDC 1.1 / MIDP 2.0，自绘 Canvas，360×640 触屏优先。<br>
手机自己就是 OneBot 11 的<b>应用端</b>——一条 WebSocket 直连协议端，<br>
没有桥、没有私服、没有转运服务器，也没有需要你运维的中间层。
</p>

<sub>NapCat · Lagrange · go-cqhttp 都能接 ｜ KEmulator 里就能跑 ｜ 真机装了就能用</sub>

</div>

---

## 💡 它到底解决了什么

十年前想让老手机聊 QQ，你得在中间架一台服务器：手机说一套自创的行协议，服务器翻成 OneBot，再吐给协议端。

结果就是——**你为了「不装新手机」，先给自己装了一台服务器。**

J2QQ 把中间那台机器删掉了。

```diff
- 旧:  J2ME 手机 --私有行协议(5933/5934)--> Java 桥 --OneBot 11--> 协议端
+ 新:  J2ME 手机 --OneBot 11 over WebSocket--> 协议端
```

<div align="center">
  <img src="assets/flow.svg" alt="连接拓扑对比：旧链路多一跳桥接，J2QQ 直连协议端" width="100%">
</div>

少一跳，就少一处会挂的地方、少一份要轮换的凭证、少一个凌晨三点要爬起来重启的东西。

---

## ✨ 它不像个 J2ME 玩具

浏览器能做的事，它基本都做了——只不过画布只有 360×640 个像素，堆只有几百 KB。

|  |  |
|---|---|
| 🌌 **空间** | 底部「空间」标签聚合：空间动态（好友说说、图片、分页、评论）、我的空间（自己的说说、发文字/图片、删除、改可见范围）、主页动态（原始 feed 子集与分享卡片）、空友爱看（原始推荐 feed 与推/赞/关注）；说说详情可点赞、评论/回复、拉黑评论者并生成分享卡片；走 SnowLuma QZone 扩展，不伪造访客数/新发表数 |
| 💬 **聊得动** | 私聊 / 群聊文本、图片、收藏表情、语音发送与播放；聊天视频/音频点按进入应用内播放（先落盘再播放），播放页右上角「···」支持转发/收藏/保存到手机/其他应用打开/定位聊天；播放页有进度滑条/拖动跳转、同会话音频视频列表的上一/下一，设备支持 RateControl 时才显示倍速；发送中气泡、失败重试、撤回 |
| 🖼 **看得清** | 点图全屏看原图，黑底等比缩放；GIF 标角标并尝试 MMAPI 原生播放 |
| 📜 **翻得到底** | 进聊天回填 20 条，到顶继续向上翻页，一次 50 条，双游标 |
| 👥 **认得出人** | 好友分组、群列表、群成员宫格、群名片 / 头衔 / 角色 / 等级 |
| 🎙 **说得出话** | 麦克风按钮点一下切「按住说话」，最长 60 秒，上滑取消 |
| 📌 **管得住乱** | 长按会话置顶、消息免打扰；免打扰只留灰点，不占 tab 未读 |
| 🔔 **叫得应** | 消息提示音默认关闭；设置里可开启并拖音量滑条（0–100），只对实时收到的别人消息响 |
| 📷 **拍得到** | 输入栏 `+` 弹出小抽屉：图库（JSR-75 选择图片）或拍摄（CameraScreen 实时取景：底部左取消、中间圆形快门，轻点拍照/长按录像松手停止，录像最长 60 秒、不设体积上限）；拍照和录像都有返回/发送确认页 |
| 📇 **点得进去** | 浅蓝渐变封面 + 身份卡资料页：QQ 号 / 等级 / 签名 / 群公告 / 群文件统计 |
| 🔁 **断得起线** | 指数退避重连（1s → 30s），重连只探活账号，数据没变就不重拉 |
| 💾 **记得住** | 好友 / 群 / 会话 / 收藏表情落 RMS，冷启动先验账号再恢复列表 |
| 🎮 **演得出来** | `J2QQ-Demo: true` 离线演示模式，不联网也能把整个界面翻一遍 |

---

## 🔐 等等，它连 WSS？

CLDC 上根本没有能撑起 WebSocket 的系统 TLS：`HttpsConnection` 只有请求/响应语义，`SecureConnection` 是模拟器没实现的选包。

所以我们**写了一个 TLS 客户端塞进去**。

<table>
<tr><td width="38%"><b>一个 ClientHello 谈四代</b></td><td>TLS 1.3 / 1.2 / 1.1 / 1.0 同时报出，让服务端挑。</td></tr>
<tr><td><b>套件覆盖</b></td><td><code>TLS_AES_128_GCM_SHA256</code>，以及 <code>ECDHE_{RSA,ECDSA}_AES128_{CBC_SHA256,CBC_SHA,GCM_SHA256}</code>。</td></tr>
<tr><td><b>不是玩具握手</b></td><td>SNI、P-256 ECDHE、Extended Master Secret、RSA PKCS#1 v1.5 / RSA-PSS / ECDSA 验签。</td></tr>
<tr><td><b>会话恢复</b></td><td>TLS 1.3 PSK ticket、TLS 1.2 session id / RFC 5077 ticket，按主机缓存、自动尝试。</td></tr>
<tr><td><b>0-RTT early data</b></td><td>票据允许时把 HTTPS GET 提前发出去；服务端不收就在握手完成后重发。</td></tr>
<tr><td><b>实测过 Cloudflare</b></td><td>cftunnel / trycloudflare 同一套 TLS 前端。</td></tr>
</table>

图片和头像下载也走这套：`https://` 用自带 TLS，`http://` 用平台 `HttpConnection`。群头像按 CDN 约定 `p.qlogo.cn/gh/<群号>/...` 自己拼。

> ⚠️ **诚实地说**：J2ME 没有根证书库，所以**只校验证书有效期，不验证证书链**。
> `TlsConnection.setPinSha256()` 留了指纹 pin 的入口，需要更强保证就接上它。
> 不支持客户端证书、ALPN / HTTP/2。

---

## ⚙️ 传输分工：为什么是 HTTP + WS

OneBot 的端口天生同时提供两种通道，我们按**动作性质**拆，而不是图省事全塞一条：

| 通道 | 承担 | 理由 |
|---|---|---|
| **WS** | 事件推送、`send_private_msg` / `send_group_msg` / `delete_msg` | 高频低延迟，事件与发送共用一条长连接 |
| **HTTP POST** | 登录信息、状态、版本、好友/群/分组/资料、历史消息 | 低频一问一答，天生对应请求；大列表不堵住 WS 发送队列 |

端点从 WS 地址推导：`ws://host:3001/onebot` → `http://host:3001/onebot/<action>`。**HTTP 与 WS 必须同 host:port 及路径前缀。**

WS 请求由后台线程串行发送。自动重连时，已收到的聊天消息和发送回执会保留。主动断开或换号后，旧账号的待处理事件会失效。图片说说最多选 9 张，原图合计上限为 2 MiB。客户端逐张分块编码，避免在内存中同时保存整批 Base64 和完整请求。

HTTP 侧还带 keep-alive 单连接、Bearer token、Content-Length / chunked、20s 看门狗，以及 `403/408/425/429/5xx` 的 3s / 5s / 10s 退避重试（403 常见于 Cloudflare 边缘 1034）。**WS 发送永不自动重试**——重复消息比失败更糟。

---

## 🚀 五分钟上手

### 1 · 把协议端叫起来

装好 NapCat / Lagrange / go-cqhttp，然后**必须**满足这几条：

| 前提 | 为什么 |
|---|---|
| 上报格式为 **array** | 客户端只实现数组解析，不解析 CQ 码字符串 |
| 打开 **「上报自身消息」** | 否则你在电脑上发的消息不会推到手机，只能看见手机自己发的 |
| 有可达的 **`ws://` 或 `wss://`** | 独立 `websocketServers`，或在 `httpServers` 上开 `enableWebsocket` 复用端口 |
| HTTP 与 WS **同 host:port** | 读取走 HTTP、发送走 WS，两者必须在一个监听器上 |
| 接受 **WS 分片**并按需调大单条消息上限 | 客户端用 32 KiB 分片发送录像和图片说说；协议端必须接受 CONTINUATION，并把入站消息/帧上限（如 SnowLuma 的 `maxPayloadBytes`）调到足够大。该上限按**拼装后的整条消息**计算，不是单个 32KB 分片；SnowLuma 默认 100 MiB 可能不够，调得再大也仍受其 JSON 字符串上限约束（V8 约 512M 字符） |

### 2 · 构建

要 **JDK 24+**（`ClassFixer` / `ClassCheck` 用了 `java.lang.classfile`；本仓库在 25.0.3 验证过）。客户端源码仍按 `-source 8 -target 8` 编译——老 JDK 跑不完 `build.bat`。

另外还要一个 **JDK 8 的 `rt.jar`**：`build.bat` 第 6 步用 ProGuard `-microedition` 做 CLDC preverify，它只认 Java 8 的 rt.jar（ProGuard 6.2.2 读不了 JDK 25 的 jmod）。装个 JDK 8，把 `jre/lib/rt.jar` 的路径设进环境变量 `J2QQ_RT8` 再构建：

```bat
set J2QQ_RT8=D:\jdk8\jre\lib\rt.jar
```

```bat
check.bat     :: 语法检查 + 最多 475 项离线断言（0-RTT 那组需要 openssl，没有则 SKIP）
build.bat     :: 编译 → 打包 → ClassFixer → preverify → 校验 → 生成 jad
```

版本号只有一个来源：仓库根目录的 `VERSION`。`build.bat` 把它注入 jar 的 `MIDlet-Version` 与 jad，并生成 `BuildInfo`（User-Agent 也用它）——要改版本只改这一个文件，别去动 `META-INF/MANIFEST.MF`。

产物就两个文件，扔进任何 J2ME 运行时就行：

```
bin\J2QQ.jar   :: 直接装
bin\J2QQ.jad   :: 含 MIDlet-Permissions（socket / http / rms / file / RecordControl / VideoControl.getSnapshot）
```

### 3 · 指到你的协议端

三种方式，优先级从高到低：

```ini
# ① 打包时写进 MANIFEST，做成零配置分发包
J2QQ-OneBot: ws://192.168.1.10:3001
J2QQ-Token: your_access_token

# ② 应用内连接页填写，保存进 RMS
# ③ MANIFEST 加 J2QQ-Demo: true → 离线演示模式
```

---

## 🧪 跑起来的地方

| 用途 | 工具 | 说明 |
|---|---|---|
| **日常迭代**（推荐） | [KEmulator nnmod](https://github.com/shinovon/kemulator) · [下载页](https://nnproject.cc/kem/) | 桌面运行、启动快。设备预设选 `360x640`，开触屏 |
| **端到端验收** | [J2ME Loader](https://github.com/nikita36078/J2ME-Loader/releases)（Android） | 设 360×640，同局域网直连协议端 |
| **最接近目标机** | 一台真的 Nokia 700 / Symbian Belle | 二手很便宜，但要自己给 jar 签名（preverify 构建时已做） |

JDK 17+ 跑 KEmulator 记得补两个 `--add-opens`，不然它反射 `java.net.Socket` 私有字段会被模块系统拒掉：

```bat
java --add-opens java.base/java.net=ALL-UNNAMED --add-opens java.base/java.io=ALL-UNNAMED ^
     -Djava.library.path=. -Xmx512M -Dfile.encoding=UTF-8 ^
     -jar KEmulator.jar -jar bin\J2QQ.jar
```

<details>
<summary><b>⚠️ 两个不是 bug 的坑（点开）</b></summary>

<br>

- **jar 旁边不要放同名 `.jad`**：MIDP 里 JAD 属性优先于 manifest，会把 `J2QQ-OneBot` / `J2QQ-Demo` 直接盖成 null。
- **别点输入框**：KEmulator 点它会弹原生 `TextBox`，回来要靠软键。输入法也不可用，中文只能粘贴，英文数字直接敲、回车发送。

</details>

---

## 📐 边界在哪

营销归营销，该说清的还是得说清。**以下不是缺陷列表，是设计选择。**

| 做不到 | 原因 |
|---|---|
| 证书链校验 | J2ME 没有根证书库。加密有保障，服务器身份没校验；需要就接指纹 pin |
| 内置登录（账密 / 扫码） | QQ 登录发生在协议端，客户端只负责连 OneBot |
| 好友在线状态 | `get_friend_list` 只返回 `user_id` / `nickname` / `remark`，没有状态字段 |
| 主动登出 | OneBot 11 没这个动作，断开连接就是全部 |
| 超过 400KB 的图 / 512KB 的语音 | base64 膨胀 4/3，CLDC 的堆经不起更大 |
| 精确冷启动未读 | OneBot 没有未读接口，只靠 `get_recent_contact` 近似成「有新消息」，不冒充准确数字 |
| 本地聊天记录 | 只缓存预览 / 未读 / 时间，正文重启后靠历史接口回填 |
| 超过 500 条的上下文 | 每会话内存窗口 500 条，到顶就停止继续上翻 |
| KEmulator 里录音 | 它的 MMAPI 只有 `capture://image` / `video`，没有 `capture://audio` |
| 语音播放格式 | 优先用协议端 `get_record` 转成 AMR/WAV/MP3；不支持该扩展时只能直接播放 AMR/WAV/MP3 直链，SILK 需协议端先转码；真机解码器由厂商 MMAPI 决定 |
| 系统铃声音量 / 静音检测 | 提示音只控制自己的 `playTone` 音量，改不了系统铃声设置，也不能可靠判断手机是否静音 |
| KEmulator 里选图片 | KEmulator 的 JSR-75 文件系统没有真机相册目录，输入栏 `+` →「图库」打开的选择页可能为空；真机/正确挂载的存储才能选到图片 |
| 相机拍照/录像 | `+` →「拍摄」进入实时取景页：底部左下 X 取消、中间圆形快门（轻点拍照、长按录像松手停止）；确认页左上返回、右下发送。依赖设备 MMAPI 摄像头与 `VideoControl.getSnapshot` 权限；KEmulator 本机摄像头不可用时会显示「相机不可用」，真机/可用 webcam 才能验证 |
| 相机高级控件 | JSR-135 没有通用的闪光灯、画面比例、美颜、切换摄像头 API，取景页不显示这些按钮，也不做假开关 |
| 聊天媒体播放 | 视频/音频消息先流式下载到 JSR-75 临时文件再播放，不在内存里放整段；播放页 `···` 的转发/收藏/保存/其他应用打开/定位聊天已接上消息上下文；进度条 seek/上一/下一/倍速已接入（倍速仅在设备有 RateControl 时出现）。KEmulator 配置可写盘符后已能落盘并下载视频片段，但其 MMAPI 视频播放失败；真机待验。QQ空间已接入空间动态/我的空间/发布/互动/分享/主页动态/空友爱看子集（不做视频说说），微信/小红书等外部平台不接入 |
| 录像大小 | 录制先写手机临时文件，发送走分片流式 WebSocket，客户端不设体积上限；最长 60 秒自动停止。实际能发多大仍受协议端的单条消息限制（例如 SnowLuma 当前一条 JSON 字符串上限约 512M 字符，Base64 视频约 384MiB 原始文件），失败会明确提示而不是截断 |

### Symbian 平台限制（跟踪中）

Symbian 对未签名 MIDlet 有两条额外的平台限制，都不是 J2QQ 自身的 bug：

- **网络端口**：未签名 MIDlet 连接 80/443/8080 会被 Symbian 的 MIDP 保护域策略阻断（`SecurityException: Target port denied to untrusted applications`）；J2QQ 自带 TLS 栈，WSS 必须由应用自己经 RAW socket 出站到 443。临时方案是 [Symbian JRT Security Patch（#7）](https://github.com/XChen446/J2QQ/issues/7)，成因、长期方向与 TODO 见 [#6](https://github.com/XChen446/J2QQ/issues/6)。
- **常驻通知 / 未读**：普通 MIDlet 不能自行创建系统级常驻通知接口，红点/未读数只能按在线事件近似。是否可通过系统级高权限框架（参考 Shizuku / Magisk 模型）解决，见 [#6](https://github.com/XChen446/J2QQ/issues/6)。

### 前提接口（不做兜底）

三个**不在 OneBot 11 标准里**、但被当作前提的扩展：

`get_friends_with_category` · `get_group_msg_history` · `get_friend_msg_history`

主流协议端（NapCat / Lagrange / go-cqhttp）都实现了，实测 NapCat 三个都通。**客户端没有降级分支**：拿不到就只是没有分组名、没有历史消息——不猜协议端、不切模式、不造假数据。

> 可选扩展：`fetch_custom_face`（收藏表情）、`get_recent_contact`（近似未读）、`get_group_file_system_info` / `get_profile_like`（资料页统计行）、`get_record`（语音转码；不支持时退回语音直链）。
> 缺失就对应区域不显示，**绝不填 0**。手机号、邮箱、地区等隐私字段不读取也不展示。

---

## 🏗 内部长什么样

```
src/com/qq/client/
  QQMidlet.java    入口：Demo / 直连 / 连接页
  Session.java     会话中枢：连接、联系人、会话、事件分发
  model/           Friend / Group / Message / Conversation / Presence
  net/             OneBotWs / WsFrame / Json / Base64 / StepPool / HttpFetch / VoiceRecorder / VoicePlayer / NotifyTone
  onebot/          Api(WS 动作) / HttpApi(HTTP 读取) / EventParser / Segment
  tls/             自带 TLS 1.0–1.3：握手、记录层、会话恢复、0-RTT
  store/Rms.java   RMS 持久化
  ui/              自绘控件与界面（ChatScreen / Tabs / ProfileScreen …）
```

三条线程域贯穿始终：**WS 线程**读帧解事件，**HTTP 线程**只做只读请求，**UI 线程**独自拥有所有集合与重绘。跨线程一律走 `Session.postEvent()`（内部 `display.callSerially`），并用 `dataEpoch` 代次丢弃换号后迟到的旧事件。

<details>
<summary><b>给改代码的人（点开）</b></summary>

<br>

- 唯一门禁是 `check.bat`（最多 475 项断言，退出码必须是 0）；产物只通过 `build.bat` 生成。
- 最终 jar 里**不能有** `javax/microedition` 的 class，class 文件版本必须 ≤ 48 且不能带 `MethodParameters`——`tools/ClassFixer.java` 负责修，`ClassCheck` 负责验。
- 只用 CLDC 1.1 存在的 API：没有泛型、没有 `StringBuilder`、没有 `HashMap`、没有 `java.util.regex`。
- `.bat` 必须 CRLF + 纯 ASCII。
- 架构、约束、踩过的 32 个坑，全在 [AGENTS.md](AGENTS.md)；决策依据与验收记录在 [HANDOVER.md](HANDOVER.md)。

</details>

---

## 📄 许可证

**多许可证聚合**，不是整库一个证：

- **Apache-2.0** —— 默认，其余源码
- **LGPL-3.0-or-later** —— `src/com/qq/client/tls/**`（`BigInteger.java` 除外）、`net/StepPool.java`、`net/StepJob.java`
- **Bouncy Castle / MIT-style** —— `src/com/qq/client/tls/BigInteger.java`，见 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)
- **Apache-2.0** —— `src/org/bouncycastle/util` 下的两个本地 shim（不是 BC 原代码）

对外发二进制请一并带上 `LICENSE`、`LICENSE-LGPL-3.0`、`THIRD_PARTY_NOTICES.md`。

---

## ⚠️ 合规与免责

- 桥接版用第三方协议登录 QQ **有封号风险**（该链路已退役，但风险同样适用于协议端一侧）。**建议只用小号。**
- 在中国大陆面向公众提供即时通讯服务需要 ICP 备案 / 许可并履行内容管理义务。
- 本项目**仅供学习交流使用**。

<div align="center">
<br>
<sub>如果这台 2007 年的机器让你笑了一下，点个 ⭐ 让它多活几天。</sub>
</div>
