# 订单系统（外卖骑手版）

前后端分离的外卖订单系统：前端是外卖员（骑手）App，后端是服务器。

## 架构

- **骑手端 APK**（`client-app/`，Kotlin + Compose）：注册登录、抢单大厅、取餐/配送、定位上报、收入统计。
- **后端**（`server-exe/`，Go 单文件）：订单/骑手/商家数据、派单、定位距离与 ETA、内嵌 Web 管理控制台（含设置页）、离线 AI 规划、主备同步接口。
  - Windows：`order-server.exe` 单文件运行
  - Linux：`order-server-linux-amd64` / `arm64`，systemd 部署
  - 手机后端 APK 为备机形态（规划中）

## 连接策略（tsnet 为主、Cloudflare 兜底）

骑手端与后端各为 tailnet 节点，tsnet 嵌入式直连为主通道：

| 通道 | 延迟（实测） | 策略 |
| --- | --- | --- |
| tsnet 直连 | 10–30ms | 最优 |
| tsnet DERP 海外中继（打洞失败） | 150–300ms | 继续使用，不切换 |
| Cloudflare Tunnel | 约 500ms | 最后兜底 |

仅当 tsnet 完全断开或延迟超过 600ms 时才切换 Cloudflare，恢复后自动切回。

## 双后端主备

电脑 EXE 做主后端、手机做备后端，同一时间只有一个接单，另一台增量同步待命；主失联后备机提升为主（防脑裂：备机拒绝写订单）。

## 快速开始

见 `server-exe/README.md` 与 `docs/` 下的后端配置说明、Linux 部署说明。

## 构建

GitHub Actions 自动构建 Windows EXE 与 Linux 二进制（见 `.github/workflows/build.yml`），本地构建：

```bash
cd server-exe
GOOS=windows GOARCH=amd64 go build -o order-server.exe .
GOOS=linux GOARCH=amd64 go build -o order-server-linux-amd64 .
```
