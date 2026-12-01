---
name: pocket-car-release
description: 为口袋车控、腕上车控或车控安装助手构建试装包，按变更端发布，或把已发布版本同步到镜像和官网。
---

# 构建与发布

**先认清交付内容。** 用目标分支的 `docs/development.md`、构建脚本和 Git 标签确认组件。看 `android/app/build.gradle`、`android/watch/build.gradle`、`band/src/manifest.json` 和 `android/installer/build.gradle` 中各自的版本。改动涉及 Vela 时一并核对 npm 包和锁文件。若需求指向另一个工作树里的修改，用[工作树核对](../pocket-car-worktrees/SKILL.md)确认它们进入了待构建源码。

| 本次交付 | 使用的标签 | 应核对的资产 |
| --- | --- | --- |
| 手机和穿戴配套 | `vX.Y.Z` | 手机 APK、Watch APK、Vela 完整版和 Lite RPK |
| 仅手机 | `phone-vX.Y.Z` | 手机 APK |
| 仅穿戴 | `wear-vX.Y.Z` | 本次变更并发布的 Watch APK、完整版或 Lite RPK，逐包确认 |
| 独立安装助手 | `installer-vX.Y.Z` | 安装助手 APK 以及包内记录的四个配套包 |

**本地试装。** 仓库根的 `.\scripts\build.ps1` 做 Android 单测、lint 和 Vela 双构建回归。只交付单端也可以使用对应模块任务。构建脚本的 `artifacts/v…` 目录名取自 Vela manifest，单端版本以最终包元数据为准。保留上次试装包，使用单独的输出目录交付。需要可选 RPK 图标时使用 `-IncludeVelaIconVariants`。

- 预期覆盖升级时，构建前接入维护者用于该应用的签名，构建后比对包 ID、versionCode 和签名证书摘要。手机与 Vela 的通信要求同包名同签名。新工作树首次准备环境会生成开发签名。
- 助手使用 `.\scripts\build-installer.ps1 -PackageDirectory <四个配套包所在目录>`。按目标提交的 `android/installer/build.gradle` 校验输入组合和包内清单。可在线更新的版本、助手内置版本、设备已装版本分别记录。

**正式发布与回读。** 按用户指定的发布范围创建对应标签并核对指向、Release 状态、实际上传资产及 SHA-256。GitHub 的 Latest 供配套版使用，单端与助手沿各自的标签发布。发现同名标签或资产内容不一致时先辨明版本归属。

- `scripts/publish-cf-pages.ps1` 生成下载镜像文件。部署参数和需要保留的历史标签取自目标提交的 `.github/workflows/release-cf.yml`。生成镜像、工作流成功、线上文件可下载是三个可各自核实的结果。
- 按目标版本回读 `car.otrong.com` 的 `/latest.json`（配套）、`/updates/latest.json`（按资产选端）和 `/installer/latest.json`（助手）。老标签可用的清单取决于当时的实现。逐件从变更的下载入口取回文件，与 Release 的 SHA-256 比对。
- 展示官网 `otrong.com` 由独立仓库维护。同步任务涉及官网时，核对下载页的设备选项、实际指向的包与版本。官网改动遵循该仓库的 `AGENTS.md`。试装交付给本地路径，用户要求上线时再执行对应发布流程。
