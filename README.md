# J2QQ —— 基于 J2ME 的即时通讯系统(客户端 + 服务端)

一个以 QQ 为蓝本、可在 J2ME(MIDP 2.0 / CLDC 1.1)手机上运行的即时通讯程序。
客户端为**纯自绘 Canvas 界面**(无 LWUIT 等第三方依赖)。

服务端有两个版本:
- **私服版**(`server/`):自建账号/好友/离线消息体系,零外部依赖,开箱即用;
- **桥接版**(`bridge/`):OneBot 11 网关,对接真实 QQ(**NTQQ + NapCat**,当前采用方案),
  手机上直接和真实 QQ 好友/群聊天,支持消息时间、撤回、戳一戳、离线缓冲、图片收发。

> 学习交流用途。密码散列为演示算法,不具备密码学强度;桥接版使用第三方协议
> 登录 QQ 有封号风险,请用小号测试,请勿用于真实环境。

## 功能特性

**通用**
- 账号注册 / 登录(记住账号、可选记住密码,保存在手机 RMS 记录存储)
- 好友体系:搜索用户、发送请求、接受 / 拒绝请求(请求离线可补发)
- 在线状态:在线 / 忙碌 / 离开,状态变化实时广播给好友
- 一对一聊天 + **离线消息**(对方不在线时服务端落盘,上线后自动补发)
- **QQ空间**:发布说说、好友动态流、点赞(持久化);**个人信息**:状态/好友数/注册时间/关系
- **头像与媒体**(桥接模式):真实 QQ 头像自动加载;**图片 / 表情包 / GIF 直接显示在气泡中**;
  语音/视频点按调起系统播放器;私服模式无头像来源,显示首字彩色头像
- **发送能力**(桥接模式):表情面板直发 QQ 原生小黄脸;「+」从手机相册选图发送(上限 900KB);
  **长按已显示的图片/视频可保存到手机存储**(JSR-75)
- **动态完全应用内**:私服与桥接模式都支持发布 / 浏览 / 点赞说说;桥接模式的说说保存在网关内存中,
  由同一网关下的用户共享(与真实 QQ 空间无关),**无需跳出应用**
- 触屏五标签主界面:消息 / 好友 / 动态 / 搜索 / 我的,底部导航常驻
- 心跳保活、断线重登、重复登录踢旧连接

**客户端(成熟自绘 UI)**
- 全屏 Canvas 自绘:渐变标题栏、圆角卡片按钮、状态圆点、未读红色角标
- 登录 / 注册 / 主界面(好友列表)/ 聊天(左右气泡 + 头像)/ 添加好友 / **个人资料 / QQ空间** 七个界面
- 聊天气泡换行排版、触屏拖动翻页、文本表情面板、未读消息角标
- 输入统一走系统输入框(点按输入框即弹出,无自绘虚拟键盘)
- 光标闪烁、焦点框导航(方向键 + 确定键 + 左右软键)

**服务端(私服版 v3,多用户并发 + 公开部署加固)**
- 多线程连接处理,数据落盘:`users.dat` / `friends.dat` / `pending.dat` / `offline/*.msg`
- **密码加盐迭代 SHA-256**(三端同算法)、登录失败锁定(账号+IP 双维度,5 次错锁 5 分钟)
- 连接限额(总量/单 IP)、消息行长上限、离线队列上限、MOTD 欢迎语、日志落盘
- 全部参数可通过 `server/config.properties` 配置
- 控制台命令:`list` / `users` / `stats` / `quit`

**桥接版(v2,多账号)**
- 每个手机账号绑定一个真实 QQ 号,各自独立 OneBot 连接与会话状态,互不干扰
- 配置只需按 `account.N` 递增,适合公开提供服务

## 目录结构

```
j2me/
├── README.md                本文件
├── docs/protocol.md         通讯协议规格(v1 私服版 + v2 桥接扩展)
├── server/                  Java SE 私服版服务端
│   ├── src/com/qq/server/   QQServer / ClientHandler / UserStore / Protocol / Hash
│   ├── build.bat            编译服务端
│   └── run.bat              启动服务端(默认端口 5933)
├── bridge/                  Java SE 桥接版网关(连接真实 QQ,多账号)
│   ├── src/com/qq/bridge/   QQBridge / OneBotClient(原生WS) / PhoneSession / AccountState / Json ...
│   ├── config.properties    网关配置(端口 + account.N 多账号)
│   ├── build.bat / run.bat  编译与启动(默认手机端口 5934)
│   └── README.md            NapCat / go-cqhttp 部署教程
├── client/                  J2ME 客户端(私服/桥接两版通用)
│   ├── src/com/qq/client/   MIDlet 入口、会话层、网络层、自绘 UI 框架与界面
│   ├── META-INF/MANIFEST.MF
│   ├── J2QQ.jad
│   ├── build.bat            用 Sun WTK 2.5.2 编译→预验证→打包 jar
│   └── check.bat            无 J2ME SDK 时的语法检查(使用 tools/stubs 桩库)
├── tools/stubs/             MIDP 桩库(仅用于 javac 语法检查,非运行环境)
└── test/                    自动化测试
    ├── BotTest.java + run-test.bat       私服版联调测试
    ├── run-all.bat                       一键:起私服→测试→停服
    └── MockOneBot.java + BridgeSelfTest.java + run-bridge-test.bat   桥接版自测(无需真实 QQ)
```

