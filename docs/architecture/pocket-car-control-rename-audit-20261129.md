# pocket-car-control 包名审计与本地改名

- **基线**为 `origin/feature/modular-on-demand` 的 `79d5fa03d7737645a9fd67b220054e3c88cd9d09`。创建 worktree 前执行了 `git fetch origin`，核对本地 `main`、`origin/main` 和标签 `v0.3.8` 均指向 `216a7e065bf962dda3f3d91f20ebed6d94785bb2`。
- **工作树**为 `D:\zzz\geely-band-control\.local\pocket-rename`，分支为 `feature/rename-pocket-car-control`。
- **复核后决定**。首轮提交 `a26fa08` 完成工程改名。用户随后确认将 Android 安装包名与各端源码命名空间对齐，并为新版重新授予通知使用权。Vela 延用与手机同包名的通信约定。下表的「基线现状」仍指原审计基线。
- **审计范围**为基线中全部 307 个 Git 跟踪路径。使用 `git ls-files` 检查路径，使用 `git grep -I -i` 检查跟踪文本，包括隐藏的 `.github/`、Android 手机和 Watch、独立安装助手、Vela、脚本、文档和根目录文件。搜索 `geely-band-control`、`geely`、`galaxy`、`garage.bandcontrol`、`com.garage.bandcontrol`、`com.otrong.carcontrol`、`otron`、`pocket`、`carcontrol` 及当前与历史中文标签，并扩展到连字符与驼峰变体、`namespace`、`applicationId`、`rootProject.name`、`queries`、`exported`、`activity-alias`、通知授权、签名、SPP UUID、GitHub 路径、`latest.json` 和 `SHA256SUMS`。沿定义追查 Manifest、安装包识别、通信和构建调用方。跟踪的位图与 Gradle wrapper JAR 用于路径盘点。
- **证据边界**是基线源码和本次本地构建。`otron` 的命名命中来自 `otrong`，未发现独立的 `com.otron.carcontrol`。GitHub 和镜像的线上元数据、旧版安装助手在仓库改名后的行为、已安装用户的通知授权与设备配对状态均未证实，需核对。

## 三层分类

### A. 显示名与文档名

| 位置 | 基线现状 | 本次处理 | 影响与建议 |
| --- | --- | --- | --- |
| `README.md`、`CHANGELOG.md`、`CONTRIBUTING.md`、`docs/development.md`、`docs/wear-installer.md`、`docs/open-source-readiness.md` | 入口文档以产品名或通用标题标识项目 | 已使用 `pocket-car-control` 标识项目，并补充换包安装、重新授权与配对说明 | 下载、校验和历史 CI 链接继续指向原地址。README 标明已发布 v0.3.8 的链接仍为旧包名产物。 |
| `docs/lynkco/reference-open-source-readiness.md` | 以 `geely-band-control 0.1.29` 记录历史移植来源 | 已在来源说明中使用 `pocket-car-control`，注明当时名称 | 历史版本、独立领克项目、`com.garage.lynkcontrol` 和外链继续作为来源证据。 |
| `docs/galaxy-app-1.59.0-widget-integration.md`、`docs/galaxy-app-1.59.0-no-widget-alternatives.md`、`docs/wearable-theme-plan.md`、`docs/open-source-readiness.md` | 有现行操作说明，也有「腕上银河」和「智在银河」等历史称呼 | 已更新现行穿戴端打开步骤为「腕上车控」，保留历史研究和发布时的名称 | 方便按当前应用列表操作，同时保留可回溯的记录。 |
| 手机、Watch、安装助手 `res/values/strings.xml`，`band/src/manifest.json`，`.github/ISSUE_TEMPLATE/`，镜像页面模板 | 产品标签为「口袋车控」「腕上车控」「车控安装助手」。Issue 和镜像使用产品或用途文案 | 保留 | 应用显示名和面向用户的产品称呼沿用现行名称。 |

### B. 工程、源码与构建工具命名

