# AmoreChat Android

原生 Kotlin / Jetpack Compose Android 应用，参考 AmoreChat iOS 0.5.26（`1edbc010`）的本机优先聊天体验。不是 WebView 套壳。Android 8.0（API 26）及以上，target/compile API 35。

## 首版 0.1.0

- 无强制启动登录；直接进入本机聊天。白/深色/跟随系统、圆角悬浮输入器、历史抽屉、字号设置。
- 本机会话、草稿、搜索、置顶、重命名和删除；选中文本、复制、分享、代码块。
- 真实 Chat Completions SSE + JSON 回复、思考展示、能力受控的思考/搜索开关、停止、错误保留部分内容、手动继续、重新生成与新分支重新执行。
- 可选的现有服务器账号登录/邀请码注册、服务器模型列表、Token 余额、邀请信息和流水。服务器仍为 `https://www.daykai.asia`，不绕 CDN。
- 独立 BYOK HTTPS 接口配置、`/models` 发现、API Key 加密保存。BYOK 请求直达指定服务商，绝不附服务器认证或 CDN Cookie。
- 系统照片选择器、SAF 图片与 UTF-8 文本附件；图片本机缩放重编码；本机头像。语音输入使用设备已安装的系统听写服务，结果只追加草稿，不自动发送。
- 本机 JSON 导出与导入预览，iOS JSON / DeepSeek ZIP 文字结构导入，稳定 ID 去重。导出不包含密钥、账号缓存和附件原件；ZIP 附件不会提取或从外网补抓，缺件有说明。
- 远程帮助、仅用户确认的反馈。反馈不自动附带聊天/密钥。
- 手动同源网络验证入口，不自动解验证码、不忽略 TLS 错误、不关闭服务器安全机制。

## 与 iOS 尚未完全对齐

这是可独立安装的 Android 首版，不宣称所有 iOS 功能 1:1 移植：

- 当前为 Android 原生历史抽屉，不是 iOS 整块聊天画布右移的精确动画；部分图标和手势为 Android 原生行为。
- 中文界面；未加入全量多语言、iOS 朗读音色选择、TTS 连读或永久后台聊天服务。
- 代码块与系统文字选择可用，完整 Markdown 表格/LaTeX 渲染尚未实现。
- 未加入自动上下文摘要。完整请求超出首版安全范围时明确提示，不静默截断历史。
- 仅图片、UTF-8 文本附件；未实现 PDF 文字提取、OCR、相机拍照；不提供无效的生成图片/外部配音工具。
- DeepSeek 网页登录一键导出尚未移植。ZIP/JSON 导入先预览再确认，工具/风险元数据不发送给模型；附件原件不在跨平台文字导出中。
- Android 不保证后台持续生成，进程被系统结束后不承诺接着收取旧 HTTP 流。重启时将未完成回复恢复为中断，不假装成功。

## 数据与网络安全

聊天和附件在应用私有 `noBackupFilesDir` 中保存，不上传作服务器聊天存档；实际发送时所需上下文/附件仍会发给所选模型服务。

登录凭据和 BYOK Key 使用 Android Keystore AES-GCM 加密，密码不落盘；云备份与设备迁移备份明确排除。退出账号不删除本机聊天。导出文件由用户主动选择位置，**导出后文件不再受应用私有目录保护**，请妥善保管。

HTTPS only，使用系统信任锚，不忽略证书错误；认证请求不跟随重定向，禁止网络库自动重试生成请求，所有响应/ZIP/图片有界。HTML 网关验证、账号会话失效、供应商 Key/权限错误与上游内容过滤明确区分；仅服务器明确 JSON401 且尚无输出时可续期重试一次。不会将模型拒绝自动当作账号停用。

网络验证 WebView 仅由用户手动打开，只允许 www.daykai.asia 同源，禁文件访问、第三方 Cookie、原生 JS bridge 和 SSL 放行；只读取用户点击保存后的 guard/guarddata 和对应 UA 给本站请求，BYOK 不接收这些值。

不集成广告跟踪、分析 SDK、崩溃正文上传、本地 Skills 执行、外部语音/图片生成或隐藏自动付费请求。

## 构建

JDK17 + Android SDK35 + Gradle8.11.1：

```sh
./gradlew testReleaseUnitTest lintRelease
# 本机调试包
./gradlew assembleDebug
# 使用私有签名身份构建更新兼容的 release
SIGNING_STORE_PATH=/private/release.p12 SIGNING_STORE_PASSWORD=... ./gradlew assembleRelease
```

签名密码不得提交。仓库 GitHub Actions 使用私有 Secrets，不上传签名文件。安装更新必须保留同一个签名身份，不能在每次构建时随机换证书。

## 测试原则

仅使用纯合成对话与模拟 transport；不把用户聊天、私密 Skill、生产账号或真实 Key 放到 CI。单元测试不代表真实手机 UI、厂商后台策略、相机/系统听写服务或所有供应商模型都已验收。
