# 安装和使用手机应用

手机应用是管理端：添加和整理账号、查看验证码、导出备份、管理设备都在这里完成。支持 Android 8 及以上。

## 下载

从 [Releases](https://github.com/chinkeikin/authbox/releases) 下载 `authbox-android.apk`，传到手机上打开安装。安装包里不带服务地址，首次打开时在首页底部的「服务器设置」里填写你部署的地址。

下面的构建和签名只在自行打包时需要。

## 构建

需要 JDK 17 和 Android SDK 35。设置环境变量 `JAVA_HOME` 和 `ANDROID_HOME`，或在 `apps/android/local.properties` 里写 `sdk.dir`（该文件已被 Git 忽略）。

在 `apps/android` 目录执行。`-Pauthbox.serviceOrigin` 把服务地址写进安装包，省略它就由用户在应用里填写：

```text
.\gradlew.bat :app:assembleRelease -Pauthbox.serviceOrigin=https://authbox.example.com
```

安装包在 `app/build/outputs/apk/release/app-release.apk`。

### 签名

正式包需要自己的签名密钥。在 `apps/android/local.properties` 里填写四项，全部填写后构建才会签名：

```text
authbox.releaseStoreFile=<密钥库文件路径>
authbox.releaseStorePassword=<密钥库口令>
authbox.releaseKeyAlias=<密钥别名>
authbox.releaseKeyPassword=<密钥口令>
```

请妥善保管密钥库文件和口令。以后升级必须使用同一个签名，否则只能卸载重装，本机数据会丢失（云端数据可以重新同步回来）。

只想试用可以构建调试包：把命令里的 `assembleRelease` 换成 `assembleDebug`，安装包在 `app/build/outputs/apk/debug/`。

## 安装

把安装包传到手机上打开安装，或用数据线：

```text
adb install -r app/build/outputs/apk/release/app-release.apk
```

`-r` 表示覆盖安装，签名相同时保留原有数据。

## 首次使用

1. 打开应用，点「使用 Google 登录」，在浏览器里完成授权，随后自动回到应用。
2. 设置**主密码**。主密码用来加密保险库，服务端和 Google 都不知道它。
3. 应用显示一次**紧急恢复码**（`ABR1-` 开头）。请立即保存到手机以外的地方，离开这个页面后不再显示。

Google 账号需要在服务端的注册白名单里，见[部署说明](../../services/api/README.md)。构建时没有写入服务地址的话，可以在首页底部的「服务器设置」里填写。

在另一台手机上使用同一个账号：安装后用 Google 登录，输入主密码即可取回全部账号。

## 添加账号

点右下角的悬浮按钮，可以：

- **扫描二维码**：对准网站给出的两步验证二维码。右上角有相册和手电筒按钮。
- **从相册选图**：选择二维码截图，可一次选多张。
- **手动输入**：填写名称、账号和密钥。

识别成功后会弹出确认框，确认后保存。二维码只在本机识别，不会上传。

### 从 Google 身份验证器迁移

1. 在 Google 身份验证器里选「转移账号 → 导出账号」，得到一张或多张二维码。
2. 在 AuthBox 里扫描，或截图后从相册一次选中全部图片。多张二维码的顺序不限。
3. 全部收齐后确认导入。已存在的相同账号默认跳过。

导入完成后先逐个核对验证码能用，再考虑删除原应用里的账号和中转用的截图。

## 日常使用

- **首页**：顶部搜索，下方按分组筛选；每个账号显示名称、验证码和倒计时，点一下即复制。
- **每行右侧的菜单**：编辑、收藏、上移下移、移入回收站。
- **左上角菜单**：分组与标签、批量选择、回收站、同步状态、冲突与历史、锁定。
- **右上角头像**：进入「账号与设备」。
- **回收站**：删除的账号先进回收站，可以恢复，也可以永久删除或清空。

修改会自动加密同步到云端，其他设备打开时自动更新。

## 本机保护

在「账号与设备」里可以设置：

- **指纹或锁屏解锁**：开启后打开应用自动弹出系统验证，取消后仍可输入主密码。
- **自动锁定**：切到后台或闲置一段时间后锁定，可调整或关闭。熄屏时总会锁定。
- **剪贴板清理**：复制验证码后定时清除，可调整或关闭。

应用禁止截屏和录屏。

## 备份

在「账号与设备 → 备份与保险库」里：

- **导出备份**：保存一个 `.authbox-backup` 文件，可用主密码或紧急恢复码解密。
- **生成新紧急恢复码**：旧恢复码随即作废，新码只显示一次。
- **保险库主密钥**：怀疑主密码泄露时轮换。轮换后其他设备需要重新登录并输入新主密码，Chrome 扩展的 Windows Hello 快捷解锁需要重新开启。

建议另外设置[家用主机定时备份](../../tools/nas/README.md)：在「账号与设备 → NAS 自动备份」生成一个只读凭据，填到主机上即可。凭据只能下载密文，撤销后立即失效。

## 从备份文件恢复

适用于手机丢失、Google 账号无法登录或服务不可用的情况，全程不需要联网。

1. 在新手机上安装应用，把备份文件传到手机上。
2. 打开应用，在首页点「从备份文件恢复」，选择备份文件。
3. 输入主密码；忘记主密码时点「忘记主密码？使用紧急恢复码」，输入恢复码。
4. 确认后数据保存为本机的离线副本，可以查看验证码。

恢复后如果网站不接受验证码，先检查手机的系统时间是否准确，验证码依赖准确的时间。

## 设备管理

「账号与设备」里列出登录过这个账号的设备，可以撤销不再使用的设备（包括 Chrome 扩展）。撤销后该设备不能再同步，但它已经下载到本机的数据无法远程清除；如果设备遗失，建议同时轮换保险库主密钥，并到各网站重置两步验证。

## 冲突和历史

两台设备同时修改时，应用会提示冲突，在「冲突与历史」里选择保留哪一份，另一份会保留为副本。云端保留 30 天内的历史版本，可以把其中一个恢复为新版本。

## 开发者

调试构建和界面测试：

```text
.\gradlew.bat :app:assembleDebug :app:assembleDebugAndroidTest :app:lintDebug -Pauthbox.serviceOrigin=https://authbox.example.com
adb -s <设备序列号> install -r app/build/outputs/apk/debug/app-debug.apk
adb -s <设备序列号> install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb -s <设备序列号> shell am instrument -w -e class com.authbox.android.ScreenTest com.authbox.android.test/androidx.test.runner.AndroidJUnitRunner
```

测试使用合成数据。连接了多台设备时请始终用 `-s` 指定序列号。应用禁止截屏，需要截图时可在模拟器上用 `adb -s <模拟器> emu screenrecord screenshot <目录>`。