| 位置 | 基线现状 | 本次处理 | 影响与建议 |
| --- | --- | --- | --- |
| `android/settings.gradle`、`android/installer/settings.gradle` | 根工程名分别为 `CarControl`、`WristCarControlInstaller` | 已改为 `pocket-car-control`、`pocket-car-control-installer` | Gradle 和 IDE 显示名。安装助手本地 APK 文件名随根工程名生成，`build-installer.ps1` 从 `output-metadata.json` 定位产物并复制为固定发布名。 |
| `android/settings.gradle`、`scripts/build.ps1`、`scripts/build-installer.ps1`、`.github/workflows/build.yml` | Android 模块路径为 `:app`、`:watch`。安装助手是单独根工程 | 保留 | 改模块路径需要同步 Gradle 任务和产物路径。现有路径已表达各端用途。 |
| `band/package.json`、`band/package-lock.json` | 私有 npm 根包名 `galaxy-band-control`，锁文件顶层和根条目各记录一次 | 三处已改为 `pocket-car-control` | 只影响本地 npm 工程标识。依赖和脚本由原锁定值管理，RPK 由 `src/manifest.json` 的 `package` 及版本命名。已检查 `aiot-toolkit` 2.0.5 的打包逻辑和 `build-lite.cjs`。 |
| `android/{app,watch,installer}/build.gradle`，相应 `src/main`、`src/test`，手机 `src/androidTest`，以及 `android/shared` | Java 源码使用 `com.otrong.carcontrol.phone`、`.watch`、`.installer`、`.appearance`，另有一个 `com.garage.bandcontrol` 的兼容类。没有跟踪的 Kotlin 源文件 | 保留 | `com.otrong.carcontrol` 已用于产品源码。迁移涉及 Java 引用、生成的 `R` / `BuildConfig`、测试路径，以及 Manifest 和安装包识别所用类名。兼容类见下表。 |
| `BrandConfig`、`GalaxyWidgets`、品牌资源、`docs/galaxy-*`、`docs/geely-*` | `Geely`、`Galaxy` 包含真实品牌、官方 Widget 识别及研究名称，`GalaxyWidgets` 也用于其他品牌 | 保留 | 品牌和资源检索属于功能逻辑。若将来重构共享 Widget 类，需单独验证调用方和各品牌资源匹配。 |
| `band/src/manifest.json`、`band/src/pages/garage/`、手环构建与单测、`GarageApp`、`WatchActivity`、`BrandConfig` | Vela 路由 `pages/garage`、`/garage`，手机及 Watch 本地设置文件 `garage`、`watch_garage`，语音命名空间 `GARAGE_V1`、`GEELY_V1` 等 | 保留 | 路由由 Vela Manifest 和脚本读取，设置文件与旧数据关联，命名空间由用户在米家或小布的场景中使用。涉及行为或数据迁移。 |

### C. 安装、配对与更新身份

