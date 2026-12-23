# 家用主机定时备份

`authbox_backup.py` 运行在家里的 Linux 主机上，每 10 分钟主动通过 HTTPS 检查云端备份清单，只下载本机没有的版本。只用 Python 3 标准库，不需要公网入站端口。

## 凭据

在手机「账号与设备 → NAS 自动备份」生成备份凭据（`ab1b.` 开头）。凭据由手机生成，服务端只保存哈希；它只能读取本账号的备份清单和加密快照，不能登录、修改数据或解密内容。丢失或怀疑泄露时在同一页面撤销后重新生成。

## 安装

```text
mkdir -p ~/apps/authbox-backup ~/.config/systemd/user
cp authbox_backup.py ~/apps/authbox-backup/
cp authbox-backup.service authbox-backup.timer ~/.config/systemd/user/
python3 ~/apps/authbox-backup/authbox_backup.py setup
python3 ~/apps/authbox-backup/authbox_backup.py run
systemctl --user daemon-reload
systemctl --user enable --now authbox-backup.timer
```

`setup` 依次询问服务地址、备份凭据（输入不回显）和保存目录，写入权限为 600 的 `~/.config/authbox-backup/config.json`。用户级定时器在未登录时运行需要 `loginctl enable-linger`。

## 行为

- 每个版本保存为独立文件 `authbox-<保险库 ID>-r<版本>.authbox-backup`，可直接在手机「从备份文件恢复」导入，用主密码或紧急恢复码解密。
- 下载后核对长度、SHA-256、保险库 ID、版本号和清单摘要，通过后才原子改名落盘；失败不影响已有文件。
- 首次成功后记住保险库 ID，之后云端返回别的保险库时拒绝下载。
- 保留最近 100 个版本、30 天内每天最新一个、12 个月内每月最新一个；只在有新版本落盘后清理，云端删除不会删除本机历史。
- 同一时间只运行一个任务；失败后按 10 分钟起逐次加倍、最长 6 小时退避，`run --force` 可立即重试。
- `status` 输出最近成功时间、云端和本机版本、保留数量及最近错误，同样内容在保存目录的 `status.json`。

这些文件是密文，主机不持有主密码，不能代替定期的恢复演练。

`npm run test:nas` 运行单元测试。
