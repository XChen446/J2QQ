# 消息帧能力与消息操作调研

> 状态：**已实现，边界已核对**。27 项均落地；内存/协议端证据分级见 §7 与 §9。这是功能取舍和模型演进的底稿，不是用户手册。
>
> 依据：
> - OneBot 11 标准：`api/public.md`、`message/segment.md`、`event/message.md`
> - NapCat 4.18.42 OpenAPI（扩展接口）
> - 当前源码：`EventParser.java`、`Message.java`、`ChatScreen.java`、`Session.java`
>
> 读这个文档时，先区分三件事：**OneBot 11 标准一定有**、**NapCat 等协议端扩展**、**纯客户端能做**。

## 1. 先说结论

- 一条 Incoming 消息事件能带来的信息，比现在的 `Message` 多很多。
- 当前 `Message` 只保留渲染文本、第一个媒体和很有限的发送者字段；原始 `message` 消息段、`sender` 细节、`reply/at/face` 的 id 都丢了。
- 客户端想自己拼"逐条转发 / 合并转发"，不需要依赖 NapCat 的 forward action；标准 `send_*_msg` + 原始 `message` 段即可，或按 `message_id` 调标准 `get_msg`。
- **多选不是菜单动作，而是一个选择模式**：进入后输入栏整体换为底部操作栏（逐条转发 / 合并转发 / 保存到手机 / 收藏 / 删除 / 复制 / 退出）。
- 本轮已明确不做：本地删除、表情回应、系统剪贴板复制。
- 撤回不做本地权限/时限判断：只负责发 `delete_msg`，服务端拒绝后客户端必须能显示原因。
- 收藏、设为精华：协议端扩展能力，**尽力而为 = 客户端只管发对应 action**；不预检、不做能力探测、不做开关、不判断权限，协议端返回失败就把错误文案显示出来。

## 2. 一条消息事件到底有什么

标准群消息事件（字段摘自 OneBot 11 `event/message.md`，`message_seq` / `message_format` 是常见实现补充）：

```json
{
  "time": 1735000000,
  "self_id": 10001,
  "post_type": "message",
  "message_type": "group",
  "sub_type": "normal",
  "message_id": 1000,
  "group_id": 55501,
  "user_id": 20002,
  "anonymous": null,
  "message": [
    {"type": "reply", "data": {"id": "999"}},
    {"type": "at", "data": {"qq": "10001"}},
    {"type": "text", "data": {"text": " 看这个 "}},
    {"type": "image", "data": {"file": "abc.jpg", "url": "https://...", "file_size": "12345"}}
  ],
  "raw_message": "[CQ:reply,id=999][CQ:at,qq=10001] 看这个 [CQ:image,file=abc.jpg]",
  "message_seq": 123456,
  "message_format": "array",
  "font": 0,
  "sender": {
    "user_id": 20002, "nickname": "Tom", "card": "汤姆",
    "sex": "male", "age": 20, "area": "上海",
    "level": "1", "role": "member", "title": ""
  }
}
```

标准提醒：`sender` 各字段只是"尽力提供"（可能缺失或缓存过期）；匿名消息时不得信 `sender`。`message_seq`、`message_format` 不在标准事件字段表，但 NapCat/常见实现会给，当前 `EventParser` 已读 `message_seq`。`message_sent` 还有 `post_type=message_sent`、`target_id` 等；历史接口条目没有 `post_type`，但字段形状同 message，当前解析器也接纳。

### 2.1 `message` 消息段数组

不是只有一段文本：完整数组里可能有 `text`、`face`、`image`、`record`、`video`、`at`、`reply`、`forward`、`node`、`share`、`music`、`xml`、`json` 等（见 OneBot `message/segment.md`）。各类段里往往有真正需要的信息：

