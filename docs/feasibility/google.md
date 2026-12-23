# Google 身份令牌可行性验证结果

2026年10月16日，使用 jose 6.2.12 和内存生成的合成 RSA 密钥，在 Node WebCrypto 及本地 workerd 各执行 22 类接受或拒绝检查，全部符合预期。

检查覆盖签名、两种允许的 issuer、显式 audience、过期与未来签发、登录令牌时效、nonce、subject、必需时间字段、多个 audience 的 azp、可信签名密钥变化、未知 kid、伪造签名、篡改 payload、无签名和对称算法混淆。令牌自带的密钥 URL 不参与公钥选择。

身份返回值仅包含规范化 issuer 和 subject。同一邮箱且不同 subject 的两份合成令牌返回不同身份，不以邮箱自动合并账号。探针未实现平台账号绑定或会话签发。

默认远程公钥端点固定为 Google 的 HTTPS JWKS，测试注入本地可信公钥集以验证运行兼容性。测试的密钥变化仅验证两个已知公钥，不代表实际远程 JWKS 下载、缓存、轮换刷新或网络失败处理已经通过。

本次没有使用真实 Google 用户令牌，也没有完成浏览器授权回调。真实 OAuth 客户端、回调地址、一次性 nonce 消费、账号绑定与解绑属于后续集成条件。当前不能把该项描述为“Google 快捷登录已可用”。

复现命令为 `npm run verify:google`；报告位于 `.cache/feasibility/google/report.json`，不保存测试私钥或令牌。依据：[Google 令牌验证](https://developers.google.com/identity/gsi/web/guides/verify-google-id-token)、[jose 验证接口](https://github.com/panva/jose/blob/main/docs/jwt/verify/functions/jwtVerify.md)。

## 服务端授权模块，2026-12-02

验证器迁入 `services/api/src/google.mjs`。服务端以固定 Google 端点发起授权码流程，使用独立随机 state、nonce 和 S256 PKCE。Client Secret 只用于服务端交换授权码。身份主键使用规范化的 issuer 和 subject，已验证的邮箱只供展示。

Node WebCrypto 和本地 workerd 各通过 24 项令牌校验。Node 中用合成传输验证授权地址、PKCE、授权码交换、nonce 对应关系和 Google 错误响应。真实登录还需要平台路由、一次性授权事务、账户与设备权限联动以及 Google 授权验证。[Google OpenID Connect](https://developers.google.com/identity/openid-connect/openid-connect)

联调时在 Google Auth Platform 创建 Web application 类型的 OAuth 客户端。个人 Google 账号使用 External / Testing。将测试环境的 HTTPS 回调地址加入 Authorized redirect URIs，将 Client ID 和 Client Secret 写入本机忽略的 `.env.google`，以 `.env.google.example` 为模板。测试环境拟使用 `https://authbox-google-check.cjxin.com/v1/auth/google/callback`。正式环境单独配置。[Google OAuth 应用状态](https://developers.google.com/identity/protocols/oauth2/production-readiness/overview)

服务端路由接入后，使用实际本地 workerd 和 SQLite DO，替换 Google HTTPS 响应为测试签名令牌。`npm run test:api:google` 通过 58 项请求检查，覆盖授权事务与浏览器对应、拒绝重用、绑定隔离、邮箱相同但 Google 身份不同、只读权限、解绑撤销刷新后的会话、独立密码会话保留。真实 Google 授权和真机及浏览器入口另行验证。[Google 同步服务协议](../sync-api-v1.md)

接入客户端后，Chrome 158 通过回环 HTTPS 的跨站授权、回调 Cookie、重新打开扩展、领取只读会话及另输密码解锁。授权方使用合成令牌。Android Google 入口已通过开发包、测试包编译和 Lint。新增已有 Android 设备签名重新登录与解绑自身 Google 会话的服务端检查后，本地用例为 66 项。新版 APK 的 OnePlus 安装及真实 Google 账号授权仍待实测。[第一版剩余工作](../remaining-work.md)

## 服务端真实授权，2026-12-22

`npm run verify:api:google:cloud` 在 Workers Free 上部署正式打包入口和临时 SQLite DO，绑定测试域名，使用 External / Testing 的真实 OAuth 客户端和测试用户完成两次浏览器授权，4 组检查全部通过。

检查覆盖真实同意页与 HTTPS 回调、带 PKCE 的授权码交换、远程 JWKS 验签、管理设备绑定且授权不可重用、Google 登录只签发只读会话并拒绝保险库写入与绑定管理、解绑后撤销 Google 会话及其刷新令牌、独立密码会话保留。测试前后 Workers 付费订阅均为 0，临时 Worker、SQLite 命名空间和域名绑定已核对删除。

该模式不带测试闸门，存活期间公网可达，注册仍需随机邀请码，结束即销毁；中断后用 `npm run verify:api:google:cloud -- --cleanup` 重试清理。授权由 Node 发起、系统浏览器完成，未经过 Chrome 扩展和 Android 界面，两端的真实授权仍待实测。报告位于忽略的 `.cache/api/cloud/google-service-report.json`，不保存邮箱、令牌或密钥。

## Android 真机真实授权，2026-12-22

`npm run verify:api:google:cloud -- --hold` 部署同一正式入口并保持运行，结束后用 `--cleanup` 销毁。OnePlus PLK110 安装 `bfde0d0` 的开发包，通过 ADB 读取界面树逐步操作，Google 密码由用户本人在手机浏览器输入。

通过的步骤：填写服务地址后出现 Google 登录入口；邀请码注册并保存恢复材料；离线解锁；手动添加合成账号，验证码与独立计算一致；云端版本由 1 变为 2；浏览器授权后核对邮箱并绑定；重新登录时用 Google 完成已有管理设备登录，仍需保险库密码解锁；解绑后提示已撤销 Google 登录会话。云端资源、手机上的测试恢复材料和本机测试凭据已清理。

授权完成页原为纯文本，手机浏览器按桌面宽度排版导致字很小，已改为带 viewport 的 HTML。当时记录的“点输入框标签不聚焦”经核查是测试工具按文字找控件时误匹配了同屏说明文字，输入框本身正常，无需修改；“键盘遮挡下方按钮”因应用防截屏未能确证。Chrome 扩展的真实授权仍待实测。

## Google 作为唯一身份，2026-12-22

服务端新增 `identify`、`register` 两个接口，并允许新设备在 `complete` 时提交公钥直接成为管理设备；注册准入改用 `GOOGLE_REGISTRATION_EMAILS` 邮箱白名单。授权完成页在 Android 浏览器中自动跳转到 `authbox://google/return`，应用收到后自动检查结果；该链接不带任何数据，结果仍凭应用内存中的一次性证明向服务端领取。

`npm run test:api:google` 增至 109 项，新增覆盖：未授权完成时不可查询与注册、白名单外邮箱被拒、白名单邮箱大小写不敏感、用户名冲突、注册后授权不可重用、注册即绑定且密码登录不可用、第二台设备带公钥登录成为管理设备、带公钥的授权发起不能再提交另一把公钥、已登记设备凭设备签名登录。`npm test` 全部通过。Chrome 登录页改为 Google 为主后，`test:chrome`、`verify:chrome:google`、`verify:chrome:browser` 通过。

Android 登录、首次设置和解锁界面已重做，界面用语统一为主密码和紧急恢复码，开发包可构建并通过 Lint。API 36.1 模拟器上 9 个界面测试类共 20 项通过，另抽测存储类 3 项通过；摄像头和云端类测试未在本轮运行。新流程的真实 Google 授权需要账号本人在手机上操作，尚未实测。
