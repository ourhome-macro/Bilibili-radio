# Windows 与 Android 自动发布

入口是 [GitHub Actions 工作流](../../.github/workflows/desktop.yml)。PR 只运行测试并产出构建附件，不接触发布密钥，不发布。合并进 `main` 后重新验证合并提交，检测到未发布版本时自动创建 `v版本号` 标签，上传所有附件到草稿后才公开。支持在 `main` 手动重跑，或推送与版本相符、已在 `main` 历史中的标签。已公开的版本不覆写；同名标签指向其他提交时停止。

## 发版前

1. 同步更新 `bilibili-player/src-tauri/tauri.conf.json`、`Cargo.toml` 和 `Cargo.lock` 中本程序的版本。运行 `python scripts/check_desktop_version.py --tag vX.Y.Z` 核对。带 `-alpha.N`、`-beta.N` 或 `-rc.N` 的版本作为预发布，不设为最新稳定版。
2. 工作流使用相同的 Android `versionName`，`versionCode` 使用 `300 + GITHUB_RUN_NUMBER`，保证同一工作流后续构建递增。若更换工作流，需要确保编号大于已发布 APK。独立本地构建参数见 [Android 说明](../../android/README.md)。
3. 等 Windows / Linux 自动测试、Windows 安装包及打包后端首次会话、Android 单元测试 / Lint / 发布构建全部通过后合并。Android 15 模拟器校验旧版 0.3.0 APK 的固定摘要，用本次 CI 的临时调试证书统一测试签名，验证原地升级、本机歌单保留、分享、预览、重启恢复、后台整单匹配、媒体会话和匹配通知。界面截图保存在 `android-smoke` 附件中，不使用真实账号。正式签名仍在发布任务中单独校验。请勿设置任意 PR 自动通过或允许外部 PR 读取签名材料。

## 签名与校验

- Windows 为未签名 NSIS x64，可能触发 SmartScreen。Android 在独立发布任务中用 SDK Build Tools 的 `zipalign`、`apksigner` 对无签名 APK 对齐、签名并验签。仅发布任务有 `contents: write`，构建项目代码时不传签名密钥。
- GitHub Actions 仓库 Secrets 需要 `ANDROID_KEYSTORE_BASE64`（PKCS#12 文件的 Base64）、`ANDROID_KEYSTORE_PASSWORD`（密钥和库使用相同密码）。别名为 `radio`。密钥必须另行离线备份；不可将私钥或密码放进源码、构建日志或发布附件。
- Android 应用 ID 为 `com.ourhome.biliradio`，证书 SHA-256 为 `51d2ece6d5c81cc98d15e4a399910cd43018f0e9b995b60b0ae107b258c71a65`。发布任务核对证书和包版本；不可随意更换密钥，否则旧安装无法覆盖升级。
- 从 [Releases](https://github.com/ourhome-macro/Bilibili-radio/releases) 同时下载安装文件和 `SHA256SUMS.txt`。Windows 可用 `Get-FileHash -Algorithm SHA256 <文件>` 逐一比对；Linux 可在下载目录运行 `sha256sum --check SHA256SUMS.txt`。`build-info.json` 记录源提交、版本、平台及 Android 签名信息。

发布失败时先查看失败步骤。若只上传了草稿，在修复配置后重跑原提交；若已改代码则使用新版本，不移动已有标签。自动发布只更新 GitHub Release，不会在用户设备上后台安装。
