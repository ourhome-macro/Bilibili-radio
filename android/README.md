# Bilibili Radio · Android

原生 Java 客户端，支持 Android 8.0（API 26）及以上。手机直接通过 HTTPS 访问与桌面版相同的 B 站网页接口，使用 AndroidX Media3 播放音频。不需要电脑、局域网服务器、桌面客户端或第二台设备扫码。首次使用需要网络；登录需要系统 WebView。

## 在手机上听

1. 安装已签名的 APK。可以先以游客身份搜索关键词，也可以输入 `BV16A4y1D7fW`、完整视频链接或 `b23.tv` 短链接。从 B 站「分享」到本应用会填入文本，确认后点「搜索」。
2. 单 P 解析成功后播放；多 P 展开为独立曲目，点某一集、播放全部或追加到队列。例如 `https://www.bilibili.com/video/BV16A4y1D7fW/?p=2` 会定位并尝试播放第二集。短链接不能展开时，用完整链接或 BV 号。
3. 点播放器标题回到当前队列。曲目右侧「•••」可喜欢、追加、指定下一首或移出队列。「播放全部」会替换现有队列；「+ 队列」保留原队列。支持顺序、列表循环、单曲循环、随机播放、拖动进度、0.75–2 倍速。
4. 点播放器右侧音质选择自动、64K、132K、192K、Dolby 或 Hi-Res。标题下显示实际返回的音质。按桌面版优先级回退；高级音质取决于视频、账号权限、接口和手机解码能力。加载或解码失败时会尝试重新解析、改用常规音质和可用备用线路。
5. 播放时可切到后台或锁屏，用系统媒体控件操作。接入/断开音频设备及其他应用抢占音频焦点时由 Media3 处理。系统强制停止、厂商省电限制或断网仍可能中断播放。

### 登录与本机数据

- 点右上角「登录」，在 `passport.bilibili.com` 的官方移动网页内操作，按官方页提供的短信、密码或验证方式完成登录，返回或点「完成」。应用用 `/x/web-interface/nav` 核验账号；「B 站收藏」可分页查看自己的收藏夹。若官方要求额外验证或限制 WebView，不能保证登录成功，也不会绕过验证。
- 登录页不提供自制密码框、不注入脚本、不注册 JS 桥、不读取表单或短信。仅允许官方登录页和指定的 B 站 HTTPS 落地页作为主页面。禁用第三方 Cookie、明文流量、文件访问和登录页截图。登录 Cookie 留在本应用的 WebView 配置中，原生接口只向 `api.bilibili.com` 附带匹配的 Cookie，且不跟随重定向。短链、封面和音频请求不附加登录 Cookie。不要在日志、截图或 issue 中分享 Cookie 或临时播放地址。
- 点账号名可重新验证、重新登录或「退出本机账号」。退出会停止当前流，清除应用内 WebView 的 Cookie 和网页存储，不影响外部浏览器或其他设备上的 B 站登录。
- 队列、最近播放（最多 100 首）、喜欢、播放模式、倍速、音质和按 `BV:CID` 区分的进度保存在应用私有目录，不同步到服务器。播放中约每 5 秒保存，切歌、暂停时也保存；正常结束后从头开始。重开应用会恢复队列与位置，不自行出声。临时音频地址不写入队列。
- 本地数据按设备、不按 B 站账号隔离，退出后保留；在系统设置中清除应用数据可全部删除。喜欢不会修改 B 站收藏。未移植桌面悬浮歌词、推荐、UP 主主页、自建歌单和离线下载。

## 构建与发布接口

在 `android/` 目录运行。需要 JDK 17、Android SDK Platform 35、Build Tools 35.0.0 和 Platform Tools。设置 `JAVA_HOME`、`ANDROID_HOME`，也可以用不提交的 `local.properties` 指定 `sdk.dir`。项目固定 Gradle 8.11.1、AGP 8.9.2、compile/target SDK 35；两个启动脚本先校验 Wrapper JAR 的 SHA-256，Gradle 再用 `distributionSha256Sum` 验证发行包。首次构建需联网访问 Gradle、Google Maven 和 Maven Central。

```sh
./gradlew --no-daemon testDebugUnitTest lintDebug assembleDebug assembleRelease
```

```powershell
.\gradlew.bat --no-daemon testDebugUnitTest lintDebug assembleDebug assembleRelease
```

默认版本 `0.3.0`（`300`），可通过 `-PversionName=0.3.1 -PversionCode=301` 覆盖。包名 `com.ourhome.biliradio`。产物相对本目录：

| 构建 | APK | 说明 |
| --- | --- | --- |
| Debug | `app/build/outputs/apk/debug/app-debug.apk` | Android 调试签名，用于本地安装 |
| Release，签名参数不全 | `app/build/outputs/apk/release/app-release-unsigned.apk` | 构建日志明确提示 `UNSIGNED`，不能直接安装或作为已签名版发布 |
| Release，签名参数齐全 | `app/build/outputs/apk/release/app-release.apk` | 由 AGP 使用外部密钥签名 |

签名由外层 CI 注入 `ANDROID_KEYSTORE_FILE`（推荐绝对路径，或相对 `android/`）、`ANDROID_KEYSTORE_PASSWORD`、`ANDROID_KEY_ALIAS`、`ANDROID_KEY_PASSWORD`。四项均非空时才启用；配置齐全但密钥无效时应让构建失败。不要把密钥或密码写进仓库。正式发布只取 `app-release.apk` 并运行 `apksigner verify --verbose`，不要通配后误上传 unsigned 包。调试签名和正式签名不同，互换安装可能需要先卸载并丢失本地数据。

## 验证

`testDebugUnitTest` 使用固定 JSON 样本，不需要登录或访问 B 站。覆盖分享文本、短链、分 P 身份、队列持久化、续播边界、搜索和收藏分页、音质回退、备用地址及主页面域名限制。报告在 `app/build/reports/tests/testDebugUnitTest/index.html` 和 `app/build/reports/lint-results-debug.html`。

构建通过不能替代下面的真机验收：

- 用游客关键词搜一页并翻页，打开示例 BV，验证 P1、P2、P3 是三首独立曲目，切歌和快进后可继续播放。
- 在第二集暂停，重启应用并恢复；测试「下一首播放」、清空队列、喜欢、倍速和不可用音质回退。
- 在同一台手机完成官方网页登录，验证账号名称、收藏夹分页和退出；退出后确认收藏需要重新登录、本地喜欢仍在。
- 锁屏切歌、暂停和继续，拔出耳机、切换网络，检查媒体通知、音频焦点和失败重试。分别在低版本系统和 Android 15 以上检查系统栏及软键盘遮挡。