| 位置 | 基线现状 | 本次处理 | 影响与建议 |
| --- | --- | --- | --- |
| `android/app/build.gradle`、`android/watch/build.gradle`、`band/src/manifest.json`、`android/installer/build.gradle` | 手机 APK、Watch APK 和 Vela 使用 `com.garage.bandcontrol`。安装助手为 `com.garage.bandcontrol.installer` | 已对齐。手机 APK 和 Vela 完整版、Lite、图标变体均使用 `com.otrong.carcontrol.phone`，Watch 使用 `com.otrong.carcontrol.watch`，安装助手使用 `com.otrong.carcontrol.installer` | 新旧包由系统按不同应用安装，现有应用数据和授权需在新版重新配置。安装助手按目标选择和校验包名。 |
| 手机 Manifest、`MainActivity`、共享 `LauncherIcons`、安装助手 `InstallPackages` | 实际入口 `.MainActivity`，公开默认别名 `com.garage.bandcontrol.MainActivity`，另有 `com.garage.bandcontrol.LauncherIconMono`、`LauncherIconCoral`、`LauncherIconCobalt` 三个同前缀别名 | 保留别名类名。图标切换使用当前安装包名和声明的别名类名 | 新包内四套图标仍由这批别名切换。已放到桌面的旧入口属于原安装包。 |
| Watch Manifest、`WatchActivity`、共享 `LauncherIcons`、安装助手 `InstallPackages` | 实际入口 `.WatchActivity`，公开默认别名 `com.garage.watchcontrol.WatchActivity`，另有 `com.garage.bandcontrol` 下的同组三个图标别名 | 保留别名类名，调整共享图标切换 | 该默认别名是组件类名。安装助手用 Watch 安装包名和目标设备类型校验 APK。 |
| 安装助手 Manifest、`InstallerActivity`、`PhoneInstall` | 公开入口别名 `com.garage.bandcontrol.installer.InstallerActivity`，目标 `.InstallerActivity`。签名权限 `com.garage.bandcontrol.installer.PHONE_INSTALL_STATUS` 和广播 `com.garage.bandcontrol.installer.PHONE_INSTALL_RESULT` | 保留入口类名。结果广播和签名权限使用当前安装助手包名 | 安装会话回执发给发起安装的助手，Manifest 的签名权限与运行时接收器使用同一前缀。 |
| 手机 Manifest、`com/garage/bandcontrol/MiHomeNotificationListener.java`、`com/otrong/carcontrol/phone/MiHomeNotificationListener.java` | Manifest 声明旧名 `com.garage.bandcontrol.MiHomeNotificationListener`，标记 `exported=false`，绑定权限为 `android.permission.BIND_NOTIFICATION_LISTENER_SERVICE`。旧类继承 `.phone` 下的实现 | 保留服务类名。`hasAccess()` 以当前安装包和该类生成 `ComponentName` | 组件的安装包部分已变为 `com.otrong.carcontrol.phone`。授权按安装包和类名识别，需为新安装的口袋车控授予通知使用权，避免旧版与新版同时接收通知。 |
| 手机、Watch、安装助手 Manifest 与安装助手 Gradle / Java 校验 | 用相对名解析 `.GarageApp`、`.MainActivity`、`.BandService`、`.WatchActivity`、`.InstallerActivity`。安装助手构建硬编码校验 `com.otrong.carcontrol.phone.MainActivity` 和 `com.otrong.carcontrol.watch.WatchActivity` | 保留 | 即使目标 Activity 未导出，变动仍会触及 Manifest 和安装包分类。手机 `SHOW_CONFIRMATION`、`SHOW_VOICE_CONFIRMATION`、`STOP_BAND_SERVICE` 等带旧前缀的 Intent 也沿用原名。 |
| 手机 Manifest `queries`、`BrandConfig`、`MiHomeVoice`、`OppoVoiceShortcut` | 声明 `com.geelygalaxy.customer`、`com.geely.consumer`、`com.zeekrlife.mobile`、`com.lynkco.customer`、`com.xiaomi.smarthome`、`com.coloros.shortcuts` | 保留 | 用于官方 App 可见性、组件识别或通知来源。`com.coloros.shortcuts` 是源码采用的小布快捷指令候选，实际 ROM 来源未证实，需核对。 |
| 安装助手 Manifest `queries`、`InstallTarget`、`InstallPackages`、`PhoneInstall`、`WatchAdb`、`BandProtocol`、手机 `XiaomiLink` | 安装助手查询 `com.garage.bandcontrol`、`com.mi.health`、`com.xiaomi.wearable`，各端原先共享产品包名 | 手机查询和安装使用新手机包名，Watch ADB 安装确认与版本查询使用新 Watch 包名，Vela 安装请求和失败后的版本查询使用新 Vela 包名 | 旧包名的线上手机、Watch、Vela 资产回退已校验的内置包。新包的 SHA-256、目标类型和已有签名校验继续执行。小米外部包名和 `com.xiaomi.wearable.XMS_WEARABLE_SERVICE` 沿用原值。 |
| `scripts/prepare.ps1`、手机与 Watch Gradle、Vela `band/sign/debug` 约定 | `.local/companion.p12` 的 `bandcontrol` 别名用于手机与 Watch 开发签名，Vela 使用同组私钥和证书。开发证书主题为 `Galaxy Band Development`，`GALAXY_BAND_KEYSTORE_PASSWORD` 用于本地生成 | 保留 | 保留现有签名配置、路径和别名。手机与 Vela 的包名和签名匹配是项目通信约定。发布密钥及各固件对配对的要求未证实，需核对。 |
| 手机 `BluetoothWatchLink`、Watch `BluetoothPhoneClient`、安装助手 `WatchAdb` / `WatchIdentity` | Watch 控车经已配对手机的蓝牙 SPP，服务名 `GalaxyWatchControl`，两端使用 UUID `9e7c3e5a-4b1d-4d6e-9f2a-8c3b1a7e5d01`。安装助手的无线 ADB 另用存于 `watch-pairing` 的配对凭据和 `Galaxy Wear Installer` 客户端名称／证书主题 | 保留 SPP 服务和无线 ADB 实现 | 新助手有独立的应用数据，使用无线 ADB 安装需重新配对。手机与 Watch 的 SPP 连接和各设备实机状态未证实，需核对。 |
| `scripts/build.ps1`、`scripts/build-installer.ps1`、安装助手 `InstallTarget` / `BundledPackages`、README | 当前发布名为 `pocket-car-control.apk`、`wrist-car-control.rpk`、`wrist-car-control-lite.rpk`、`wrist-car-control-watch.apk`、`wrist-car-control-installer.apk`。更新解析仍识别 `galaxy-phone.apk`、`galaxy-vela-band.rpk`、`galaxy-vela-band-lite.rpk`、`galaxy-watch.apk` | 保留 | 文件名属于下载、内置包和校验契约。历史 `galaxy-*` 是旧 Release 资产的回退名称。 |
| `GitHubRelease`、`GitHubReleaseTest`、`AppUpdateTest`、README 与历史文档 | `https://api.github.com/repos/zjs215/geely-band-control/releases/latest` 与 `https://github.com/zjs215/geely-band-control/releases/download/`，另有该仓库的校验文件、CI、提交和分支链接 | 保留 | `origin` 配置的 SSH 地址与 Git 当前解析出的 HTTPS 地址都指向同一仓库。更新器严格核对 `browser_download_url`。如果改名后 API 可解析却返回新路径，旧安装助手可能拒绝资产，且资产选择发生在元数据回退之后。 |
| `GitHubRelease`、`scripts/publish-cf-pages.ps1`、发行与构建脚本、`.github/workflows/release-cf.yml` | 镜像元数据为 `https://car.otrong.com/latest.json`，版本资产在 `https://car.otrong.com/<tag>/<资产名>`。`SHA256SUMS.txt` 用于打包、Release 镜像校验及生成 JSON 摘要。运行时安装助手检验 JSON 中的 SHA-256 和大小。Pages 部署工程名为 `geely-band-control` | 保留 | 镜像和 Pages 工程属于更新分发链路。Cloudflare 工作流的 Release 触发和手动触发沿用现状，分支 push 触发的是构建测试工作流。 |
| 手机、Watch、Vela、安装助手与 npm 工程的版本字段 | 产品版本 `0.3.8` / `versionCode` 58，私有 npm 工程版本 `0.1.0` | 保留 | 用户要求本次以现有版本验证纯改名影响。 |