- `reply.data.id`：引用/回复目标 message_id
- `at.data.qq`：@ 目标 QQ
- `face.data.id`：QQ 表情 id
- `image.data.file` / `url` / `file_size`
- `record.data.file` / `url`
- `node.data.id`，或自定义 `node.data.user_id / nickname / content`

当前代码在 `EventParser.parseMessage` 里：`m.text = Segment.toText(segs)`，`Segment.firstMedia(segs)` 只取**第一个**媒体段的类型和 URL，然后就把 `segs` 丢掉。

## 3. 当前 `Message` 实际留下什么

> 注：本节是调研时的基线；M1–M5 后 Message 还保留 `rawSegments`、sender 快照和事件级元数据（见 §9.1）。

`Message` 当前（不含 UI 状态）有：

```
id / seq / time / me / text / media / mediaUrl / sender / senderId / gif
```

另有一堆 UI 字段：`state`、`localId`、`imgState`、`imgW`、`imgH`、`img`、`failWhy` 等。

映射关系：

| 原始字段 | 当前去向 |
|---|---|
| `time` | `m.time`（<=0 时用当前时间补） |
| `message_id` | `m.id`（字符串） |
| `message_seq` | `m.seq` |
| `post_type` / `user_id == self_id` | `m.me` |
| `message_type` / `group_id` / `user_id` / `target_id` | 仅用于算会话键；不保存在 Message |
| `message` 段数组 | 只取 `toText()` 文本和 `firstMedia()` 首媒体；原始数组丢弃 |
| `raw_message` | 仅在 `message` 不是数组时作为文本兜底；否则丢弃 |
| `message_format` / `font` / `sub_type` | 丢弃 |
| `sender.card` / `sender.nickname` | 仅群聊非自己时合并成一个显示名存 `m.sender`；私聊不存 |
| `sender.user_id` | 仅群聊非自己时存 `m.senderId`；私聊不存 |
| `sender.sex/age/area/level/role/title` | 丢弃 |
| `anonymous.id/name/flag` | 丢弃 |

**现在丢掉的**：所有 `reply/at/face` 的 id、所有非首段/非首媒体、`file` 原始字段、发送者角色/头衔/等级、匿名信息、`raw_message`、`font`、`sub_type`、`message_format`。这些正是"消息帧能长出更多功能"的原料。

## 4. 消息帧里还能长出的功能

| 帧里的东西 | 可支持的功能 |
|---|---|
| 完整 `message` 段数组 | 逐条转发 / 合并转发 / 收藏 / 高保真复制 / 多图消息显示 |
| `reply.id` | 在气泡里显示引用条、点引用跳转；发送引用回复 |
| `at.qq` | 真正的 @ 提及（发送侧长按头像已经用到 `at`） |
| `face.id` | 消息正文里的 QQ 自带表情（不是“表情回应”）；保留后可原样转发，配好表情资源后才谈显示 |
| `image.file/url/file_size`、`record.url` | 保存原图/原语音、转发原媒体、显示文件大小 |
| `sender.nickname/card` | 群聊发言人、转发 node 的 nickname |
| `sender.role` | 识别群主/管理员（管理员能力、标签） |
| `sender.title/level/role` | 群头衔/等级/角色展示；颜色不是协议字段，要按 `level`/`role` 自行映射 |
| `anonymous` | 匿名消息特殊展示 |
| `sub_type` | 系统提示/匿名消息区分 |
| `message_seq` | 历史分页（已经在用） |
| `message_id` | 引用、撤回、精华、转发、收藏的锚点 |

## 5. 消息操作矩阵

图例：✅ = 标准或纯客户端可做；⚠️ = 有权限/扩展/兼容性条件；❌ = 不做或标准下做不到。

### 5.1 单条消息长按菜单

