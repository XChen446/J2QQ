# 内网穿透(让外网手机连到网关 5934)

手机端只连 **一个 TCP 端口(5934)**,所以穿透也只映射这一个。

| 方案 | 需要 | 稳定性 | 说明 |
|---|---|---|---|
| **frp + 公网 VPS** | 一台 1核1G 的 VPS | ★★★★★ | 推荐,端口固定 |
| natapp / 花生壳 / sakura frp | 注册账号 | ★★★☆ | 免 VPS,免费版端口会变 |
| 路由器端口映射 + 公网 IP | 运营商给公网 IP | ★★★★ | 家宽多为 NAT,常不可用 |

---

## 方案一:frp(推荐)

### 1. VPS 上部署 frps

```bash
# VPS(Ubuntu)
wget https://github.com/fatedier/frp/releases/download/v0.58.1/frp_0.58.1_linux_amd64.tar.gz
tar xzf frp_0.58.1_linux_amd64.tar.gz && cd frp_0.58.1_linux_amd64
```

`frps.toml`:

```toml
bindPort = 7000
auth.method = "token"
auth.token = "换成一段随机字符串"
```

systemd:

```bash
sudo mv frps /usr/local/bin/
sudo tee /etc/systemd/system/frps.service >/dev/null <<'EOF'
[Unit]
Description=frps
After=network.target
[Service]
ExecStart=/usr/local/bin/frps -c /etc/frp/frps.toml
Restart=always
[Install]
WantedBy=multi-user.target
EOF
sudo mkdir -p /etc/frp && sudo cp frps.toml /etc/frp/
sudo systemctl enable --now frps
sudo ufw allow 7000/tcp && sudo ufw allow 15934/tcp
```

### 2. j2qq 虚拟机(或跑网关的机器)上部署 frpc

```bash
# 下载同版本 frp
wget https://github.com/fatedier/frp/releases/download/v0.58.1/frp_0.58.1_linux_amd64.tar.gz
tar xzf frp_0.58.1_linux_amd64.tar.gz && cd frp_0.58.1_linux_amd64
```

`frpc.toml`:

```toml
serverAddr = "VPS的IP"
serverPort = 7000
auth.method = "token"
auth.token = "与 frps 相同的字符串"

[[proxies]]
name = "j2qq-gateway"
type = "tcp"
localIP = "127.0.0.1"
localPort = 5934
remotePort = 15934
```

```bash
sudo mv frpc /usr/local/bin/
sudo tee /etc/systemd/system/frpc.service >/dev/null <<'EOF'
[Unit]
Description=frpc
After=network.target
[Service]
ExecStart=/usr/local/bin/frpc -c /etc/frp/frpc.toml
Restart=always
[Install]
WantedBy=multi-user.target
EOF
sudo mkdir -p /etc/frp && sudo cp frpc.toml /etc/frp/
sudo systemctl enable --now frpc
sudo systemctl status frpc --no-pager | head -5
```

### 3. 手机/客户端配置

```powershell
# client\server.txt
"VPS的IP:15934"
```

```powershell
.\build-device.bat
```

或手机登录页直接填:服务器 `VPS的IP`、端口 `15934`。

验证(Windows 本机就能测):

```powershell
Test-NetConnection VPS的IP -Port 15934
```

---

## 方案二:natapp / 花生壳(免 VPS)

以 natapp 为例:

1. 注册 → 购买/领取免费隧道,类型选 **TCP**,本地端口 `5934`;
2. 拿到 **authtoken**,在网关所在机器运行:

```bash
# Linux
./natapp -authtoken=你的token
# 输出形如: Tunnel established: tcp://xxx.natapp.cc:45678
```

3. 客户端填 `xxx.natapp.cc:45678`。

> 免费版缺点:**每次重启域名/端口会变**,客户端要重新打包;花生壳的 TCP 映射较贵但更稳。

---

## 注意事项

| 项 | 说明 |
|---|---|
| 只映射 5934 | WebUI(6099)千万别暴露公网 |
| 带宽 | 消息文本很小,图片由手机直连腾讯图床,不占穿透带宽 |
| 断线重连 | frpc 会自动重连;客户端有看门狗,断开后手动重连 |
| 并发 | 单端口可支撑所有手机(网关内部路由到各自实例) |
| 安全 | 建议设置 `provision.code`;token 是随机的,难以爆破 |
