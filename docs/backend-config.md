# 后端配置说明（摘要）

完整版见随附 PDF《后端配置说明》。

## 双后端主备

电脑 EXE 做主、手机后端做备，同一时间只有一个接单，另一台同步数据待命；双活双写会造成订单冲突，不建议。

## 单后端配置三步

1. Tailscale 生成两把 AuthKey：服务器用 Reusable + 非 Ephemeral；骑手用 Reusable + Ephemeral。
2. 后端设置页：主机名 `order-server-pc`（电脑）/ `order-server-phone`（手机）、端口 8080、角色 primary/standby、切换阈值 600ms。
3. 骑手端填主备双地址：`order-server-pc:8080` 与备用地址，Cloudflare 地址作最后兜底。

## 切换策略（按实测延迟）

- tsnet 直连 10–30ms：最优
- DERP 中继 150–300ms：继续使用，不切换
- 断开或 >600ms：切 Cloudflare（约 500ms）兜底，恢复后切回