## 仓库改名阶段的待办和决策

1. 用户检查并批准仓库改名后，再处理 GitHub 仓库及本地 remote。同步排查所有 clone URL、README 中 v0.3.8 的下载与校验链接、架构和开源记录中的 tree / commit / Actions 外链。历史领克仓库、社区项目及第三方链接按实际归属处理。
2. 决定本地仓库目录和 `.local/pocket-rename` 的新路径。迁移时核对 Git 主工作树和关联 worktree 的元数据、忽略目录，以及构建所需的本机缓存。本文所列基线路径是历史证据。
3. 单独决定该何时迁移安装助手的 GitHub API 和下载路径，如何保障旧助手可更新，以及 `car.otrong.com`、Cloudflare Pages 工程名和工作流是否一起切换。验证旧客户端对新 `browser_download_url` 的处理、镜像回退和 `SHA256SUMS.txt` / JSON 摘要一致性后，再启用新路径。
4. 新包名发布前，用目标设备验证从旧包迁移、重新授予通知使用权、Vela 通信、Watch SPP 和新助手无线 ADB 配对。旧版用户需取得配套的新安装助手和应用包。README 已提供换包说明。

## 首轮本地验收（`a26fa08`）

| 验证 | 结果 |
| --- | --- |
| Vela 完整版与 Lite 离线构建，使用基线 worktree 已缓存的 `aiot-toolkit` 2.0.5。Lite 使用原有构建逻辑并保留本次临时目录 | 构建成功。`node --test test/*.test.cjs` 通过 86 项。 |
| 手机、Watch 使用 JDK 21.0.8、Gradle 8.13、`D:\env\Android\Sdk` API 36 执行 `--offline` 单测和 `assembleDebug` | 手机通过 72 项，Watch 通过 11 项，两端 APK 均成功生成。 |
| 安装助手使用相同 JDK、Gradle 和 SDK 离线构建，输入为本次的四个本地调试包与 `SHA256SUMS.txt` | 内置包校验通过，单测通过 38 项，`assembleDebug` 成功。 |
| 核对本地 APK 的 Manifest 与 RPK 的 Manifest / 证书元数据 | 三个 APK 的包名与基线一致。完整和 Lite RPK 均为 `com.garage.bandcontrol`、`腕上车控`、`0.3.8`（58）。手机、Watch 和两个 RPK 的证书均匹配本 worktree 新生成的测试开发证书。 |
| `git diff --check` 和改动范围复核 | 通过。现有文档的 URL、Manifest、生产构建脚本、工作流、锁文件依赖与版本字段均与基线一致。 |