## 快速开始

### 1. 启动服务端

```bat
cd server
build.bat          rem 编译(需 JDK)
run.bat            rem 启动;端口/限额等见 config.properties
```

控制台出现 `J2QQ Server v3 已启动` 即成功。客户端登录时“服务器”填运行服务端机器的 IP
(本机测试填 `127.0.0.1`),端口默认 `5933`。

### 2. 运行客户端

需要 J2ME 运行环境,任选其一:

| 方式 | 说明 |
|---|---|
| **KEmulator**(推荐,PC) | 运行 `client\build.bat` 生成 `dist\J2QQ.jar`,在 KEmulator 中直接打开;开两个实例即可互聊 |
| **Sun WTK 2.5.2**(PC) | 用 WTK 打开 `client` 工程或直接加载 jar;也是编译打包工具 |
| **Android 手机** | 安装 J2ME Loader,打开 `dist\J2QQ.jar` |
| **老式 Java 手机** | 将 jar + jad 拷入手机安装(需支持 MIDP 2.0) |

没有 WTK 时,`client\build.bat` 会自动退化为语法检查(`check.bat`,用 `tools/stubs` 桩库),
语法通过后可在装有 WTK 的机器上打包。

### 3. 体验流程(开两个客户端)

1. A、B 分别注册账号(注册成功后返回登录);
2. 双方登录 → 主界面;
3. A:菜单 → 添加好友 → 输入 B 的账号 → 搜索 → 发送请求;
4. B:菜单 → 添加好友 → 待处理请求 → 接受;
5. 回到主界面,点 B → 聊天:左右气泡 + 表情面板;
6. 菜单 → 切换状态(在线/忙碌/离开),对方好友列表颜色实时变化;
7. B 退出后给 B 发消息,消息自动存为离线消息,B 再登录时补发。

### 4. 自动化联调测试(验证服务端)

一键跑完全部构建与测试(私服编译+联调、桥接编译+自测、客户端语法检查):

```bat
build-all.bat            rem 全量:5 步自动完成,需 JDK 8+
```

或分步执行:

```bat
cd server
run.bat                 rem 窗口 1:启动服务端
cd ..\test
run-test.bat            rem 窗口 2:跑完整协议测试(注册/登录/好友/聊天/离线/踢人)
rem 或一键完成(自动起停服务端):
run-all.bat
```

## 桥接版:连接真实 QQ(在服务器上部署)

在常开的服务器(Windows/Linux,Java 8+)上部署 NapCat + NTQQ(扫码登录真实 QQ 号),
再启动桥接网关,手机端即可与真实 QQ 好友/群互聊:

```bat
cd bridge
notepad config.properties   rem 配置 OneBot 地址/令牌、手机端账号密码、端口
build.bat && run.bat
```

详细部署步骤(NapCat / go-cqhttp 配置)、功能列表、自测方法与风险提示见
[bridge/README.md](bridge/README.md)。无需真实 QQ 的完整自测:

```bat
cd test
run-bridge-test.bat
```

手机端登录时:账号/密码填 `config.properties` 里对应 `account.N.name`/`account.N.pass`,
服务器填网关机器的 IP,端口填 `bridge.port`(默认 5934)。

## 公开部署(生产环境建议)

**私服版**(直接面向公网多用户):

```bat
cd server
notepad config.properties   rem 改端口/MOTD/限额/锁定参数
build.bat && run.bat
```

