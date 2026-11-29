# Selkies Desk for Android

Selkies Desk 在 Android 上用 Jetpack Compose 管理连接，通过系统 WebView 打开 Selkies、Magpie 和 Multica 的页面。支持 Android 8.0（API 26）及以上。

- 手机窄屏在连接列表和远程桌面之间切换。平板宽屏可以同时管理连接和操作桌面。
- Selkies 会话中返回连接列表会保留当前远程页面。可点「返回当前会话」继续操作，或在会话中点「断开」结束连接。
- 按名称、地址、类型或分组搜索连接。分组可折叠，折叠偏好会保存。连接还可保存备注和默认用户名。每个连接可选择加载后进入全屏，全局最多一个连接可设为启动时自动连接。
- 平板可单独收起连接列表。会话工具栏可进入专注模式或全屏。顶部工具栏隐藏时，圆形辅助球可展开恢复工具栏、退出全屏、重连或断开等操作。拖动后吸附到最近的边，位置会保存。
- 默认在页面加载发生网络错误时最多重试六次。可在「设置 → 会话」调整重连上限、连接超时、加载后进入专注模式和缩略图。会话工具栏显示页面状态和本次连接时长，收起后提供紧凑标题条。
- 在「新建连接」选择 Multica，填写连接名称和你使用的 Multica 网页地址。保存后从连接列表打开，在应用内的网页标签中使用。
- Magpie 和 Multica 共用最多 12 个网页标签。切换标签保留已打开的页面，重启后可用「恢复网页标签」重新打开上次的标签。登录 Cookie 和网站存储按连接隔离。删除连接会移除对应的 WebView 资料。两种连接都需要支持多资料的 Android System WebView。
- Magpie 支持普通 HTTP(S) 地址和带单一 `k` 参数的链接。访问密钥使用 Android Keystore 加密保存。编辑同一地址时可以保留或移除密钥。
- 「设置 → 连接」支持版本 1 的 JSON 导入导出。导入总数最多 200 条，导入项新建并关闭启动时自动连接。导出只包含连接配置。
- HTTP Basic 密码可以在成功登录后用 Android Keystore 加密记住。遇到未受系统信任的 HTTPS 证书时，支持独立配置的 WebView 提供按连接保存的 SHA-256 指纹确认。可在编辑连接时清除密码或撤销证书信任。
- 会话菜单提供双向文本剪贴板操作。网页触发同源文件下载时会打开系统保存对话框。摄像头和麦克风按站点及当前会话授权，鼠标锁定由支持该能力的 WebView 提供。外部链接经确认后可交给系统浏览器。
- 「设置 → 视频」为 Selkies 连接设置编码、帧率、码率控制和目标码率，在网页脚本运行前应用。远端服务器支持和允许的参数决定串流实际采用的值。
- 「设置 → 快捷键」支持录制、冲突检查和恢复默认。外接键盘默认用 `Ctrl+Alt+K` 快速切换、`Ctrl+Alt+R` 重连、`F11` 切换全屏。可把应用快捷键交给当前远端页面。
- 「设置 → 通用」可选简体中文、英文、系统语言，以及浅色、深色或跟随系统。会话菜单可以开启通知栏会话入口，查看状态、回到会话或断开连接。后台和锁屏后的可用性取决于设备和系统策略。

省略协议时默认使用 HTTPS。服务要求 HTTP Basic 登录时，应用会显示登录对话框。顶部「页面已加载」描述的是页面状态，串流状态由远端服务的网页显示。

## 构建和签名

需要 JDK 17、Android SDK Platform 36 和 Build Tools 35.0.0。设置 `ANDROID_HOME` 或使用 Android Studio 打开本目录。

```sh
./gradlew :app:testReleaseUnitTest :app:lintRelease :app:assembleRelease
```

本地项目签名使用 `keys/keystore.properties`，其 `storeFile` 路径相对于 Android 工程根目录。密钥库和密码配置保存在受限权限的 `keys/` 目录，Git 和交付源码包均排除此目录。QA APK 和对应源码包保存在 `dist/`。

受控构建环境也可以一次设置以下四个变量，优先于本地配置：

- `SELKIES_ANDROID_KEYSTORE`：发布密钥库路径
- `SELKIES_ANDROID_STORE_PASSWORD`：密钥库密码
- `SELKIES_ANDROID_KEY_ALIAS`：发布密钥别名
- `SELKIES_ANDROID_KEY_PASSWORD`：发布密钥密码

输出位于 `app/build/outputs/apk/release/`。签名配置齐备时，输出 `app-release.apk`。没有本地配置且未设置签名变量时，输出 `app-release-unsigned.apk`，供持有发布密钥的环境签名。APK 的覆盖安装要求相同包名和兼容的签名。旧测试证书的版本可在卸载前导出连接，安装项目签名版后导入。连接导出仅包含配置，账号会话和密码需要重新录入。

## 应用内更新

「设置 → 更新」可以手动检查。启动时也可按配置自动下载或仅提醒。后续 Android 版本可随 GitHub Release 附上 `Selkies-Desk-Android-<版本>.apk` 和 `SHA256SUMS.txt`，或给 APK 附上同名 `.sha256` 文件。发布标签可用 `android-v<版本>`。安装入口只接受 SHA-256 校验通过、包名和发布证书相同、版本号更高的 Android APK。安装由 Android 系统确认。

## 回归测试

将 APK 安装到专用手机或平板模拟器后执行以下命令。脚本使用本机隔离的 HTTP 测试端，验证搜索、连接和全屏偏好持久化、登录、旋转、回到前台、故障恢复及 Magpie 请求。建议为两组用例使用同一签名的 release 构建。

```sh
python3 tests/smoke.py --serial emulator-5554
python3 tests/smoke.py --serial emulator-5554 --magpie
python3 tests/smoke.py --serial emulator-5554 --magpie-profiles
python3 tests/smoke.py --serial emulator-5554 --multica
python3 tests/smoke.py --serial emulator-5554 --management
python3 tests/smoke.py --serial emulator-5554 --parity
python3 tests/smoke.py --serial emulator-5554 --certificate
```

界面脚本按简体中文标签查找控件。可在模拟器上通过应用设置选择简体中文，并使用英文键盘和英文系统文件选择器运行。证书用例使用 `openssl` 创建隔离的临时测试证书。

使用可调试构建时，可以为 Magpie 测试加上 `--inspect-debug-storage`，检查保存的访问密钥是否以密文写入。