验证仅在本 worktree 运行，使用本地开发签名，无设备安装、运行或真机验证。

## 安装包名对齐验收

| 验证 | 结果 |
| --- | --- |
| 使用缓存依赖离线构建 Vela 完整版、Lite 并执行 `node --test` | 86 项通过。两个 RPK 的实际 Manifest 均为 `com.otrong.carcontrol.phone`，保留腕上车控标签，证书与本次手机 APK 匹配。 |
| JDK 21.0.8、Gradle 8.13 和 `D:\env\Android\Sdk` API 36 离线构建和测试 | 手机 72 项、Watch 11 项、安装助手 38 项通过，三个 APK 均成功生成。 |
| 静态核对三个 APK 的 Manifest | 手机、Watch、安装助手使用各自的 `com.otrong.carcontrol.*` 身份，版本仍为 `0.3.8`（58）。核对了历史启动别名、手机通知服务类，以及新助手的包查询和签名回调权限。 |
| 使用首轮旧内置包与本轮新内置包检查安装助手 | 构建任务拒绝旧包名 RPK，接受全部四个配套新包，生成的助手 APK 内嵌文件哈希与输入一致。单测验证 Watch 和 Vela 查询忽略旧包名。 |
| 改动范围 | `git diff --check` 通过。现有 README 外链、发布脚本、更新地址、版本字段和签名配置沿用原值。 |

验收范围是本机离线构建、单测和产物静态检查。通知重新授权、穿戴连接及线上更新的端到端行为留待对应设备和发布环境验证。

## 2026-11-30 合入 main 与试装包

- 从改名分支 `240431501321695de989a6b7dd65ab1368d51568` 合入 `origin/main` 的 `eaf1e6a31ac94688227582706f3d6ccb55d76cee`。采用 main 的手机、Watch 和 Vela `0.3.10`（60）及独立安装助手 `0.4.0`（60）。各端 `com.otrong.carcontrol.*` 的安装身份与上次对齐结果一致。
- 领克卡片扫描、槽位签名变化、穿戴回执和批量二次确认设置接入现有 `BrandAdapter`、`ActionRouter` 与 `ConfirmationCoordinator`。安装助手沿用 main 的镜像优先和同版复用规则，仍按设备校验新包名。
- JDK 21.0.8、Gradle 8.13 和 Android SDK API 36 离线构建通过，三个 Android 模块 Lint 通过。手机 80 项、Watch 13 项、安装助手 45 项及 Vela 92 项自动测试通过。手机单测含领克 4.2.9 与 4.3.1 的本机图标样本。领克 instrumentation APK 编译通过。
- 交付 ZIP 包含三个 APK、完整版与 Lite RPK，以及 `SHA256SUMS.txt`。已核对 APK 签名、手机与 RPK 的试装证书、Manifest、安装助手内嵌文件和 ZIP 内文件哈希。真机授权与连接待设备验证。

## 2026-11-30 GitHub 仓库改名

- GitHub 仓库更名为 `zjs215/pocket-car-control`。核对了仓库身份、PR #3 和原有 Release。README 的下载和校验链接、文档外链及本机共享的 `origin` 均指向 [新仓库](https://github.com/zjs215/pocket-car-control)。
- 安装助手源码的 GitHub 备用通道使用新仓库，并兼容同一仓库改名前的 Release 资产地址。旧安装助手仍优先使用 `car.otrong.com`。若镜像不可用，它会拒绝 API 返回的新 GitHub 资产地址。线上镜像入口与 Cloudflare Pages 工程继续由原分发渠道维护。
- 本机工作树沿用现有目录。这次仓库改名与源码链接调整不单独发版。安装助手的版本和发布继续独立管理。
