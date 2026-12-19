# CCMVPN Next

独立于旧 CCMVPN 工程的新 Android 客户端，包名 `com.ccm.vpn.next`。

## 连接档位

- **全局模式**：除 CCMVPN 本身的隧道连接外，接管 IPv4 流量；DNS 映射到 hev SOCKS5 tun2socks。
- **分应用代理**：仅给勾选应用安装默认路由；其它应用保持原网络。
- **仅端口**：在 `127.0.0.1:<本地端口>` 提供 SOCKS5，所有应用通过代理设置使用。该 SOCKS5 字节流透明转发到本机独立的 Cloudflare Access TCP 隧道端口，再由远端 microsocks 处理握手。

三档均连接配置的 Cloudflare Access hostname。当前上游以 TCP 字节流承载，因此不会宣称支持端到端原生 QUIC/UDP；tun2socks 使用 SOCKS5 UDP-over-TCP。实际吞吐由两端网络和 Cloudflare 隧道共同决定；界面速率来自 hev 的隧道字节计数，端口档来自 SOCKS 中继字节计数。

## 配置与构建

UI 默认 hostname 是旧服务入口，可改成自己的 Cloudflare Access hostname。Apps 档只能选择安装的 launcher 应用。APK 不包含 Tunnel 凭据。

GitHub Actions 会在隔离分支 `ccmvpn-next-ci` 上跑 JVM 协议测试及 Android SDK 构建，产物 `CCMVPN-Next-debug.apk` 单独保存为 Actions artifact。该分支的 workflow 文件独立于仓库 `main` 的旧 APK 工程。

## 限制

- 本机仅 SOCKS5 `CONNECT` 用于 TCP，尚未实现 SOCKS5 UDP ASSOCIATE。
- `cloudflared access tcp` 要求 Access 主机策略允许当前客户端身份。Android 版 cloudflared 使用自身支持的 Access 登录方式。
- Global 和 Apps 使用 hev SOCKS5 UDP-over-TCP 配置；外部 Access TCP 传输仍不能还原目标 UDP 报文，所以 TCP 网站可用性和具体 UDP App 行为需真机确认。
