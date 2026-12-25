# CI / 签名工作流

`.github/workflows/` 下两个工作流，加上签名用的共用脚本。

| 文件 | 触发 | 作用 |
|---|---|---|
| [`build.yml`](../workflows/build.yml) | push / PR 到 `master`、手动 | `check.bat` → `build.bat` → 校验产物 → 签名 → 归档 |
| [`release.yml`](../workflows/release.yml) | 手动，指定已有 tag | 同上，并把 jar/jad 挂到 GitHub Release |
| [`app-sign-jad.ps1`](../scripts/app-sign-jad.ps1) | 被上面两个调用 | 往 JAD 里写 MIDP 签名属性 |

版本号只有一个来源：仓库根目录的 `VERSION`（见 AGENTS.md §2.7）。`build.bat` 会把它注入 jar manifest 与 jad，并用 `make-version.ps1 -Verify` 复查；`release.yml` 还会先确认 `inputs.tag` 等于 `v<VERSION>`，对不上直接失败——发 `v2.0.0` 就必须是 `VERSION=2.0.0`。

## 为什么跑在 `windows-latest`

`check.bat` / `build.bat` 是 Windows 批处理，且必须 CRLF + 纯 ASCII；`ClassFixer` / `ClassCheck` 用 `java.lang.classfile`，**JDK 24+** 才能编译。在 Windows runner 上直接跑原始脚本，CI 门禁与本地手动跑完全一致，不用把整条流水线用 shell 重写一遍。

JDK 固定 **25**（Adoptium Temurin，当前 LTS）。

## 产物校验

`build.bat` 之后会再独立验一遍 AGENTS.md §9.1 的两条验收判据，防止 `build.bat` 自身回归却静默出货：

- jar 里没有 `javax/microedition`
- jad 含全部六条 `MIDlet-Permissions`
- jad 的 `MIDlet-Jar-Size` 与 jar 实际大小一致

## 签名

### 需要配置的 Secrets

| Secret | 内容 |
|---|---|
| `J2QQ_SIGN_PFX_BASE64` | 代码签名 pfx 的 base64（`[Convert]::ToBase64String([IO.File]::ReadAllBytes('codesign.pfx'))`） |
| `J2QQ_SIGN_PFX_PASSWORD` | 该 pfx 的密码 |

没配 `J2QQ_SIGN_PFX_BASE64` 时 `build.yml` 的 `sign` 任务**跳过**而不是失败——fork 和 Dependabot 拿不到 secrets，不该因此让整个 run 红掉。`release.yml` 则强制要求，缺失直接失败。

### 两个必须记住的坑

**1. 别名不是 CN。** .NET 导出的 PKCS12 丢了 friendly name，`keytool` 看到的条目名是 `1` 之类。工作流是**用 `keytool -list` 动态解析**出 alias 的，不要写死。

**2. `-sigalg` 必须 SHA1withRSA，且要放开 JDK 限制。** 老 MIDP installer 只认 SHA-1，而 JDK 25 默认在 `jdk.jar.disabledAlgorithms` 里禁了它。

覆盖时用**单个 `=`**：

```pwsh
jarsigner "-J-Djava.security.properties=$props" ...
```

`--` 双等号（`==`）会**整体替换** `java.security` 文件，连 PKCS12 provider 注册一起丢掉，报 `unable to instantiate keystore class: PKCS12 not found`。

### 步骤顺序不能换

```
1. jarsigner 签 jar            → jar 字节变了
2. tools/make-jad.ps1 重建 jad → 让 MIDlet-Jar-Size 跟上新大小
3. app-sign-jad.ps1            → 追加签名属性
```

先签名再重建 jad 的顺序一颠倒，`MIDlet-Jar-Size` 就是旧值，真机下载时直接拒收。

### JAD 里写了什么

按 JSR 118 / Java ME JadTool 语义：

- `MIDlet-Certificate-1-n` —— 签名者证书链的 base64 DER，**叶子在前**。**根证书必须省略**（设备信任库本就该有它）。
- `MIDlet-Jar-RSA-SHA1` —— 对 **jar 文件原始字节**做 PKCS#1 v1.5 SHA-1 签名，再 base64。

## 已知限制

- **产物已 preverify。** `build.bat` 第 6 步用 ProGuard 6.2.2 `-microedition` 写入 CLDC 的 `StackMap`（`-libraryjars` 用 `J2QQ_RT8` 指向的 JDK 8 `rt.jar` + `bin\stubs`）；CI 在跑 `build.bat` 前先装一个 JDK 8 把 `jre/lib/rt.jar` 拷出来设成 `J2QQ_RT8`，再切回 25。**自签证书装不上真机**——签名能否换来权限提升取决于设备信任库里有没有你的 CA，自签链默认不在，需要先装根证书或走"允许安装未签名应用"。
- **自签证书装不上真机。** 签名能否换来权限提升取决于设备信任库里有没有你的 CA。自签链默认不在，需要先装根证书或走"允许安装未签名应用"。
- `release.yml` 只做 `workflow_dispatch`，不自动对 tag 推送触发——发布是人工决定。
