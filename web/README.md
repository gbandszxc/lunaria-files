# Lunaria 在线弹幕后台

Go `net/http` 负责 GitHub 设备授权和弹弹play 转发。SQLite 保存设备授权、会话摘要和配额，运行一个服务进程即可。设备授权、会话领取及配额扣减使用短事务，外部 HTTP 请求在事务之外。

## 构建与验证

在 `web/` 运行 `go test ./...` 和 `go vet ./...`。历史故障的回归验证覆盖 CDN 正文超时、单次重试、限流和 CDN 跳转的凭据隔离。

在 Windows PowerShell 中为公网机打包，产物位于仓库的 `tmp/` 目录。

```powershell
$env:GOOS = 'linux'
$env:GOARCH = 'amd64'
$env:CGO_ENABLED = '0'
go build -trimpath -o ../tmp/lunaria-web .
```

## 配置与部署

1. 创建系统账号和组 `lunaria-web`。将产物安装为 `/opt/lunaria-web/lunaria-web`，将 `/opt/lunaria-web/data/` 交给服务账号写入，保留该目录以便升级时复用 SQLite。
2. 在公网机创建 root 专用的 `/opt/lunaria-web/service.env`，文件权限为 `0600`。通过真实环境值配置 `DANDAN_APP_ID`、`DANDAN_APP_SECRET` 和 `GITHUB_CLIENT_ID`，GitHub OAuth 应用需启用设备流。可选 `LUNARIA_PORT` 默认为 `19090`，`LUNARIA_DB_PATH` 由 systemd 单元指定。
3. 安装 `deploy/lunaria-web.service` 到 `/etc/systemd/system/`，重载 systemd 并启用服务。它只监听 `127.0.0.1`。
4. 在 Nginx 的 `http` 范围加载 `deploy/lunaria-web-log.conf`，启用专用域名的站点配置，并使用该域名的受信 TLS 证书。首签时可先启用站点配置里的 HTTP 块，使用 `/var/www/certbot` 完成 ACME 验证，再启用 HTTPS 块。执行 `nginx -t` 后重载。

公网的 `/healthz` 返回 HTTP 204 时表示服务可访问并能打开 SQLite。`/api/lunaria/danmaku` 下的弹幕接口使用 GitHub 会话。应用日志区分弹弹官方 API、CDN 与 GitHub 的状态、失败类型和耗时。

会话签发后有效 90 天，联网弹幕请求验证会话时，剩余有效期不超过 89 天便续期至请求后 90 天。升级服务或迁移主机时沿用现有 SQLite 数据库，仍有效的旧会话可以直接续期。已过期或已退出的会话需要重新授权。

弹弹 API 与 CDN 共享 17 秒总预算，涵盖建连、跳转、读取正文和重试。GET 的瞬时失败只有在预算充足时重试一次，`429` 按 `Retry-After` 返回给客户端。GitHub 授权请求使用独立 12 秒预算。
