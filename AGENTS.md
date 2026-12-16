# 仓库约定

这个仓库正从「J2ME QQ 仿制 + Java 桥」重写成**手机端自己当 OneBot 11 应用端**。
动手前先读 [HANDOVER.md](HANDOVER.md)：目标与完成判据、硬约束、已定决策、清洗规则、待办都在那里。

## 动手前必看的两条

1. **客户端是 CLDC 1.1 子集。** 只用 `StringBuffer` / `Hashtable` / `Vector`；
   构建用 `javac -source 8 -target 8 -cp tools\stubs`（本机没有 WTK，`-bootclasspath` 也已被 JDK 25 移除）。
2. **新类必须能在 JDK 上直接跑自测再谈打包。** `-source 8` 只保证语法，不保证 API 在 CLDC 上存在；
   `test/JsonSelfTest.java` 是范本。

## 归属

- 活代码：`src/`
- 参考实现（旧客户端 UI / 桥 / 私服，待归档）：`client/`、`bridge/`、`server/`、`legacy/`
- 桩库与工具：`tools/stubs/`

改动范围与完成判据以 HANDOVER.md §7 为准；仓库没有 `.git` 时，删除前进先建基线。

## 传输分工

- 事件推送、发送/撤回：WS（`OneBotWs` + `Api`）。
- 只读查询（登录信息/列表/资料/历史）：HTTP（`HttpApi`）；大列表/历史禁止走 WS。
- 裁定粒度是「动作」，不是每次调用：同一动作只选一条通道，不做 HTTP↔WS 自动 fallback；
  例外要在代码注释或提交里写明理由。
- HTTP 只读请求对 403/429/5xx 按 3s/5s/10s 退避重试（403 常见于 Cloudflare
  边缘 1034，换节点可能通过）；网络错误立即重开一次；WS 发送不自动重试（避免重复消息）。
- 重连先 `get_login_info` 探活：self_id 没变就跳过列表/分组/版本，只恢复在线态；
  变了再走完整加载。首次连接仍完整加载。
- 登录/重连高峰期允许把个别只读请求临时改走 WS（防 HTTP 429），
  但要在代码/提交里写明是哪条、为什么，且不改变该动作的常规通道。
- 新增动作必须补对应自测（WS → `ApiSelfTest`；HTTP → `HttpApiSelfTest`）。

## TLS

- 客户端自带 TLS（`tls/` 包），不要引入系统 `HttpsConnection`。
- 证书只校验有效期，不做链校验；改 TLS 必须跑 `check.bat` 的 TLS 段
  （JDK SSLServerSocket 的版本/套件矩阵 + OpenSSL 0-RTT），并保持 CLDC 子集。
- KEmulator 跑 jar 必须带
  `--add-opens java.base/java.net=ALL-UNNAMED --add-opens java.base/java.io=ALL-UNNAMED`。

## 扩展接口

- `get_friends_with_category` / `get_*_msg_history` 是 README 声明的前提条件，不做兜底/降级分支。
- 收藏表情是可选扩展 `fetch_custom_face`：返回 URL 列表；客户端用自带 TLS 下载后以
  `base64://` 放进 image 段发送（URL 直发依赖协议端 fetch，实测 SnowLuma 会 fetch failed）。
  不支持时面板为空。
- OneBot 11 没有 `get_supported_actions`（那是 OneBot 12 的元动作）；不要假设能枚举协议端能力。
  要探能力只能启动时对已知扩展动作试探、按 `retcode 1404` 判定，且不要做成静默降级。
- 历史分页同时带 `message_id` 和 `message_seq`（各自传真实值，不要强相等）；响应会包含游标本身，
  客户端按 `message_id` 去重。
- 协议端可能只认其中一个（本机认 `message_id`、忽略 `message_seq`，拿 seq 当 id 会返回空）；
  seq 确实缺失时才按 id 解析兜底。
- 滚动上翻不要按拖动事件连发：到顶松手后安静 250ms 才请求，一次手势最多一页，
  翻页 50 条，带 `loadingOlder` 防重入。
  这个动作天然串行，不需要为了“省请求”改走 WS（WS 不会减少请求数，反而和发送抢串行队列）。

## 线程

Session 有 WS 线程、HttpApi 工作线程、UI 线程；跨线程只走 `postEvent`
(display.callSerially)，不要在 WS/HTTP 回调里直接改 friends/groups/chats。

## 验证与卫生

- `check.bat` 是唯一门禁；产物只通过 `build.bat` 生成，不要手改 jar。
- 测试用的 token / QQ 号 / 昵称 / 隧道 hostname / 截图不入库；
  带 token 的临时 jar 只放 `bin\`（已 gitignore），测完删除。
- KEmulator 的 MMAPI 没有 `capture://audio`（只有 capture://image / video），
  语音录音只能在带 JSR-135 录音实现的真机上验；`VoiceSelfTest` 用 `tools/stubs` 的模拟 Player。
- jar 旁边的同名 `.jad` 会覆盖 manifest 的 `J2QQ-OneBot` / `J2QQ-Token`，测试时别放。

