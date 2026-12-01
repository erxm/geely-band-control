---
name: pocket-car-wear-ui
description: 修改和回归腕上车控 Watch 与 Vela 的首屏、主题、图标、圆方屏及 Lite 布局、亮屏恢复或息屏退出。
---

# 穿戴界面回归

先定型号、屏形、包、单屏或双屏，以及反馈出现的时刻。同一设备的 Watch APK 和 Vela RPK 有各自的界面实现。用户只要求某种屏形时，定位它共用的布局分支和相邻屏形的回归面。

- Watch 从 `WatchActivity.java` 与 `android/shared` 找外观和状态。Vela 从 `band/src/common/garage-page.js`、`band/src/pages/garage/index.ux` 和 `lite.ux` 查。Lite 构建会将 `lite.ux` 放入独立输入目录并裁剪资源，实际入口以 `band/scripts/build-lite.cjs` 为准。
- 首开闪动按缓存首帧、设备尺寸或布局就绪、握手主题、实时车况、退出重进观察。分别检查无缓存和离线有缓存的情况。核对当前系统时间和最后车况更新时间各自的来源。
- 改单屏或视觉主题时，检查目标屏形的背景边缘、可点区域、设置入口和文字裁切，并覆盖日景与夜景。息屏后仍停在应用时，分别观察页面隐藏、通信轮询、退出请求和抬腕恢复，再离线重测，判断接收手机数据是否为复现条件。记清用户设的是固件回表盘还是应用内息屏退出。
- Vela 先构建完整和 Lite，再跑该分支 `scripts/build.ps1` 中的 Node 测试。Watch 使用 `:watch:testDebugUnitTest`、`:watch:lintDebug`。交付截图标注设备或模拟器、尺寸、包和触发状态。若改的是在线主题传输，使用[穿戴连接与同步](../pocket-car-wear-sync/SKILL.md)核对回报。
