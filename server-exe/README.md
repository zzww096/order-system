# 订单系统后端（电脑 EXE / Linux 单文件）

Go 单文件后端，内嵌 tsnet 节点（无需安装 Tailscale 客户端），骑手端 App 通过
tsnet 直连为主、Cloudflare Tunnel 为最后兜底。双后端主备：电脑 EXE 做主、
手机后端做备。

## 快速开始

1. 复制 `config.example.yaml` 为 `config.yaml`，改 `api_key`，填 `tsnet_auth_key`
   （Tailscale 后台 Settings → Keys 生成：服务器用 Reusable、非 Ephemeral；
   后台关闭节点 Key 过期）。
2. 运行程序，浏览器打开 http://127.0.0.1:8080 打开管理控制台
   （顶部填 API Key；⚙ 设置页可改配置，保存后重启生效主机名/端口/AuthKey）。
3. 骑手端服务器地址填 `order-server-pc:8080`，请求头带 `X-Api-Key`。

## Windows 安装

- 把 `order-server.exe` 与 `config.yaml` 放同一目录（如 `C:\order-server\`），双击运行。
- 开机自启：Win+R 输入 `shell:startup`，把 exe 快捷方式放进去；
  或用任务计划程序建“登录时启动”任务（勾选最高权限、失败重启）。
- 防火墙：首次运行允许专用网络；只需本机控制台时可不开放入站
  （tsnet/Cloudflare 都是向外连接）。电源设置关闭自动休眠。
- Cloudflare 备用：把官方 `cloudflared.exe` 放同目录并在 config 填 token。

## Linux 部署（systemd）

```bash
sudo useradd -r -s /usr/sbin/nologin orderserver
sudo mkdir -p /opt/order-server && sudo cp order-server-linux-amd64 /opt/order-server/order-server
sudo cp config.yaml /opt/order-server/ && sudo chown -R orderserver /opt/order-server
```

`/etc/systemd/system/order-server.service`：

```ini
[Unit]
Description=Order System Backend
After=network-online.target
[Service]
User=orderserver
WorkingDirectory=/opt/order-server
ExecStart=/opt/order-server/order-server /opt/order-server/config.yaml
Restart=always
RestartSec=3
[Install]
WantedBy=multi-user.target
```

```bash
sudo systemctl daemon-reload && sudo systemctl enable --now order-server
sudo systemctl status order-server && journalctl -u order-server -f
```

ARM 设备（树莓派等）用 `order-server-linux-arm64`，步骤相同。

## 连接策略（实测延迟）

| 通道 | 延迟 | 策略 |
|---|---|---|
| tsnet 直连 | 10–30ms | 主通道 |
| tsnet DERP 海外中继（打洞失败） | 150–300ms | 继续用，不切换 |
| Cloudflare Tunnel | 约 500ms | 最后兜底 |

阈值默认 600ms：tsnet 断开或延迟持续超阈值才切 Cloudflare，恢复自动切回
（切换逻辑在骑手端执行，后端下发 strategy/threshold）。

## 双后端主备

- 主：电脑 EXE，`role: primary`，`hostname: order-server-pc`
- 备：手机后端，`role: standby`，`hostname: order-server-phone`，
  备机拒绝写订单（503）防脑裂，靠 `GET /api/sync/changes?since=<seq>`
  拉取增量变更日志同步。
- 主失联时在备机控制台点“提升为主后端”（或 POST /api/promote），
  骑手端地址列表放两个后端自动探活切换。主恢复后先同步再切回 primary，
  同一时间只能有一个 primary。

## API 摘要（除 /api/health 外均需 X-Api-Key）

- `GET /api/health` 健康检查
- `POST /api/orders/simulate` 模拟下单；`GET /api/orders?status=pending` 订单列表
- `POST /api/orders/action` {order_id, action: grab|pickup|deliver|release|exception|cancel, rider_id}
  状态机校验，重复抢单/跳状态返回 409
- `POST /api/riders/register` 注册（待审核）；`POST /api/riders/login` 登录拿 token
- `GET /api/riders`；`POST /api/riders/review` 审核/禁用
- `POST /api/location` {rider_id, order_id, lat, lng, speed_kmh} 返回距商家/顾客距离与 ETA
- `GET /api/stats` 统计（含定位超时骑手数）
- `GET/POST /api/config` 配置读写（密钥脱敏）；`POST /api/promote` 提升为主
- `GET /api/sync/changes?since=` 主备增量同步

## 已知限制

- 数据存本地 JSON 文件，适合中小规模；大并发建议换 SQLite/Postgres。
- 离线 AI 模型未包含在此 EXE 内（手机版/空间版演示），电脑版可后续接入本地模型服务。
- tsnet 免费版 100 台设备上限；骑手节点建议 Ephemeral，超规模自建 Headscale。
