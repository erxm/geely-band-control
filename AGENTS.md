# 口袋车控 / 腕上车控

口袋车控是 Android 手机伴侣。它托管车主已绑定的官方小组件，并与腕上车控交换车况和操作回执。穿戴端有 Watch APK、Vela 完整版 RPK 和 Lite RPK。车控安装助手是独立的 Android 工程。

## 开工前定位版本

- 在目标目录运行 `git status -sb` 和 `git worktree list`。处理主干问题时核对远端提交，处理已发布版本时按用户安装的组件和标签定位。这个项目的本地 `main`、当前工作树和线上各端可能处于不同版本。
- 用户提到「把之前的改动也带上」时，同时检查相关工作树的提交、暂存区、工作区和未跟踪源码。合并记录只覆盖提交。先对照差异，再选入用户需要的改动。
- 版本按实际变更的端递增。共享代码或手机与穿戴协议同时变化时，沿调用链核对需要配套升级的端。安装助手有独立版本，内置四个包的版本另行核对。

## 代码与验证入口

| 改动位置 | 负责内容 | 就近验证 |
| --- | --- | --- |
| `android/app` | 品牌小组件、车况、授权、语音、蓝牙钥匙、穿戴通信 | 在 `android` 下运行 `.\gradlew.bat :app:testDebugUnitTest :app:lintDebug` |
| `android/watch`、`android/shared` | 原生 Watch 界面和协议，手机与 Watch 共用的外观代码 | 在 `android` 下运行 `.\gradlew.bat :watch:testDebugUnitTest :watch:lintDebug`。共享代码也跑手机端检查 |
| `band/src`、`band/test` | Vela 完整版、Lite 界面与消息处理 | 在 `band` 下安装锁定依赖，依次运行 `npm run build`、`npm run build:lite`，再执行目标分支 `scripts/build.ps1` 列出的 Node 测试。测试会读取编译产物 |
| `android/installer` | 本地与在线选包、Vela 安装、Watch 无线 ADB | 从仓库根运行 `.\scripts\build-installer.ps1 -PackageDirectory <配套包目录>`，脚本调用助手自己的 Gradle 工程 |

全套手机和穿戴构建从仓库根运行 `.\scripts\build.ps1`。新工作树的 SDK、签名和环境准备见[开发说明](docs/development.md)。需要覆盖升级时，用已发布包比对应用 ID、versionCode 和签名证书，同时保留原数据验证设置与授权迁移。

## 项目技能

表中的链接指向当前工作树的技能文件。若本机也装有同名个人技能，按表中的链接读取项目版。

| 遇到的问题 | 技能 |
| --- | --- |
| 哪些工作树还有改动、穿戴修复是否已进主干、哪些分支具备清理条件 | [工作树核对](.agents/skills/pocket-car-worktrees/SKILL.md) |
| 出试装包、仅发手机或穿戴端、更新安装助手、同步官网及镜像 | [构建与发布](.agents/skills/pocket-car-release/SKILL.md) |
| 接入品牌官方小组件、按钮显示未知、升级后车控授权丢失 | [品牌小组件与授权](.agents/skills/pocket-car-widget/SKILL.md) |
| 蓝牙钥匙在时段外扫描、关闭功能后手机仍有后台耗电 | [手机后台耗电](.agents/skills/pocket-car-phone-power/SKILL.md) |
| 穿戴包已装好却连不上、Watch 与 Vela 自动识别、在线主题同步停住 | [穿戴连接与同步](.agents/skills/pocket-car-wear-sync/SKILL.md) |
| 圆表或方屏首开闪动、Lite 裁切、亮屏恢复或息屏退出 | [穿戴界面回归](.agents/skills/pocket-car-wear-ui/SKILL.md) |
| 助手选错普通版或 Lite、本地安装包识别、安装回执或无线配对异常 | [穿戴安装排障](.agents/skills/pocket-car-installer/SKILL.md) |
| 为新的手表型号判断平台、验证包格式并制作适配预览 | [新手表平台适配](.agents/skills/pocket-car-wear-port/SKILL.md) |

## 交付与验证

- 交付时写清端、版本、包类型和验证设备。模拟器覆盖安装、设备安装回执、手机与穿戴通信、官方组件回读和实车动作各有独立证据。只有模拟器或日志时，把真机待确认的现象写具体。
- 车控方向和确认逻辑用测试卡片或模拟消息覆盖，特别检查取消、超时、重复请求和方向不明确的情况。实际车辆结果以车主在安全环境下的观察为准。参见[参与开发](CONTRIBUTING.md)和[兼容性说明](docs/compatibility.md)。
- 日志与截图先移除 VIN、车牌、位置、设备地址和密钥。签名材料、本地诊断原件、厂商 SDK 及安装包按仓库规则保存在源码之外。参见[安全说明](SECURITY.md)和[第三方说明](THIRD_PARTY_NOTICES.md)。
