# AuthBox

AuthBox 是自建的两步验证码（TOTP）工具：验证密钥在自己的设备上加密，云端只保存密文。

| 组成 | 作用 |
| --- | --- |
| Android 应用 | 添加、编辑、整理账号，查看验证码，导出备份 |
| Chrome 扩展 | 只读查看、搜索、复制验证码，右键填入网页 |
| 同步服务 | 运行在 Cloudflare Workers 免费套餐上，保存和分发密文 |
| 家用主机备份 | 定时把加密备份拉到自己的机器上，带一个局域网管理页面 |

登录用 Google 账号，另设一个**主密码**加密保险库。服务端和 Google 都拿不到主密码，也解不开数据。

只想在浏览器里用验证码的话，可以只装**独立版扩展**：不登录、不联网、不需要部署服务，直接导入 Google 身份验证器导出的二维码，见[扩展说明](apps/chrome/README.md#独立版)。

## 下载

打包好的安装包在 [Releases](https://github.com/chinkeikin/authbox/releases) 页面：

| 文件 | 内容 |
| --- | --- |
| `authbox-chrome-standalone.zip` | 独立版扩展，单独使用，不需要其他任何东西 |
| `authbox-chrome.zip` | 服务版扩展，配合同步服务和手机应用 |
| `authbox-android.apk` | 手机应用，配合同步服务 |

服务版扩展和手机应用的安装包里不带服务地址，首次打开时填写你自己部署的地址。两个扩展互相独立，可以同时安装，数据不互通。

## 安装顺序

按下面的顺序做，每一步的详细说明在对应目录里。

1. [部署同步服务](services/api/README.md)：准备域名、Cloudflare 和 Google 登录，点按钮或用命令部署一次。
2. [安装手机应用](apps/android/README.md)：下载或自行构建，填写服务地址，首次登录时设置主密码，保存紧急恢复码。
3. [安装 Chrome 扩展](apps/chrome/README.md)：下载或自行构建，在浏览器里加载并填写服务地址。
4. [设置家用主机备份](tools/nas/README.md)：可选，但建议做，这是手机丢失后的退路。

[![Deploy to Cloudflare](https://deploy.workers.cloudflare.com/button)](https://deploy.workers.cloudflare.com/?url=https://github.com/chinkeikin/authbox)

自行构建需要 Node.js 24.13 或更新版本；构建手机应用另需 JDK 17 和 Android SDK 35。在仓库根目录执行一次：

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

## 发布安装包

推送 `v` 开头的标签（例如 `v1.0.0`）后，GitHub Actions 会打包手机应用和扩展并创建 Release；也可以在 Actions 页面手动运行，只生成可下载的构建产物。使用前在仓库的 Settings → Secrets and variables → Actions 里添加四个 Secret：

| Secret | 内容 |
| --- | --- |
| `ANDROID_KEYSTORE_BASE64` | 签名密钥库文件的 Base64 文本 |
| `ANDROID_KEYSTORE_PASSWORD` | 密钥库口令 |
| `ANDROID_KEY_ALIAS` | 密钥别名 |
| `ANDROID_KEY_PASSWORD` | 密钥口令 |

在 PowerShell 里把密钥库转成 Base64 并复制到剪贴板：

```powershell
[Convert]::ToBase64String([IO.File]::ReadAllBytes("<密钥库文件路径>")) | Set-Clipboard
```

复刻本仓库的人需要使用自己的签名密钥；签名不同的安装包不能互相覆盖升级。

## 许可证

GNU Affero General Public License version 3（`AGPL-3.0-only`），完整条款见 [LICENSE](LICENSE)，第三方组件声明见 [THIRD-PARTY-NOTICES.txt](THIRD-PARTY-NOTICES.txt)。