| 操作 | 方案 | OneBot 11 标准 | NapCat 4.18.42 | 当前决定 |
|---|---|---|---|---|
| 多选 | 纯客户端进入选择模式 | 无 | 无 | ✅ 做（是模式，不是弹窗动作） |
| 引用 | `reply` 消息段，填 message_id | `reply` 段 | 同标准 | ✅ 做 |
| 撤回 | `delete_msg(message_id)` | `delete_msg` | 同标准 | ⚠️ 做；不本地判断时限/权限，服务端错误要可见 |
| 逐条转发 | 客户端按原消息段重发到目标会话 | `send_*_msg` | 不依赖扩展 | ✅ 可做，需原始段/get_msg |
| 合并转发 | 客户端拼 `node` 段再发送 | `node` 段可发 | 另有 `send_*_forward_msg` | ✅ 可尝试，兼容性待验 |
| 保存到手机 | `ImageLoader.loadRaw` → `FileUtil` | 无 | 无 | ✅ 本地做；JSR-75 file 权限待核 |
| 收藏 | `create_collection(rawData, brief)` | 无 | `create_collection` | ⚠️ 尽力而为：直接发，失败显示协议端错误 |
| 设为精华 | `set_essence_msg` | 无 | `set_essence_msg` | ⚠️ 尽力而为：直接发，失败显示协议端错误 |
| 表情回应 | `set_msg_emoji_like` | 无 | `set_msg_emoji_like` | ❌ 不做（设备字体显示不了相应 emoji） |
| 复制 | 应用内剪贴板/回填输入框 | 无（标准 MIDP 无系统剪贴板） | 无 | ❌ 不做（不做系统剪贴板） |
| 本地删除 | 本地移除 msgs | 无 | 无 | ❌ 不做；重拉历史会再现，需墓碑 |

标准里没有 `get_supported_actions`（那是 OneBot 12），扩展能力没法可靠枚举；直接调，失败按协议端返回显示。

### 5.2 多选模式底部操作栏

**语义**：从"多选"进入后，不是弹菜单，而是进入选择模式——消息上出现勾选，标题显示已选数量，**底部输入栏整体换为操作栏**，退出恢复输入栏。

| 底部按钮 | 方案 | 依赖 | 决定 |
|---|---|---|---|
| 逐条转发 | 对选中 message 逐条用原段 send_*_msg 重发 | 客户端 | ✅ 可做 |
| 合并转发 | `get_msg` 或原段 → 组 `node` → 发送 | 客户端 + 标准 node 段 | ✅ 可尝试 |
| 保存到手机 | `ImageLoader.loadRaw` → `FileUtil` 落盘 | 客户端/JSR-75 | ✅ 可做 |
| 收藏 | 同单条收藏 | NapCat 扩展 | ⚠️ 尽力而为：直接发 |
| 删除 | 本地移除选中消息 | 无 | ❌ 不做 |
| 复制 | 应用内拼文本 | 无 | ❌ 不做 |
| × 退出 | 退出选择模式，恢复输入栏 | 无 | ✅ 做 |

注：PC QQ 截图上的"保存至电脑"，在 J2QQ 手机端对应语义是"保存到手机"，不是多设备传输。

## 6. 模型改动候选

### 方案 A：在 `Message` 保留原始段（客户端转发最快）

- 增加 `public Object rawSegments`（直接保留 `Vector` 的 `message` 段数组引用）。
- 需要转发 node 时再补 `senderNickname`（`sender.nickname`，群名片不能替代它）、可选 `senderRole`。
- 优点：转发/引用不需要额外网络；不丢失 reply/at/face/多图等。
- 风险：每条消息多一个段数组，500 条/24 个 ChatScreen 的内存会涨；要算预算。
- 当前 `EventParser` 已经拿到 `segs`，接入点现成。

### 方案 B：不存原始段，按 `message_id` 调标准 `get_msg`

- 需要给 `HttpApi` 加 `get_msg`。
- 优点：不增聊天内存。
- 风险：多一次 HTTP 请求；老消息/协议端可能取不回；需要协议端实现标准 `get_msg`。

