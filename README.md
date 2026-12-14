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
| 协议端要有可达的 **`ws://`** 端口 | 可以是独立的 `websocketServers`，也可以在 `httpServers` 上打开 `enableWebsocket` 复用端口 |
| 必须是 **`ws://` 不能是 `wss://`** | J2ME 没有 TLS。真要加密，只能在链路层想办法 |

协议端侧的「能力差异」用探测处理，不写死：

| 接口 | 不在 OneBot 11 标准里 | 不支持时 |
|---|---|---|
| `get_friends_with_category` | 好友分组 | 好友列表不分分组，界面显示降级说明 |
| `get_group_msg_history` | 群历史消息 | 进群聊时没有历史回填，只显示新消息 |
| `get_friend_msg_history` | 私聊历史消息 | 同上 |

---

## 2. 构建

需要 JDK（8 以上均可，本仓库在 JDK 25 上验证）。

```bat
check.bat     :: 语法检查 + 全部离线自测（173 项断言）
build.bat     :: 编译 + 打包 + 校验 + 生成 jad
```

产物：

- `bin\J2QQ.jar`  —— 可直接安装
- `bin\J2QQ.jad`  —— 含 `MIDlet-Permissions`（socket / http / rms）

**为什么是这套构建**：本机没有 WTK，JDK 25 也已移除 `-bootclasspath`。
所以路线是 `javac -source 8 -target 8` + `tools/stubs` 里的 MIDP 桩库。
两点关键：

1. `-target 8` 不是可选项 —— class 文件必须是 v52，J2ME Loader 的 dexer 拒绝更高版本。
2. 桩库**只编译不打包**。`build.bat` 的第 5 步会检查 jar 里没有
   `javax/microedition`，混进去真机会报
   `MIDlet cannot be cast to javax.microedition.midlet.MIDlet`。

没有 `preverify`（需要 WTK）。KEmulator 与 J2ME Loader 能吃未 preverify 的 jar；
**真机需要另外补 `preverify`**。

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

- 私聊 / 群聊收发（文本、QQ 原生表情、图片）
- 会话列表（未读角标、最后一条预览、时间）
- 好友列表（含 `get_friends_with_category` 分组，探测不到就降级）
- 群列表（`get_group_list`，独立的「群」标签页）
- 消息撤回（自己发的长按撤回；别人撤回显示灰字）
- 群系统通知与戳一戳（入群/退群/禁言/管理员/戳一戳）
- 进聊天页时回填最近 20 条历史消息
- 断线自动重连（指数退避，1s → 30s）
- 好友 / 群 / 自身信息落 RMS，重启后列表还在

## 5. 明确不做 / 做不到

| 项 | 原因 |
|---|---|
| TLS / `wss://` | CLDC 1.1 没有 SSL 实现 |
| 好友在线状态 | `get_friend_list` 只返回 `user_id/nickname/remark`，没有状态字段 |
| 内置登录（账号密码 / 扫码） | QQ 登录发生在协议端；客户端只连 OneBot |
| 主动 logout | OneBot 11 没有这个动作，断开连接就是全部 |
| 超过 400KB 的图片 | base64 会膨胀 4/3，CLDC 的堆经不起更大 |
| 本地聊天记录持久化 | 只有内存会话；重启后靠历史接口回填 |

---

## 6. 测试环境与模拟器选型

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
| **真机近似 / 真正连上协议端** | [J2ME Loader](https://github.com/nikita36078/J2ME-Loader)（Android） | 可指定分辨率与设备档位（设 360×640）。它是 Android 应用，**和 NapCat 在同一局域网**，所以只有它能实测「连上真实协议端、收发消息」这条判据 |
| **最接近 Nokia 700** | 一台真的 Nokia 700 / Belle 手机 | 二手很便宜。但需要：补 `preverify`、对 jar 自签名，否则权限会反复弹框 |

推荐组合：**KEmulator 做日常迭代 + J2ME Loader 做端到端验收**。
真想上 Symbian 真机，再去补 preverify 与签名。

---

## 7. 目录

```
src/com/qq/client/
  QQMidlet.java        入口：决定去连接页还是主界面
  Session.java         会话中枢：连接、联系人、会话、事件分发
  Settings.java        上游地址与 token（RMS）
  model/               Friend / Group / Message / Presence
  net/                 OneBotWs（连接）/ WsFrame（帧）/ Json / Base64 / ImageLoader / FileUtil / Sender
  onebot/              Api（动作与 echo）/ EventParser（事件归一）/ Segment（消息段）
  store/Rms.java       好友、群、自身信息持久化
  ui/                  自绘控件与 7 个界面
test/                  可在桌面 JDK 直接跑的离线自测
tools/stubs/           MIDP 桩库（仅编译用）
tools/make-jad.ps1     生成 jad
docs/                  frp-tunnel.md（穿透办法）/ protocol-j2qq-legacy.md（旧私有协议存档）
```

---

## 8. 合规与免责

桥接版用第三方协议登录 QQ 有封号风险（现在这条链路已退役，
但风险说明仍适用于协议端一侧），建议只用小号。

在中国大陆面向公众提供即时通讯服务需要 ICP 备案/许可并履行内容管理义务。

本项目仅供学习交流使用。
