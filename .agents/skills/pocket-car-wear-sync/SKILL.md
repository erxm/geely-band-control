---
name: pocket-car-wear-sync
description: 排查口袋车控与已安装腕上车控的 Vela 或 Watch 通道、首次连接、断线恢复、车况消息与在线主题同步进度。
---

# 穿戴连接与主题同步

先记手机版本、穿戴型号、实际安装的包和复现操作。有些型号能装不同包。设备名相同，APK 和 RPK 的通信链路也可能不同。

| 已安装包 | 手机侧入口 | 先取哪一步证据 |
| --- | --- | --- |
| 完整或 Lite RPK | `WearLink`、`XiaomiLink` | 小米运动健康的设备通信授权、发现目标设备、已安装 RPK、穿戴应用发来的首条消息 |
| Watch APK | `WearLink`、`BluetoothWatchLink` | 已配对、附近设备权限、Watch 打开应用后建立 SPP 连接、收到应用协议消息 |

- 若报告「已配对但未连上」，按发现、通道建立、收到握手、收到车况逐步查。助手的安装回执只能确认安装结果。检查手机的通信开关与实际连接模式。带自动识别的版本从 `WearDiscovery` 和 `WearDiscoveryTest` 查首次探测、已记住的 Watch、断连恢复以及同时存在 Vela 的分支。
- 若手机显示已连接但表上一直载入，按同一设备会话跟踪 `BandMessage`、Watch 协议解析或 `band/src/common/garage-page.js`。分别测试首次没有缓存、已有缓存、空回包、超时与重连。用握手和车况刷新重放即可检查数据链路。
- 若卡在在线主题，先核对手机选中的是手机主题还是穿戴主题，目标穿戴设备是否跟随手机。支持在线主题的分支从手机的 `OnlineThemes`、`WearThemeSyncStatus`、共享层 `WearThemeSync` 和 Vela 的 `band/src/common/online-theme.js` 追踪。按同一设备会话与主题 token 对照请求、分片进度、日夜资源就绪和设备应用回报。Watch 与完整版需验证两张图，Lite 验证配色。断线或切换主题时检查旧回包归属，并确认失败期间保留了原主题。
- 手机端的「已应用」依据匹配主题的设备回报。分别记录只支持旧协议、本机独立主题、Lite 配色成功、多设备中仅一台失败等结果。可用 `WearThemeSyncStatusTest`、`WatchProtocolTest` 及编译后的 Vela 测试重放连接和回报。交付结论写明最后收到的消息、首个缺失信号、使用的设备或模拟环境。