已选方向：**活跃消息保留 rawSegments 为主，`get_msg` 兜底**（已实现；长消息从 get_msg 响应直接取 message 数组）。这样回复引用、表情 id、多段媒体、群头衔等都有原始依据；不保存整个事件，只保存消息段数组和必要的 sender 字段。

## 7. 当前实现与已知边界

1. M1–M5：`rawSegments`、sender 快照、事件级元数据、回显合并均已接；单条最多 32 个顶层段且整树约 32K 字符，每会话 500 条消息、最多 24 个 ChatScreen；HTTP 响应体另有 1MB 硬上限。
2. A1/A2：`get_msg`/`get_forward_msg` 包装已接入转发展开；长消息转发直接从响应取 `message` 数组，绕过 32 段展示上限；`node/forward` 内联、`com.tencent.multimsg` JSON、`viewMultiMsg` XML 都有路径，XML 无 `m_resid` 时只展示并提示不可展开。
3. I5：撤回失败走 `EVT_SYS` 到 UI `alert`，客户端不做本地时间/权限判断。
4. I1：长按菜单只对可操作状态（非系统/已撤回）开放，撤回仍只依赖服务端回执。
5. I6/I7：目标选择页带好友/群号，按下/松手命中同一行才选定；逐条转发按原段优先、`get_msg` 兜底。
6. JSR-75 `Connector.file` 权限已在 jad 的第 5 条补齐；保存写盘在下载工作线程，UI 只收结果。
7. I2/I3/I9/I10：多选、选择底栏、按媒体槽保存与文件级进度/失败汇总均已接；收藏/精华作为扩展动作尽力而为。
8. 已知内存边界：`get_forward_msg` 响应体受 `HttpApi` 1MB 硬上限约束，解析后仍先物化再按 50 条显示（标题标“前 N/共 M 条”）；合并转发发送上限 50 条；多图消息最多保留 4 个缩放图槽，只加载视口附近的槽，离开聊天页时释放已加载缩略图。`rawSegments` 保留整树字符上限约 32K；解析阶段仍可能暂时持有不超过 1MB 的 HTTP 数据。
9. 协议端证据：A2 的扩展 action 只证明当前测试协议端接受；不保证所有 OneBot 11 实现。

## 8. 已定 / 待定

- 已定不做：本地删除、表情回应、系统剪贴板复制。
- 已定方向：消息模型以 `rawSegments` 方案为主、`get_msg` 兜底；多选要作为"选择模式"做；撤回不做客户端权限/时限判断，缺的是错误可见；转发走客户端拼装（不依赖 NapCat 的 forward 扩展）。
- 已澄清："保存到手机"是本地保存，不是多设备传输。
- 尽力而为（收藏、设为精华）：客户端只管发对应扩展 action；不做能力探测/开关/权限预判，报错让客户端认得并显示。
- 不混淆：`face.id` 是消息正文里的 QQ 内置表情段（`type=face`），**不是**“表情回应”；表情回应是 `set_msg_emoji_like` 的消息外状态，标准消息事件里也没有回应列表，本轮不做。
- 已验证：授权群和私聊都接受带 node 的 `send_group_msg`/`send_private_msg`；`get_msg`/`get_forward_msg` 可取回；JSR-75 文件权限已补。证据范围仅限测试协议端。

## 9. 可执行待办（由本文拉出）

> 按"可独立验收"为一条粗切：共 **27 条** = 主线 25 + 收藏/精华尽力而为 2。均已落地；证据等级和已知边界见前文。
> 已否决的本地删除、表情回应、系统剪贴板复制不列入；纯 UI 细节不单列。

### 9.1 模型与解析（P0，阻塞后面）