- 防火墙/安全组放行 `server.port`(TCP);
- Windows 后台常驻:用 [NSSM](https://nssm.cc) 把 `run.bat` 注册为服务;
  Linux:`nohup java -cp classes com.qq.server.QQServer config.properties &` 或写 systemd 单元;
- 首次公开前删除旧 `data/` 目录(旧版哈希格式账号会失效,需重新注册);
- 密码以加盐迭代 SHA-256 落盘,传输中仅哈希(不传明文);但仍建议在 Nginx/TCP 代理后
  部署并做好日常备份 `data/`。

**桥接版**(公开给多台手机接不同 QQ 号):`config.properties` 按 `account.N` 增删即可,
其余同私服版(放行 5934)。

> ⚠️ 合规提示:在中国大陆面向公众提供即时通讯服务需要 ICP 备案/许可并履行内容管理
> 义务;桥接版使用第三方协议登录 QQ 存在封号风险且可能违反腾讯服务条款,
> 公开发表请自行评估并遵守当地法律法规,建议仅小范围测试使用。

## 通讯协议

文本行协议,UTF-8,`|` 分隔字段,`\p`→`|`、`\n`→换行、`\\`→`\`。
完整命令表见 [docs/protocol.md](docs/protocol.md)。

## 技术要点

- **UI 架构**:唯一 `Canvas`(UIManager)管理界面栈与事件路由;`Screen` 基类 + `Widget`
  体系(Button / Field / CheckBox / Label / ListView);触屏与键盘双轨输入。
- **线程模型**:网络线程只解析协议行,通过 `Display.callSerially` 派发到 UI 线程更新状态;
  心跳线程每 30 秒 `PING`,写失败即判定断线。
- **兼容性**:代码为 CLDC 1.1 子集(无泛型 / 无增强 for / StringBuffer / Vector / Hashtable),
  兼容 MIDP 2.0 设备;中文界面与消息均按 UTF-8 传输。

## 已知限制

- 私服版:无群聊 / 文件传输 / 语音;好友上限未做,适合中小规模;
- 桥接版:不支持搜索/加好友、修改 QQ 状态(OneBot 限制);好友管理请在电脑端 QQ 操作;
- 密码哈希为加盐迭代 SHA-256(非 PBKDF2/bcrypt,强度一般);传输仅含哈希不含明文;
- 客户端消息历史**仅在内存**(断线重连保留、显式登出清空),未落盘到 RMS;
- 240×320 分辨率布局,其他分辨率自动拉伸但未单独适配。

## 近期修复(本轮)

| 问题 | 根因 | 修复 |
|---|---|---|
| 好友/群列表尾部丢失、长消息乱码 | `NetThread.readLine` 用固定 2048 字节缓冲,超出部分**静默丢弃**,还可能截断在 UTF-8 多字节中间 | 改为按需扩容(上限 256KB)+ 块读缓冲 |
| 昵称/群名含 `,` `;` 时好友列表错位 | `Protocol.esc` 只转义 `\|` 与换行,没转义 FL 的分隔符 | 新增 `escName`/`unescName`,网关与客户端成对使用 |
| "消息发不出去"却看不出来 | 发送后无条件本地回显,服务端失败只弹一句 SYS | 新增 `SENDFAIL\|localId\|原因`,气泡标红 + 点击重发;断线时把所有"发送中"标失败 |
| 扫完码登录成功,一点刷新又被踢 | 网关只要查不到 `selfId` 就重启容器,会杀掉已登录会话 | 只有"未绑定 + 未登录 + 等待扫码阶段"才重启 |
| 换个账号就没反应 | 手机重连后实例丢失,重新分配会绑到别人的实例 | 客户端 `QRPOLL\|<实例号>`,网关按序号锁定 |
| 目录重建后"会话不存在" | `rebuildChats` 清空后 title 重新生成,手机端窗口名对不上 | 重建时按 key 沿用旧 title |
| 容器重启被误判失败 | 关闭子进程管道导致 docker 收到 SIGPIPE,`waitFor` 返回 141 | 输出重定向到空设备,不再关闭管道 |
| `login rate limit` | 每次轮询新建 `NapCatApi`,反复走 `/api/auth/login` | 按 webui+token 缓存客户端 + 登录失败 60 秒冷却 |
| **私信丢消息(私服版)** | `LOGOUT` 只关 socket,注销在线表在读线程 finally 里异步做;对方读到 BYE 立刻发来的消息会命中死连接,既不送达也不存离线 | 拆出 `unregister()`,**在回 BYE 之前**就摘除在线表 |
| **断线重连必然失败一次(私服版)** | 重复登录时踢掉旧连接后,又给新连接回 `LOGIN_FAIL` 并 return(与协议"重复登录会踢掉旧连接"矛盾) | 踢掉旧连接后让新连接正常接管 |
| 交接时好友状态错乱 | 旧连接清理可能晚于新连接注册,仍照常广播"离线" | `userOffline` 改为返回是否真摘除,只有真摘除才广播 |
| **WS 永远起不来、扫码一直 QRWAIT** | `SetUinConfig` 只写 `napcat_<uin>.json`,而 OneBot11 适配层读 `onebot11_<uin>.json` → WS 配置写到了错误的文件 | 改用 `/api/OB11Config/GetConfig` + `SetConfig`(内部 `reloadNetwork()` 热重载),保留 `SetUinConfig` 做旧版兼容 |
| **已登录实例仍发二维码 → "二维码过期"** | 实例已登录 QQ 时仍返回那张早已过期的 png | 实例已登录就直接走免密(开 WS → 等 selfId → `QRDONE`),不再发二维码 |
| `instance.N.token=` 留空导致扫码卡死 | 配置留空时 `NapCatApi.usable()` 恒为 false | `readWebuiToken()`:配置留空时自动从容器 `webui.json` 读 token 并缓存 |

> **部署状态**:私服版(`server/`)的上述 3 处修复**已合入仓库但未部署** —— 生产环境跑的是桥接版。
> 私服版不在任何在跑的服务器上,改动不影响线上;以后要用直接 `server\build.bat` 即可。
