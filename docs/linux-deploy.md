# Linux 后端部署说明（摘要）

完整版见随附 PDF《Linux后端部署说明》。

- Linux 推荐做主后端：单文件二进制，专用用户运行，目录 `/opt`、`/etc`、`/var/lib`。
- `config.yaml` 配置 tsnet AuthKey、Cloudflare 备用、600ms 切换阈值、离线 AI、双后端同步。
- systemd 服务单元：开机自启、崩溃重启、安全加固、防休眠、防火墙。
- 双后端主备与数据同步、备份恢复与升级回滚、上线检查清单与故障排查见 PDF。
