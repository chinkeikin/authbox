# AuthBox

AuthBox 是自建的两步验证码（TOTP）工具：验证密钥在自己的设备上加密，云端只保存密文。

| 组成 | 作用 |
| --- | --- |
| Android 应用 | 添加、编辑、整理账号，查看验证码，导出备份 |
| Chrome 扩展 | 只读查看、搜索、复制验证码，右键填入网页 |
| 同步服务 | 运行在 Cloudflare Workers 免费套餐上，保存和分发密文 |
| 家用主机备份 | 定时把加密备份拉到自己的机器上，带一个局域网管理页面 |

登录用 Google 账号，另设一个**主密码**加密保险库。服务端和 Google 都拿不到主密码，也解不开数据。

## 安装顺序

按下面的顺序做，每一步的详细说明在对应目录里。

1. [部署同步服务](services/api/README.md)：准备域名、Cloudflare 和 Google 登录，部署一次。
2. [安装手机应用](apps/android/README.md)：构建并安装，首次登录时设置主密码，保存紧急恢复码。
3. [安装 Chrome 扩展](apps/chrome/README.md)：按自己的域名构建，在浏览器里加载。
4. [设置家用主机备份](tools/nas/README.md)：可选，但建议做，这是手机丢失后的退路。

准备环境：Node.js 24.13 或更新版本；构建手机应用另需 JDK 17 和 Android SDK 35。在仓库根目录执行一次：

```text
npm ci
```

## 必须保管好的三样东西

- **主密码**：每台新设备第一次使用时输入。忘了它，只能靠紧急恢复码。
- **紧急恢复码**：`ABR1-` 开头的一长串，首次设置主密码时只显示一次。请保存在手机以外的地方。
- **加密备份文件**：家用主机上的 `.authbox-backup` 文件，或从手机手动导出的同类文件。

备份文件加上主密码或紧急恢复码中的任意一个，就能在一台全新的手机上恢复全部账号，不需要联网，也不需要 Google。三样东西不要只放在同一台手机里。

## 手机丢了怎么办

- **Google 账号还能登录**：在新手机安装应用，用 Google 登录，输入主密码，数据自动同步回来。然后在「账号与设备」里撤销旧手机。
- **Google 登不上或服务不可用**：在新手机安装应用，首页点「从备份文件恢复」，选择备份文件，输入主密码或紧急恢复码。详见[手机应用说明](apps/android/README.md#从备份文件恢复)。

恢复后如果网站不接受验证码，先检查手机的系统时间是否准确。

## 目录

| 路径 | 内容 |
| --- | --- |
| `apps/android/` | 手机应用 |
| `apps/chrome/` | Chrome 扩展 |
| `services/api/` | 同步服务 |
| `tools/nas/` | 家用主机备份程序和管理页面 |
| `packages/protocol/` | 各端共用的加密、备份格式和验证码算法 |
| `tools/` | 构建、部署和测试脚本 |

修改代码后在根目录运行 `npm test`（服务端、协议和扩展）与 `npm run test:nas`（备份程序）。

## 许可证

GNU Affero General Public License version 3（`AGPL-3.0-only`），完整条款见 [LICENSE](LICENSE)，第三方组件声明见 [THIRD-PARTY-NOTICES.txt](THIRD-PARTY-NOTICES.txt)。