- [x] **M1** `Message.rawSegments`：保留 `message` 段数组引用，`EventParser` 解析时挂上。
- [x] **M2** sender 快照：`nickname`、`card`、`role`、`level`、`title`（私聊发送者信息也要能补）。
- [x] **M3** 事件级元数据：按需保留 `sub_type`、`anonymous`、`message_type`、`raw_message`、`font`、`message_format`。
- [x] **M4** 去重/合并路径保留原始段：`addMessage`、`mergeEcho`、`markSent`。
- [x] **M5** `rawSegments` 上限：只存消息段数组和必要 sender 字段，不存整个事件；单条最多 32 个顶层段且整树约 32K 字符、每会话 500 条、最多 24 个 ChatScreen。HTTP 响应体另有 1MB 硬上限。

### 9.2 标准 API / 协议（P1~P2）

- [x] **A1** `HttpApi.get_msg(message_id)` 包装，作为 rawSegments 缺失时的兜底。
- [x] **A2** `get_forward_msg`（P2，读取合并转发卡片里的内容；action 包装已加，支持 node/forward 内联记录、multimsg JSON 卡片和 viewMultiMsg XML 卡片；XML 无 m_resid 时只展示并提示不可展开）。

### 9.3 交互与操作（P1）

- [x] **I1** 可操作状态消息（非系统/已撤回，不只自己）长按菜单；按消息类型和可用性决定菜单项。
- [x] **I2** 多选模式：`selectionMode`、选中集、勾选、标题计数、退出。
- [x] **I3** 多选时输入栏整体替换为底部操作栏（逐条转发/合并转发/保存到手机/收藏/退出）。
- [x] **I4** 引用/回复输入态：预览条、取消、发送 `reply` 消息段。
- [x] **I5** 撤回只管发 `delete_msg`；补上失败可见（`EVT_SYS` 现在会弹 UI 提示）。
- [x] **I6** 转发目标选择页（复用好友/群列表）。
- [x] **I7** 逐条转发：按原段或 `get_msg` → `send_*_msg` 逐条重发。
- [x] **I8** 合并转发：拼 `node` 消息段 → 发送；处理嵌套内容。
- [x] **I9** 多选"保存到手机"：`ImageLoader.loadRaw` → `FileUtil` 下载队列。
- [x] **I10** 多步操作进度/失败汇总（正在保存 2/5、哪条失败、为什么）。

### 9.4 富渲染（P1~P2）

- [x] **R1** 气泡内引用条（`reply.id`，支持有符号编号；回显合并后重算行高；点击跳转/定位原消息）。
- [x] **R2** `face.id` 资源映射；没有资源前至少保留原段可原样转发。
- [x] **R3** 多图/多段媒体：最多 4 个可取图片槽，混合正文保留；点击按槽打开，保存按槽展开。
- [x] **R4** 群头衔/等级/角色标签；颜色按 `level`/`role` 客户端映射。
- [x] **R5** 匿名、分享、音乐、XML/JSON 等特殊段有摘要/兜底；普通 JSON/XML 无 prompt/title 时只显示通用占位，不解析任意卡片内嵌标题。

### 9.5 尽力而为（P2，NapCat-only；客户端只管发，报错可见）

- [x] **B1** 收藏：直接调 `create_collection(rawData, brief)`；失败显示协议端错误。
- [x] **B2** 设为精华：直接调 `set_essence_msg`；失败显示协议端错误（不预判群管理员）。

### 9.6 验证与文档（P1）

- [x] **V1** 核对 JSR-75 `Connector.file` 权限（jad 已补第 5 条权限）。
- [x] **V2** 真机/协议端兼容性实测：私聊 `send_private_msg` 与授权群 `send_group_msg` 的 node 数组均实测，`get_msg`/`get_forward_msg` 可取回；`ApiSelfTest` 只证明客户端请求形状，不证明所有协议端。
- [x] **V3** 新纯逻辑单测（原段保留、模型合并、node 组装）、AGENTS/HANDOVER 更新；`HttpApiSelfTest` 的参数由正式 `getMsgParams`/`getForwardMsgParams` 生成，请求仍走 exchange 直测；包装方法本身未直调 server（已知测试缺口）。
