# 部署同步服务

同步服务运行在 Cloudflare Workers 免费套餐上，数据存放在 SQLite Durable Object 里。它负责 Google 登录、设备和会话管理，以及保存各设备上传的密文；它没有主密码，无法解密任何账号。

## 需要准备

- 一个托管在 Cloudflare 的域名，以及打算使用的子域名，例如 `authbox.example.com`。
- Cloudflare 账户 ID，和一个专用的 API 令牌（需要能部署 Workers 并为该域名添加自定义域名）。
- 一个 Google Cloud 项目里的 OAuth 客户端。

保持 Workers 免费套餐即可，不需要开通付费套餐、D1 或 R2。

## 配置 Google 登录

1. 在 Google Cloud Console 创建 OAuth 客户端，类型选「Web 应用」。
2. 「已获授权的重定向 URI」填 `https://<你的域名>/v1/auth/google/callback`。
3. 如果同意屏幕处于「测试」状态，把要使用的 Google 账号加到测试用户里。
4. 记下客户端 ID 和客户端密钥。

## 填写本机配置

在仓库根目录复制两个示例文件并填写。这两个文件已被 Git 忽略，不要提交。

```text
cp .env.cloudflare.example .env.cloudflare
cp .env.google.example .env.google
```

`.env.cloudflare`：

```text
CLOUDFLARE_ACCOUNT_ID=<账户 ID>
CLOUDFLARE_API_TOKEN=<API 令牌>
```

`.env.google`：

```text
GOOGLE_OAUTH_CLIENT_ID=<客户端 ID>
GOOGLE_OAUTH_CLIENT_SECRET=<客户端密钥>
GOOGLE_REGISTRATION_EMAILS=["you@gmail.com"]
```

`GOOGLE_REGISTRATION_EMAILS` 是允许创建账号的 Google 邮箱白名单，JSON 数组，全部小写，最多 16 个。不在名单里的 Google 账号无法注册。

## 一键部署

准备好 Google 登录的客户端后，点下面的按钮，Cloudflare 会把仓库复制到你的 GitHub 账号并创建 Worker：

[![Deploy to Cloudflare](https://deploy.workers.cloudflare.com/button)](https://deploy.workers.cloudflare.com/?url=https://github.com/chinkeikin/authbox)

1. 在部署页面填写 `API_ORIGIN`（你的服务地址）、`GOOGLE_OAUTH_CLIENT_ID`、`GOOGLE_OAUTH_CLIENT_SECRET` 和 `GOOGLE_REGISTRATION_EMAILS`，其余保持默认。
2. 部署完成后，在 Cloudflare 控制台打开这个 Worker 的 Settings → Domains & Routes，添加与 `API_ORIGIN` 相同的自定义域名。服务不使用 `workers.dev` 地址。
3. 如果部署页面没有让你填写这些值，在 Worker 的 Settings → Variables and Secrets 里补上，然后重新部署。
4. 访问 `https://<你的域名>/health`，返回正常即可。

之后往自己复制出来的仓库推送代码，Cloudflare 会自动重新部署。

## 命令行部署

不想用按钮，或需要脚本自动绑定域名并检查结果时，按前面的「填写本机配置」准备好两个文件，先试运行，只打包和检查，不上线：

```text
npm run deploy:api -- --host=authbox.example.com --dry-run
```

确认无误后正式部署：

```text
npm run deploy:api -- --host=authbox.example.com
```

脚本会构建并检查正式包、绑定自定义域名、写入 Google 密钥和邮箱白名单，最后访问 `/health` 和 Google 状态接口确认服务可用。成功时输出一行 `{"deployed":true,...}`。

Chrome 扩展的来源由脚本自动加入允许名单，不需要手动配置。修改白名单邮箱或更新代码后，重新执行同一条部署命令即可。

## 配置项

部署脚本会自动生成下列配置，一般不需要手动修改。

| 配置 | 说明 |
| --- | --- |
| `API_ORIGIN` | 服务的 HTTPS 地址，必须与绑定的域名一致 |
| `CLIENT_ORIGINS` | 允许访问的浏览器来源，脚本写入 Chrome 扩展的来源；手机应用不受此限制 |
| `GOOGLE_OAUTH_CLIENT_ID` | Google 客户端 ID |
| `GOOGLE_OAUTH_CLIENT_SECRET` | Google 客户端密钥，以密文保存 |
| `GOOGLE_REGISTRATION_EMAILS` | 注册邮箱白名单，以密文保存 |

## 容量和限制

- 每个安装最多 16 个账号；每个账号最多 20 台有效设备。
- 单个保险库在线同步上限 1 MiB。
- 历史版本保留 30 天，可在手机的「冲突与历史」里恢复。
- 登录会话闲置 30 天或满 90 天后需要重新登录，已下载到设备上的数据不受影响。

## 常见问题

- **Google 登录后提示账号不在名单内**：把邮箱加进 `GOOGLE_REGISTRATION_EMAILS`，重新部署。
- **Google 提示 redirect_uri 不匹配**：检查 Google 后台登记的重定向地址与域名是否完全一致。
- **刚部署完扩展访问返回 403**：新版本生效需要几秒，稍后重试。
