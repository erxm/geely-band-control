# 口袋车控模块化与按需加载调研

调研日期为 **2026-11-29（Asia/Shanghai）**。工作目录为 `D:\zzz\geely-band-control`，仓库现址为 `https://github.com/zjs215/pocket-car-control.git`，调研时名为 `geely-band-control`。执行 `git fetch origin` 后，`main` 与 `origin/main` 均为 `216a7e065bf962dda3f3d91f20ebed6d94785bb2`，双方各超前 0 提交。该提交标记为 `v0.3.8`。手机 APK、Watch APK、Vela 完整版和 Lite 的源版本及安装助手均为 `0.3.8 / versionCode 58`。项目镜像的 `latest.json` 也指向 `v0.3.8`。GitHub 网页抓取返回旧缓存，直接 API 查询遇到证书吊销检查错误，GitHub Release 资产留待独立核验。调研前工作区有未跟踪的 `docs/brand/` 素材和旧任务的 `final.txt`，跟踪文件干净。 [基线提交](https://github.com/zjs215/pocket-car-control/tree/216a7e065bf962dda3f3d91f20ebed6d94785bb2) · [更新日志](../../CHANGELOG.md) · [项目镜像元数据](https://car.otrong.com/latest.json)

已核对手机端 Manifest、Gradle、Widget 托管、品牌和动作识别、两级应用确认与官方弹层、米家通知、穿戴通信、Watch APK、Vela 完整版与 Lite、安装助手及其分发代码。查阅 README、CHANGELOG、SECURITY、兼容说明、历史调研、测试源码和本地相关分支。版本以 HEAD 的构建声明为准，兼容表里的 0.3.2 是历史记录。 [项目说明](../../README.md) · [兼容性与验证范围](../compatibility.md) · [安全反馈](../../SECURITY.md)

| 证据等级 | 本文用法 |
| --- | --- |
| **已验证（静态）** | 本轮从固定提交、指定分支、Git 或公开元数据核实实现和版本。历史报告中的编译、模拟器和用户反馈沿用其原始范围。 |
| **文档结论** | 厂商官网、SDK、分发政策可证实平台能力或限制。可接性判断是基于这些证据的工程推断。 |
| **待真机验证** | 需用具体地区、型号、ROM、伴侣 App、权限、官方车 App 和车辆验证。本轮只做静态调查。公开资料不足的地方注明缺口。 |

**推荐先在现有直装 APK 内做静态模块注册、按需初始化和本地开关。** 手机保留兼容老用户的单一包名，穿戴继续按平台独立分发。重型、低覆盖率 SDK 经验证后可拆成用户单独安装的伴侣小包。先试小布指令的连接测试和 Wear OS Data Layer，逐步开放实测过的低风险能力。手机核心统一处理穿戴确认、语音回手机确认和官方 App 自身确认。

## 1. 现状基线与耦合点

### 已核对的基线

- **品牌。** 一个 Android 手机 APK 内已有四个品牌。无既有配置时内部取银河默认值，首次进入仍有品牌选择。存量银河卡可迁移。首页品牌入口可切换。切换会停止旧宿主监听、撤销允许车控、清理待处理状态与回执、关闭米家语音。每个品牌保留独立卡片绑定。v0.3.8 已按品牌与有效卡片保存「允许车控」，并恢复已开且满足权限条件的穿戴通信，手动停止状态也需保留。 [品牌配置](../../android/app/src/main/java/com/otrong/carcontrol/phone/BrandConfig.java#L8) · [GarageApp](../../android/app/src/main/java/com/otrong/carcontrol/phone/GarageApp.java#L115) · [更新日志](../../CHANGELOG.md)
- **控车。** 用户登录品牌官方 App，授权 `AppWidgetHost` 绑定卡片。伴侣读取托管的 `RemoteViews` 渲染树，定位当前卡片可用槽位。派发调用现有官方按钮的 `View.performClick()`。银河代码能识别或补标车锁、空调、车窗微开、后备箱、寻车、车窗全开、极速升温、极速降温、净化、除霜、哨兵模式 11 项。中号卡同一时刻最多四槽。车锁、车窗和开关类动作要核对当前图标方向。回执「指令已发送」仅代表已转交。最终以官方车况或实车为准。 [官方 Widget Host 文档](https://developer.android.com/develop/ui/views/appwidgets/host) · [银河实施记录](../galaxy-app-1.59.0-widget-integration.md) · [动作派发](../../android/app/src/main/java/com/otrong/carcontrol/phone/GarageApp.java#L760)
- **确认。** 按品牌、已识别动作分别设置穿戴和米家确认，是 **v0.3.6** 引入的。v0.3.7 主要更新 Vela 安装助手的重新配对流程。当前穿戴确认缺省为开，米家确认缺省为关，米家模块总开关缺省为关。穿戴端走 `prepare → execute`，手机票据有效 15 秒。回复显式 `confirmationRequired=false` 时新客户端自动回传 `execute`，票据校验仍执行。米家确认启用时由手机通知或 App 内确认，30 秒过期。既有默认配置可以把语音解锁直接转交官方卡片，本报告提出的新增接入安全默认值见第 5 节。 [更新日志](../../CHANGELOG.md) · [Confirmation](../../android/app/src/main/java/com/otrong/carcontrol/phone/Confirmation.java) · [手环确认](../../band/src/common/garage-page.js#L1934)
- **语音与分发。** 小爱调用用户手工创建的米家场景，米家发手机通知，伴侣才解析和执行。主线通知来源仅 `com.xiaomi.smarthome`。手机一包内置全部品牌与通信代码，另有 Watch APK、Vela 完整版/Lite RPK 和安装助手 APK。Watch 5 APK 运行时走已配对设备的经典蓝牙 SPP，ADB 属于安装路径。RPK 运行时走小米运动健康和 Wearable SDK，安装助手的 Vela 配对通道独立。安装助手支持 GitHub Releases、Cloudflare 镜像、SHA-256 校验与内置离线包。 [米家说明](../../README.md#米家语音直控) · [安装助手](../wear-installer.md) · [小米 Vela 设备通信](https://iot.mi.com/vela/quickapp/zh/features/network/interconnect.html)

| 主线品牌 | 包名与 provider | 槽位、读数、语音范围及证据 |
| --- | --- | --- |
| 银河 Galaxy | `com.geelygalaxy.customer` · `com.geely.galaxy.car.weight.appwidget.WgProviderMiddle` | 四动态槽，共享符号层覆盖上述 11 项。`GARAGE_V1` 包含测试和已列的控车指令，发动机、天窗与独立关窗语音未启用。1.59.0 资源是适配依据，车型和动作覆盖以各车现况为准。 |
| 领克 Lynk | `com.lynkco.customer` · `com.lynkco.vehicle.widget.ListWidgetProvider` | 三个用户可配置槽位。代码兼容四个固定容器，包括隐藏节点。控件描述、图标及车主核对可协助识别。槽位名 `kjck`、`ccqk` 不足以确定车型的动作方向。语音 `LYNKCO_V1` 为测试及车锁、车窗、后备箱三类 toggle，运行时要求唯一目标。 |
| 吉利汽车 Geely Auto | `com.geely.consumer` · `com.geely.consumer.carcontrol.widget.appwidget.Wg_Middle` | **主线已有适配**。3.58.0 官方中号卡资源已核对，代码识别车锁、空调、寻车及总续航、油电百分比、状态和时间。`GEELY_V1` 提供 TEST、LOCK、UNLOCK、CLIMATE、FIND。通风等新映射和车型端到端均待验证。 [吉利汽车 APK 调研](../geely-auto-3.58.0-integration-review.md) |
| 极氪 Zeekr | `com.zeekrlife.mobile` · `com.zeekrlife.vehicle.smallwidget.widgetprovider.ZeekrWidget` | **主线已有官方大卡适配**。四动态槽按当前图标识别，状态含总续航、油电分项、明确的百分比电量、充电提示、时间。已编入车锁、空调、寻车及部分后备箱图标规则。`ZEEKR_V1:TEST` 是当前唯一语音指令。控车方向及车型覆盖待实车。 [极氪适配发布记录](../../CHANGELOG.md#0212) |

### 文件与改动波及面

以下数量按当前修改通常会跨到的代码面估算。

| 耦合点 | 硬编码位置及影响 |
| --- | --- |
| **品牌注册与激活** | `BrandConfig` 封闭枚举和构造分支同时管包名、组件类、hostId、绑定键、槽位、读数、确认节点、命名空间。Manifest `queries` 固定包可见性。`GarageApp.createWidgets/selectBrand` 决定具体宿主并一起清理语音、授权、票据、回执。`MainActivity` 维护品牌选择、图标、绑卡说明与预览。穿戴两端分别维护品牌识别和图像回退。加品牌通常牵连 **6 处以上**，状态/图标特殊时再改解析。 [品牌表](../../android/app/src/main/java/com/otrong/carcontrol/phone/BrandConfig.java) · [Manifest](../../android/app/src/main/AndroidManifest.xml) · [主界面](../../android/app/src/main/java/com/otrong/carcontrol/phone/MainActivity.java) |
| **组件宿主和状态** | `GalaxyWidgets` 共享宿主，同时承载银河、吉利汽车、极氪及部分领克条件。`LynkWidgets` 继承它提供固定容器和识别。`WidgetTree` 混合树遍历、槽位定位和确认识别，`WidgetIcons`、`LynkWidgetIcons` 做图标分类，`WidgetReadings` 解析油电、时间、模板及品牌特例，`VehicleStatus` 序列化给端侧。改资源布局通常跨 **3–5 处**，新字段还会影响协议、Watch 和 Vela。 [宿主](../../android/app/src/main/java/com/otrong/carcontrol/phone/GalaxyWidgets.java) · [领克槽位](../../android/app/src/main/java/com/otrong/carcontrol/phone/LynkWidgets.java) · [图标](../../android/app/src/main/java/com/otrong/carcontrol/phone/WidgetIcons.java) · [读数](../../android/app/src/main/java/com/otrong/carcontrol/phone/WidgetReadings.java) |
| **动作和三层确认** | `CarAction`、`ControlDirection`、`LockControl`、`WindowControl`，加上 `GalaxyWidgets.Target`、图标规则及领克槽位，决定语义和方向。`GarageApp` 一处聚合活跃品牌、授权、实时目标、穿戴票据、米家等待、回执、官方确认和 UI 信号。`MainActivity` 生成确认设置和处理窗，`BandMessage` 及两种端侧协议/UI 再分别识别动作、方向和回退。加一个可远控动作通常涉及 **6 处以上**。 [动作枚举](../../android/app/src/main/java/com/otrong/carcontrol/phone/CarAction.java) · [控制策略](../../android/app/src/main/java/com/otrong/carcontrol/phone/ControlPolicy.java) · [确认流程](../../android/app/src/main/java/com/otrong/carcontrol/phone/GarageApp.java#L694) |
| **米家语音** | Manifest 保留历史通知服务组件别名类 `com.garage.bandcontrol.MiHomeNotificationListener`。实际通知监听绑 `GarageApp` 和当前品牌。`MiHomeVoice` 同时做来源、精确字段匹配、命名空间/动作白名单、30 秒时效及 5 秒动作去重。`GarageApp.onVoiceNotification` 解出目标、检查方向、等待确认或转交。`MainActivity` 写死米家授权、场景引导和命令页。加入口牵连 **4–5 处**，直接扩原类会把新入口与品牌分支继续绑在一起。 [监听器](../../android/app/src/main/java/com/otrong/carcontrol/phone/MiHomeNotificationListener.java) · [指令](../../android/app/src/main/java/com/otrong/carcontrol/phone/MiHomeVoice.java) · [路由](../../android/app/src/main/java/com/otrong/carcontrol/phone/GarageApp.java#L499) |
| **穿戴传输** | `BandService` 是 connectedDevice 前台服务。`WearLink` 固定创建小米和 SPP 两路、合并连接状态及优先级，按节点前缀分流，接收接口仍引用 `XiaomiLink.Receiver`。`XiaomiLink` 管小米节点、授权、监听、重连。`BluetoothWatchLink` 管已配对设备、RFCOMM 和帧。新增通道牵连 **5–6 处**（依赖/Manifest、服务和注册、会话身份、状态 UI、对端实现），业务消息可复用。 [WearLink](../../android/app/src/main/java/com/otrong/carcontrol/phone/WearLink.java) · [XiaomiLink](../../android/app/src/main/java/com/otrong/carcontrol/phone/XiaomiLink.java) · [BluetoothWatchLink](../../android/app/src/main/java/com/otrong/carcontrol/phone/BluetoothWatchLink.java) |
| **Vela RPK / Watch APK** | Vela `band/src/common/garage-page.js` 共享 `system.interconnect`、请求、缓存、确认和布局状态，`snapshot.js`、`index.ux`、`lite.ux` 消费这些数据。Watch 由 `BluetoothPhoneClient`、`WatchFraming`、`WatchProtocol`、`WatchActivity` 各自实现。两端和手机 `BandMessage`/ `GarageApp.withState` 手工约定 JSON v1、动作 ID、方向、回执、图像/图标分块。改共享字段常跨 **4–6 处**，需覆盖 Lite 与完整版以及旧客户端。 [Vela 协议与页面](../../band/src/common/garage-page.js) · [Watch 协议](../../android/watch/src/main/java/com/otrong/carcontrol/watch/WatchProtocol.java) · [手机消息](../../android/app/src/main/java/com/otrong/carcontrol/phone/BandMessage.java) |
| **FetchBridge 核对** | 在 HEAD、相关 OPPO/吉利/极氪分支与 Git 历史提交名中未找到 `FetchBridge` 类、文件或契约。主线实际桥接点是 `BandMessage`/ `WearLink`、Vela `@system.interconnect` 与 Watch RFCOMM。后文的复用结论均指这些可定位入口。若 FetchBridge 指另一个未提供的工作树或外部 SDK，其接口与权限待提供后单独核对。 |
| **构建及升级** | `android/settings.gradle` 声明两个 application 工程，安装助手另有工程。手机 Gradle 直接链接小米 AAR，Vela 用独立工程。 `scripts/build*.ps1`、`BundledPackages`、`InstallPackages` 和镜像清单按当前配套版本组织。独立模块升级会牵连 **4 类**入口（产物、版本守门、发现/安装、发布清单），第一阶段可以沿用同版本出包。 [手机构建](../../android/app/build.gradle) · [安装助手构建](../../android/installer/build.gradle) · [开发说明](../development.md) |

**领克官方弹层是迁移敏感点。** `GarageApp.confirmLynkDispatch` 目前会在同一卡片的新修订、授权有效、标题匹配且在 5 秒窗口内时点击官方弹层的确认按钮。其他情形转手机处理。这个存量特例需要单独做行为对照和迁移评审，新接入不继承代提交能力，也不能把此弹层处理扩到官方设备验证。 [实现](../../android/app/src/main/java/com/otrong/carcontrol/phone/GarageApp.java#L835) · [领克兼容说明](../lynkco/compatibility.md)

## 2. 模块边界与依赖

```text
                                手机设置 / 连接向导 / 确认 UI
                                             │
语音来源 → 语音适配器 ── 操作提议 ─┐           ▼
穿戴 UI ↔ 穿戴传输适配器 ─ 会话消息 ├→ 核心路由、授权、确认、回执、模块生命周期
手机入口 ─────────────────────────┘           │
                                      核心动作与读数契约
                                        ┌────┴────┐
                                  动作组能力包   已选品牌适配器
                                                  │
                                    Widget Host → 品牌官方卡片 → 官方服务
```

核心持有执行权。语音和穿戴提交带来源的动作提议，能力包声明动作、方向、前置条件、展现和最低风险等级，品牌返回当前可用的槽位和读数证据。核心求交集并当场重验，只把获准的目标交给固定的官方组件执行器。模块之间通过契约交互，手机与穿戴共享版本化消息和测试样例。接入新 OEM SDK 时依赖方向指向核心契约。

| 模块与归属 | 对外接口与依赖 | 开关和默认 |
| --- | --- | --- |
| **核心**，手机 APK | `ModuleRegistry` 注册与依赖探测，`TransportRegistry` 管会话、消息边界和断线，`ActionRouter`/ `ConfirmationCoordinator` 管授权、确认、去重和回执。核心还拥有 UI 壳、配置迁移、更新、官方宿主和执行器。依赖 Android 公共 API、基础消息/动作契约。 | 常驻。前台控车授权由用户显式开启。兼容 v0.3.8 的已授权品牌卡和已开通信偏好。 |
| **品牌**，每个车品牌一个手机适配器 | `BrandAdapter` 声明 `brandId`、目标包名/provider、版本与宿主绑定标识、槽位模型、读数单位/时间、确认节点和语音命名空间。`probe/read/resolve` 输出可用性、`VehicleSnapshot`、带品牌/卡片修订的 `ControlTarget`。使用核心的宿主、只读树和状态契约。确认描述可返回待手机处理。 | 四个存量品牌内置。一次只激活当前品牌。首次选品牌，旧银河配置兼容。新候选默认隐藏或标实验，验证后才可激活。 |
| **语音**，每个入口一个手机适配器 | `VoiceAdapter` 提供 `probe/start/stop/parse`、设置说明与确认能力表，归一为含来源、命名空间、动作、方向、时效的 `ControlProposal`。依赖系统通知、助手入口或前台 Activity 其中之一及核心策略。按入口声明需要的权限和数据目的地。 | 米家和新增入口默认关，按来源和品牌授权。现有用户设置迁移。新语音试点只开 TEST 或经审核的低风险入口。 |
| **穿戴**，每个平台两侧各一个适配 | 手机 `WearTransport` 声明 `probe/connect/send/close`、会话标识、时延/消息大小与离线能力。端侧 `WearUi` 渲染状态、待确认卡、回执和断连。依赖相应 SDK 或公开传输。核心负责协议和操作策略。 | 手机开启对应通道并完成配对后接入。Vela/SPP 保持现有默认及恢复逻辑。新通道默认关，是否要求腕上与手机确认由核心策略决定。 |
| **能力包**，动作组或只读功能 | `CapabilityPack` 提供稳定动作 ID、允许方向、UI 元数据、最小证据、权限/风险以及适用入口。依赖当前品牌的能力声明、实时目标、状态新鲜度和安全策略。建议按访问（锁/窗/尾门）、舒适（空调及加热等）、寻车、安全模式、只读状态/刷新编组。 | 存量能力按当前品牌已识别槽位展示，新动作默认关。只读能力可随已绑定品牌启用，独立的订阅、自动化、行程等需单独同意。 |

核心给外部接口的是有范围的能力句柄和结构化数据。原始 `View`、官方确认按钮、用户凭据和跨品牌数据留在手机执行器。模块可以表达“必须确认”或“平台不支持腕上确认”。策略的最低确认级别固定由核心决定。应用内静态模块与 Play split 共享 UID，接口隔离需要代码审查和测试。第三方可执行代码进入同一进程则拥有宿主权限，不能靠上述接口限制。

## 3. 按需加载机制对比

| 机制 | 首包与磁盘 | 单模块升级与版本兼容 | 离线、回滚和维护成本 | 现有路线与应用市场 |
| --- | --- | --- | --- | --- |
| **静态模块 + 配置驱动懒初始化** | 代码与资源仍在 APK，减启动、常驻和授权请求。可先削减重复素材及读取时才加载 SDK。安装包收益需量测。 | APK 整包升级，核心与内置模块同批发布。端侧消息单独作版本协商。已审核的功能可用本地开关或签名的限制清单控制。 | 已内置功能可离线初始化。可立即关闭出错模块、恢复上次有效配置。修复 APK 用更高版本发出。开发和发布成本低。 | 与 GitHub Releases/镜像/离线安装助手相容。商店版仍需申报各用途，并确保审核人员能访问发布态功能。 |
| **Android Dynamic Feature（Play Feature Delivery）** | 同一 AAB 拆 base 和 feature split。首次下载可省未选模块，装后占用仍增加。 | 运行时可按需安装某个 split。发布与升级仍随同一 AAB 应用版本和签名，模块不能任意跨基包版本独立推送。 | 首次取模块依赖渠道网络和资格。已安装时可本地使用。`deferredUninstall` 为延后清理，立即停用需应用内开关。测试切换、异常与回退构建成本中高。 | 适合通过 Play 发布和有对应服务的设备。GitHub 直接装手机 APK 的用户不能假定具备 Play 按需资格。可另给直装完整 APK，或评估手工 split 安装器，后者需维护多包安装和验证链。小米/华为的等价分发、审批需分别证实。 |
| **应用内 Dex/APK 插件加载** | 基包可小，下载后需存储插件及运行时缓存。 | 理论可单模块升级，实际上要维护 Android 版本、宿主 API、资源、ABI、权限与 ClassLoader 兼容。插件和宿主同进程时共享权限。 | 已验证插件可离线，更新或吊销依赖目录元数据。装错、签名被盗与混版的安全回滚难。测试和维护成本最高。 | GitHub 可托管制品，分发签名无从替代宿主隔离。Play 禁止商店外动态执行代码和自更新，华为有明确限制，小米将违规热更新列入风控。车控核心不采用该机制。 |
| **独立小包 / 多 APK** | 手机保留核心。低覆盖率 SDK 留在可选独立 app，按渠道和外设提供穿戴包。活动设备只装所选包，重复基础代码与安装操作有成本。 | 独立 applicationId 的小包可各自升级。必须声明核心 API、签名、协议范围和数据 schema。相同 applicationId 的多个风味是互斥整包版本。 | 已安装包可离线通信，随时关闭绑定，回退可恢复到基础功能。生产 APK 纠错用高版本覆盖。Android 进程隔离、签名权限和 IPC 测试增加中高成本。 | GitHub、镜像、厂商穿戴市场可各自分发。商店场景用合适渠道发独立包及用户主动安装。避免在商店版复用直装助手的自行更新路径。 |

Google Play 要求经 Play 做自更新，且限制从商店外下载 DEX、JAR、SO 等可执行代码。`REQUEST_INSTALL_PACKAGES` 属于受限用途，用户主动安装也要满足对应产品类别和审核。小米明确审查违规热更新及审核后通过服务端打开违规内容。华为应用提交规范 3.13 限制绕过其审核的自更新和下载改变应用功能的代码。由原 APK 内已送审功能切换开关时也需在提交材料说明，实际渠道接受程度待审。 [Play Feature Delivery](https://developer.android.com/guide/playcore/feature-delivery/on-demand) · [Play 执行代码规则](https://support.google.com/googleplay/android-developer/answer/16559646) · [Play 安装权限](https://support.google.com/googleplay/android-developer/answer/12085295) · [小米热更新审查](https://dev.mi.com/distribute/risk-app-review.html) · [小米应用审核](https://dev.mi.com/xiaomihyperos/documentation/detail?pId=1080) · [华为应用提交规范](https://developer.huawei.com/consumer/cn/doc/doccenter-submission/50104/)

- **主方案。** 保留 GitHub/镜像整包，以编译期注册表、依赖探测和按需初始化实现手机模块化。开关先存本地，后续有运营需求时可增加签名的兼容/撤销清单。它只能收紧可用范围，开启仍要求已审核、核心支持和用户同意。对照 APK 下载/安装体积、冷启动、空闲内存、日常唤醒、各通道耗电，决定是否值得拆包。
- **备选。** 某个低覆盖率、体积明显或许可要求隔离的 SDK，且有正式分发渠道、稳定的兼容矩阵和独立维护能力时，评估签名独立伴侣小包。使用显式 Binder/IPC、签名权限和调用方包证书验证，权限仅限转发提议、配对及状态。核心始终在手机。穿戴专用程序按厂商分发，本身可以独立升级。
- **切到 Play Dynamic Feature 的条件。** 产品有明确的 GMS/Google Play 用户群、接受按两个渠道维护构建与测试，且体积测量表明按需下载有足够收益。先决定 Play App Signing 与当前签名连续性，特别是 Vela 跨端同签名和 Wear OS 包名/签名一致的要求。已有直装 APK 的覆盖安装以及 Play 端转回直装的签名可行性需要实测。 [Android App Bundle FAQ](https://developer.android.com/guide/app-bundle/faq) · [Play App Signing](https://developer.android.com/studio/publish/app-signing)

离线指标针对模块初始化和手机—穿戴通信。官方车辆服务能否离线操作取决于品牌提供的能力与车辆、账号和网络状态。

## 4. 加载、兼容与生命周期

| 环节 | 设计 |
| --- | --- |
| **发现** | 核心内置签名随 APK 的模块清单，包含稳定 ID、模块版本、平台、依赖、核心 API、线协议、数据 schema、权限、默认开关与分发来源。检查 ROM/机型、所需 App/组件、SDK 连接可用性和签名。已知 Android 包按需声明 `queries`，保持最小包可见性。单包按注册表发现，独立小包按包管理器和显式允许名单发现。 [包可见性](https://developer.android.com/training/package-visibility/declaring) |
| **选用** | 首次打开仍先选车辆品牌并绑定卡片。语音、穿戴在设置分别显示「可用 / 缺权限 / 需安装 / 不兼容 / 已停用」及适用型号。只有用户打开对应模块才初始化通道并请求权限。操作前显示 SDK 目的地、安装来源、所需流量与大小（下载和安装空间分列），移动网络安装先确认，提供取消和 Wi-Fi 等待。 |
| **下载和验证** | 主方案无单独可执行模块下载。未来独立包由用户选渠道安装。GitHub/镜像的文件先按签名目录校验文件名、长度、SHA-256、平台、包名、版本与最大尺寸。目录用独立的发布私钥签名，内置可信公钥并预留密钥轮换，限制来源和有效期。摘要仅验证完整性，APK 由包管理器验证签名，核心复核允许的发布证书/签署沿革。RPK 或厂商包使用对应平台验证，未知签名拒绝。现有 `SHA256SUMS.txt` 可提供历史完整性检查。签名目录为拟新增设计。 [安装助手设计](../wear-installer.md) · [Android 签名](https://developer.android.com/studio/publish/app-signing) |
| **安装、启用** | 下载走有界暂存，校验后才交给系统安装界面或市场。安装完成重新探测。依赖满足、权限有据、设备绑定明确且用户同意后，原子登记到对应品牌/设备的激活状态。新版本切换以配置事务和会话代次区分，旧回调不能恢复配置或执行命令。未知功能、卡片或版本先进入只读或停止相应入口。 |
| **失败与回退** | 安装失败保留当前可用模块，显示明确原因。运行异常失效当前会话，撤销待确认和可执行票据，退回本机只读页或引导官方 App。重新启用必须重新取状态和意图，过期请求和未知执行结果不自动重放。配置可回退上个有效快照。Android 已安装版本用兼容的更高版本修复。签名不符、依赖失配和风险撤销直接停用。 |
| **卸载和清理** | 停止监听、前台任务及重连，撤销该通道绑定、本机确认票据、缓存与下载。无其他语音来源使用通知监听时，提示用户在系统设置撤回。厂商授权由其官方管理入口撤销。静态模块释放内存、保留 APK 文件，独立包由用户卸载，Play split 用延后卸载。品牌解绑只处理选中的宿主卡及其权限记录，保留其他品牌和主题。 |

**兼容表的示例**（拟新增设计，版本是契约示意）。

| 注册对象 | 模块/API 守门 | 设备协议与降级 |
| --- | --- | --- |
| 内置四品牌、米家、Vela/SPP 旧适配 | 随核心 APK 同版发布，迁移原 `garage` 偏好、品牌 hostId、卡片 ID、确认键和手动停用记录。 | 保留 v1 解析和既有能力标记。旧端缺确认标志时按需要确认处理。旧端无法表示的品牌、动作或方向不下发可执行目标。 |
| 新 Wear OS 配套包 1.x | 例为核心契约 `[1,2)`、端侧协议 2、同包名与证书、通过配对授权。 | `hello` 提交协议范围、支持的确认界面及特性。双方选交集。无交集显示升级提示，独立于车控授权。 |
| 签名目录与独立 SDK 小包 1.x | 例为核心契约 `[1,2)`、已审核的依赖/数据 schema 与证书。配置记录本地最高接受的目录序号，防止降级重放。 | 只接受兼容范围内已登记模块。在线获取失败时若缓存仍在有效期可用，本地授权和失效策略继续生效。 |

## 5. 安全、数据和确认红线

- **官方边界。** 车主先登录官方 App，使用官方公布入口或授权托管的正式小组件。保留品牌自己的校验、确认弹层和解锁要求。禁止破解、绕过官方确认、冒充官方、索取官方凭据、代按指纹/密码、通过通用 UI Agent 或无障碍点击官方安全界面，以及用户数据变现。保留「非官方辅助工具」说明。 [项目说明](../../README.md) · [安全反馈](../../SECURITY.md)
- **穿戴确认。** 核心拥有风险分级和票据。会话绑定配对设备，票据绑定来源、品牌、车辆/卡片、槽位、方向、修订与过期时间，只消费一次。发送、到达、佩戴或屏幕亮起均无权代表确认。新通道的敏感动作显示具体车和动作，交给腕上显式确认加手机核准，或者直接回手机，要求官方的系统级验证时由用户在官方界面完成。
- **语音确认。** 所有新增来源默认关。试点仅 TEST 或打开手机页面。解锁、开窗、开尾门及方向不明的 toggle 至少要求手机前台确认，锁屏时先经系统解锁。识别不出动作或方向时拒绝。只有已验证的低风险动作才可由用户逐动作显式开启直达。语音指令和声纹属于触发凭据，手机核准由核心依据自己的授权与界面产生。
- **官方二次确认。** 品牌适配器可报告需要官方确认并指明原始界面。新模块没有执行官方确认的接口，用户通过手机进入官方界面处理。P0 做存量行为对照时将领克已存在的同卡、短窗代提交单独封在旧入口。进入新语音/穿戴通道前，相关敏感动作一律走手机和官方确认。存量米家默认与领克例外如何迁移由第 10 节决策，新增代码不得扩大例外。 [现有领克确认实现](../../android/app/src/main/java/com/otrong/carcontrol/phone/GarageApp.java#L835)
- **来源和失败。** 通知监听经用户授予，虽然系统可能交付其他 App 通知，业务仅匹配允许的来源、完整命令和当前品牌，事件原文不持久化。插件回调或 App Link 也需限来源、限速、限时。来源不可验证时只能打开确认页，无可执行票据。Android 后台使用用户点击通知的方式进入确认。通知被禁止时只在应用内显示，过期后重新发起。连接恢复和重复请求只配送已有结果。确认过后目标状态变化、账号退出、卸载、撤权或换车均失效。 [Android 后台 Activity 安全](https://developer.android.com/guide/components/activities/secure-bal) · [Android 受限设置](https://support.google.com/android/answer/12623953)
- **权限和数据分区。** 每个模块登记权限、目的、保留期、流向与撤回办法。请求仅携带最小动作或状态摘要，精确位置、VIN、车牌、账号令牌、原始语音或通知全量不经桥接。车况先按已授权的车辆/绑定分区，日志默认本机脱敏。有厂商云或审核所需的处理时，在启用前展示其目的和数据类别。安装/配对权限和控车权限分别授予。 [Google Play 用户数据规则](https://support.google.com/googleplay/android-developer/answer/10144311)

接口上，`submit(proposal, sourceSession)` 由核心归因、校验并返回只读结果、待确认请求或拒绝。腕上交互用同一设备会话提交一次明确选择，手机确认由核心界面生成。核心汇总这些证据后在内部生成不可由模块构造的 `AuthorizedTarget`，由执行器重新比对目标后才派发。官方要求确认时返回 `NeedsOfficialUserAction` 和手机入口，核心状态机停在该环节，直到用户完成官方步骤或主动取消。以端侧发来的布尔值直接判定已确认、用模块设置降低最低确认级别、复用失效票据，均属于验收中的拦截用例。

## 6. 安卓系统语音入口

**可接**表示已有主线入口，或有与本项目相容的公开端到端接口。**有条件可接**表示有官方入口或本地原型，需满足审批、运行环境或完成特定验证。**目前不可接**表示在指定平台上还缺可用的公开接入链路。某些系统支持语音打开 App，属于手机手动入口。递交具体动作需要另有可信的派发契约。

下表的延迟是按链路作出的判断。验证时按型号与 ROM 记录唤醒至入站、入站至手机确认/已派发、派发至官方状态变化，分别测前后台、锁屏、系统省电、丢网、拒权和重复触发。所有新增入口统一采用第 5 节的敏感动作策略，平台宣称支持免解锁唤醒时也适用。可归因的请求失败可转手机核对。无法确认来源、方向或对象的请求只提供手动打开入口。

| 入口与结论 | 触发、权限、用户操作及数据 | 直达边界、延迟与回退 | 分发或审核依据 |
| --- | --- | --- | --- |
| **米家 / 小爱 · 可接（现有基准）** | 用户给口袋车控通知使用权，打开米家语音开关，创建「发送手机通知」场景。小爱唤醒、识别场景由小米侧处理，伴侣使用本机接收的匹配指令与通知时间。 | 已有静态可追踪的直达路径，取决于场景下发、通知投递、后台监听和官方卡片。失权、过期、重复及目标不符时拦截。手机内可待确认。现有解锁缺省与新增红线的差异见第 5 节。 | 主线直装不要求上架。米家和小爱按当地可用版本配置。若上商店，需要披露通知使用权和它的用途。 [项目米家引导](../../README.md#米家语音直控) · [Android 通知监听](https://developer.android.com/reference/android/service/notification/NotificationListenerService) |
| **华为小艺 · 当前 Android APK 目前不可接 / 原生 HarmonyOS 有条件可接** | 小艺支持应用基本操控。HarmonyOS 原生 Intents Kit 有语音技能调用，需以应用/元服务内能力注册、在 AppGallery Connect 和小艺平台申请、调试和审核。用户启用小艺并同意其权限，语音意图经平台调度。新原生端应只暴露允许的提议或页面入口。 | 公开资料能证明原生意图触发。未找到 EMUI/兼容安卓机型可把自定义车控动作安全交给当前 APK 的通用公开契约。旧机先走语音打开 App、手机确认。原生链路需另评估手机宿主替代、登录/分发和网络，延迟含小艺识别、调度及官方操作。解锁转手机/官方验证。 | 原生路线涉及华为生态的能力申请和分发检查，个人主体资格、适用 OS 与安全类目可用性需确认。通用 HAG/历史教程不足以证明当前安卓通道。 [基本操控](https://consumer.huawei.com/cn/support/content/zh-cn16013044/) · [Intents Kit](https://developer.huawei.com/consumer/cn/doc/HarmonyOS-Guides/intents-introduction/) · [智慧分发配置](https://developer.huawei.com/consumer/cn/doc/harmonyos-guides-V13/intents-kit-listing-configuration-V13/) |
| **OPPO 小布 / Breeno · 有条件可接，建议首试** | 先核对目标 ColorOS 上能否用语音触发用户创建的指令，以及是否能发固定文本通知。本地分支 `e59e800` 有 `com.coloros.shortcuts` 候选和解析原型。用户自行建场景、开小布及通知使用权。伴侣仅消费匹配字段。厂商处理语音，需读小布隐私政策。另有历史技能平台可申请，技能与手机执行之间仍需证明交接契约。 | 若语音→指令→通知能稳定复现，可以先关车控权限跑 TEST，再验证低风险动作。通知是否带原文、来源是否稳定、锁屏/后台到达与 OTA 行为待实机。投递迟到就丢弃，回退打开手机。解锁由手机确认。 | 用户本机的通知原型无需先登记为公开技能，直装的通知授权受 Android/ROM 限制。公开技能的目标地区、类目准入和当前审核入口未证实。 [OPPO 小布使用说明](https://www.coloros.com/article/A00000051/) · [小布技能平台](https://open.oppomobile.com/bbs/forum.php?action=printable&mod=viewthread&tid=4815) · [小布隐私政策](https://xiaobu.coloros.com/protocol/privacy.html) · [原型提交](https://github.com/zjs215/pocket-car-control/commit/e59e800) |
| **vivo Jovi / 蓝心小V（含相应 iQOO） · 有条件可接** | vivo 的 Jovi/小V 说明覆盖唤醒和若干系统快捷命令。历史分支用 Android 动态/桌面固定捷径接「一键指令/教学录制」候选。先由用户启用小V、绑定可选的口袋车控确认页，使用快捷方式无需口袋车控录音或通知监听。厂商侧会处理其助手输入。 | 未找到把第三方车控动作或可信参数直接交给当前 APK 的通用公开接口。需验证具体 OriginOS、地区、语言能否从手机首页入口进一步指定应用内捷径。录制/前台拉起受系统和 UI 变化影响，只允许打开确认页，解锁需手机和官方确认。 | 桌面捷径本身不依赖应用市场。公开技能、车控类目和是否要求 V-Appstore 上架未找到公开承诺，蓝心 API 门户不能作为手机语音派发凭据。 [vivo Jovi 唤醒](https://kefu.vivo.com.cn/robot/imgmsgData/fd48da2a6d534c0c843b8046c18cce42/index_1.html) · [vivo 快捷命令说明](https://www.vivo.com.cn/vivo/twsair/) · [蓝心智能开放平台](https://aitools.vivo.com.cn/docs) · [本地原型提交](https://github.com/zjs215/pocket-car-control/commit/88bbb68) |
| **荣耀 YOYO · 有条件可接** | MagicOS 10+ 的官方文档公布 YOYO 自定义技能。开发者在平台配置并发布，用户启用 YOYO 语音与技能。先验证能否批准受限参数、打开我方确认页。智能体侧可能处理意图。另有分支的「荣耀智慧空间通知」或前台捷径候选，分别需要用户建场景和通知使用权，或选择捷径。 | 官方技能存在，但本地 APK 动作交接、车控类别的接受与地域待验证。云端技能增加网络和审核依赖，通知路径还依赖后台投递。新接入只信任最小来源及参数。无法验证时用户自行打开，解锁回手机。用户录制或 GUI 自动执行不用于操作安全界面。 | YOYO 技能有平台发布流程。是否同时要上架荣耀应用市场、对该类设备与意图的权限要求未证实。荣耀智慧空间方案保持候选。 [荣耀意图白皮书](https://developer.honor.com/cn/docs/white_paper/guides/introduction) · [技能接入](https://developer.honor.com/en/doc/guides/101776) · [技能管理](https://developer.honor.com/en/doc/guides/101775) |
| **三星 Bixby · 有条件可接** | 两个入口。较旧设备可由用户建 Quick Commands。三星说明 Galaxy S25 等 One UI 7/Bixby 3.0 上由 Modes and Routines 的 Ask Bixby 替代。用户登录并启用 Bixby、建例程，候选是打开口袋车控。开发者也可用 Capsule 做技能并申请 Marketplace，技能经三星服务处理。 | 例程打开 App 可做前台回退。自定义动作参数、安全本机回调、语言/地区兼容及锁屏可用性需真机确认。多步例程和云技能的延迟相对依赖系统/网络。收到模糊匹配不重试控车，解锁转手机。 | 自建例程没有技能市场发布动作。公开 Capsule 有测试和提交审核。本项目/地区是否能使用以及手机 APK 是否须额外上架 Galaxy Store 未证实。 [Quick Commands](https://www.samsung.com/us/support/answer/ANS10001392/) · [One UI 7 替代](https://www.samsung.com/ae/support/mobile-devices/why-is-bixby-quick-commands-not-working-and-why-have-the-feature-menus-disappeared/) · [Capsule 提交](https://bixbydevelopers.com/dev/docs/dev-guide/developers/deploying.can-submission) |
| **Google Assistant · 有条件可接** | App Actions 在 `shortcuts.xml` 注册 capability。BII `OPEN_APP_FEATURE` 可拉起功能 Activity。自定义意图仅 en-US，BII 也要查各自语言列表，当前该入口列表未列简体中文。用户用受支持 Assistant/语言。开发者准备 Play 工件与 App Actions 审核。Google 侧解析，入口只收白名单参数。 | 有公开的语音直达功能页能力。直接控制取决于审核、具体 intent 和核心风险策略，试点仅进入前台确认页。网络、Assistant 与语言不匹配时退回手动捷径，解锁需手机。传统 `actions.xml` 方案已进入弃用流程。 | 测试可用预览。正式 App Actions 要求应用在 Google Play 发布并审核，单用 GitHub APK 不满足文档前提。 [App Actions 接入](https://developer.android.com/develop/devices/assistant/get-started) · [Open app feature](https://developer.android.com/reference/app-actions/built-in-intents/common/open-app-feature) · [自定义意图](https://developer.android.com/develop/devices/assistant/custom-intents) |
| **Google Gemini · 目前不可接（可语音打开 App）** | Google 官方的 Device assistance 可打开 App、网页和设置等，并有 Connected Apps。用户选择 Gemini、开必要的设备辅助能力。说话由 Google App/服务处理。 | 未找到普通安卓第三方 App 从 Gemini 收到任意已注册车控请求的通用合约。Assistant App Actions 的兼容性需单独证明。打开 App 后以手机手动确认为回退，解锁保留官方验证。语言、地区、账户、版本与联网影响可用性。 | 基础打开应用按 Gemini 支持范围。公开第三方车控接入、上架及审核路径未证实。 [Gemini Device assistance](https://support.google.com/gemini/answer/15235441?hl=en) · [Connected Apps](https://support.google.com/gemini/answer/13695044?hl=en) |
| **其他安卓 · 一加国行有条件可接 / Moto AI / 真我等候选目前不可接** | 一加有 ColorOS 和小布机型，可测试与 OPPO 相同的用户快捷指令。独立核对来源包和 ROM。Moto 官方有语音/按键等 AI 入口。Moto AI、真我等 ROM 的通用第三方车控动作契约未找到公开资料。用户自行开系统助手，伴侣试点只读允许的事件或打开页。 | 一加要验证通知或可靠前台捷径才谈直达。其他品牌在仅能语音打开应用时由用户选车和确认，厂商识别与设备路径构成延迟，敏感动作统一手机确认。 | 区分国行、国际版与账户地区。用户自建捷径无额外技能上架前提。专有技能、车控栏目、应用市场条件有待厂商确认。 [一加国行小布说明](https://service.oneplus.com/content/dam/support/user-manuals/cn/OnePlus%209%20Pro%20User%20Manual_CN.pdf) · [Moto AI 官方设置](https://en-us.support.motorola.com/app/answers/detail/a_id/190398/~/set-up-moto-ai) |

`feat/oppo-breeno-voice` 与主线相差 37（主线侧）/2（分支侧）提交。它记录小布、荣耀及 vivo 捷径的思路和测试源码，主线目前只注册米家。试点应复用证据和适配思路，在通用契约下重新核对来源、权限和确认。若小布语音在目标 ROM 上只能启动界面，P1 仍可用前台 TEST/确认页验收接口，通知直达继续标待验证。 [历史分支](https://github.com/zjs215/pocket-car-control/tree/feat/oppo-breeno-voice)

## 7. 穿戴平台评估

各候选的实现入口和分发表述来自厂商文档。当前仓库没有接入这些通道，设备组合的配对、后台接收、卸腕/锁屏确认和回执均需真机验证。下表的「可接」指有完整公开传输和应用形态，可以进入实现试点。手机仍需安装口袋车控并完成本机车控授权。优先交互是只读状态卡 → 进入应用 → 明确的车、动作与确认 → 手机/官方确认 → 回执。表盘和卡片优先只读。

| 平台与结论 | 系统、分发与交互 | 手机依赖、通道与数据 | 迁移层及真机边界 |
| --- | --- | --- | --- |
| **小米 Vela / Watch 5 · 可接（现有基准）** | 手环 10 Pro 用 Vela 完整版 RPK，8 Pro、9 Pro 和手环 10 用 Lite。Watch 5 可走 Android APK。按设备选择独立的安装流程或项目安装助手。应用 UI 有确认层，Lite 要考虑内存和屏幕。 | Vela 需小米运动健康、同签名和 SDK 授权，消息通过其伴侣转发。Watch 5 APK 经手机附近设备权限、已配对的蓝牙 SPP。ADB 是独立设备安装方式。 | 保留 `XiaomiLink` 或 `BluetoothWatchLink` 实现，将其注册为两路适配。复用协议、确认和回执。现有真机反馈按兼容记录范围，Watch 固件及流程需补录。 [项目兼容说明](../compatibility.md) · [Vela 官方通信](https://iot.mi.com/vela/quickapp/zh/features/network/interconnect.html) |
| **华为 WATCH / GT / FIT · 有条件可接（手环逐型号判断）** | HarmonyOS 穿戴、Lite Wearable 为两种开发形态，使用相应 SDK/应用 UI。已支持安装的型号可从表端或运动健康里的应用市场分发。完整应用可设计二步确认。Lite 需验证按钮、内存和回前台。Band 6 在 Wear Engine 中只有限定能力，当前不走应用双端控车。Band 7 及以后列在设备表中，是否能装自研应用和使用通信能力仍逐型号核实。 | 手机口袋车控集成 Android Wear Engine，用户配对 Huawei Health、登录及按要求授权。厂商文档定义手机 SDK → Huawei Health → 蓝牙 → 手表 SDK 的 App-to-App 通道，注册 App ID、包名和签名。只发送最小车况与提议。 | 复用业务协议与安全，替换 `XiaomiLink` 传输和端侧 UI/安装流程。按具体表检查双向回执、签名要求、地区、非华为安卓版本和公开上架资格。基础设备列表不代表每个型号同等开放。 [Wear Engine 架构及机型](https://developer.huawei.com/consumer/en/doc/connectivity-Guides/service-introduction-0000000000018585/) · [Lite 开发](https://developer.huawei.com/consumer/en/multidevice/wearables/lite/) · [注册签名](https://developer.huawei.com/consumer/en/doc/development/connectivity-Guides/addingappid-packagename-0000001050818013) · [GT 应用市场](https://consumer.huawei.com/cn/support/content/zh-cn15878302/) |
| **OPPO Watch 国行 · 有条件可接** | OPPO 开放平台的国行 OPPO Watch 路线说明为安卓定制，支持普通 App、快应用与手表软件商店独立上传。具体 ColorOS Watch 型号、固件、包格式需与平台确认。应用页可设计确认，快应用的权限和运行时能力要另核对。 | 用户用官方健康 App 配对，再安装口袋车控。平台描述蓝牙/网络联动，但本轮未确认通用双端数据 SDK 或手机健康 App 转发的开放契约。候选为受支持的官方双端接口或公开蓝牙 API，均需验证权限、配对、数据范围和后台可达性。 | 先适配表 UI 与通道探测。仅当目标表和手机公开允许 SPP、通过安全验收时评估复用 `BluetoothWatchLink`。快应用及 `XiaomiLink` 需各自适配。若只有网络接口，先核实地区、审核和是否需要云，敏感操作退回手机。 [OPPO 穿戴开发平台](https://open.oppomobile.com/new/introduction?page_name=wearabledevice) · [OPPO 配对](https://support.oppo.com/en/answer/?aid=2207050) |
| **OPPO Watch 国际 Wear OS 版 · 可接** | 以全球版 Watch X2 为例，厂商确认 Wear OS、腕上 Google Play 和 OHealth。可用 Wear OS Activity/Compose、只读 Tile 和显式确认页，走 Wear OS 分发。 | OHealth 配对安卓手机，再在双端安装同包名、同签名的应用。Data Layer 可走蓝牙或 Google 的端到端加密云中继。公开接口不保证始终本地。 | 与三星和其他 Wear OS 共用传输及 UI 模块。测试目标 ROM、GMS、可配对机型、断链回执和云路由。 `XiaomiLink` 无从复用。 [Watch X2 规格](https://www.oppo.com/en/accessories/watch-x2/specs/) · [OPPO 全球版说明](https://www.oppo.com/en/newsroom/press/oppo-unveils-oppo-watch-x-2/) · [Data Layer](https://developer.android.com/training/wearables/data/overview) |
| **vivo Watch（BlueOS） · 有条件可接** | 蓝河 SDK 的 JS/Native、类 Web 快应用形态，另有表盘、智慧卡片。应用可设计确认，卡片只做只读或入口。优先用 BlueXlink 文档明确列出的 WATCH3。其他型号、代际 SDK 和手表市场审核范围待核对。 | vivo 运动健康配对及必要的帐号授权，口袋车控集成手机端 SDK，表端集成穿戴业务 Kit。官方 BlueXlink 文档说明厂商伴侣负责发现、连接和安全组网，开放通知/消息与文件。对手机 SDK 的设备标识、使用日志和目的按其隐私文档披露。 | 将 SDK 封进新 `WearTransport`，表端换 BlueOS UI。共享动作、确认和回执协议。Vela 的部分 JS 业务可移植，`system.interconnect` 和小米授权需替换。实际链路、后台、断线和开发者分发资格待核验。 [蓝河开发套件](https://blueos.vivo.com/develop) · [设备互联](https://blueos.niceshare.site/api/connect/introduce/) · [手机 SDK](https://blueos.niceshare.site/api/connect/development-guidance/rpc-sdk-guidance/) · [SDK 隐私](https://blueos.niceshare.site/api/connect/development-guidance/privacy-policy/) |
| **荣耀手表 / 手环 · 目前不可接（公开双端控车链）** | 荣耀手表 5 Ultra 有厂商应用市场和第三方应用实例，通过荣耀运动健康或表端安装。公开资料未明确此类第三方应用的通用 OS SDK、包格式及面向独立开发者的手表准入。手环逐型号查安装能力。 | 用户需荣耀运动健康、手机权限和蓝牙配对。Fitness 文档属于健康开放能力，本轮未找到可将腕上任意业务消息送入自有手机 APK 的通用公开 SDK。设备联网/eSIM 也需另证实第三方通道。 | 厂商确认 SDK、应用签名、端侧 UI 与独立分发条件后再做适配。已存在应用市场可以询问合作。模块可复用协议语义，新建表端 UI 和链路。仅同步普通通知时可提示回手机。 [手表 5 Ultra](https://www.honor.com/cn/wearables/honor-watch-5-ultra/) · [管理穿戴应用](https://www.honor.com/cn/support/content/zh-cn15868986/) · [Fitness 文档](https://developer.honor.com/cn/kitdoc/Fitness/11006/guides/introduction.md) |
| **三星 Galaxy Watch4 及以后 Wear OS · 可接（建议首试） / 旧 Tizen 目前不可接** | Wear OS 独立表端包，使用 Activity/Compose 和 Tile，Tile 打开 App 才执行确认。同类分发使用 Wear OS 的 Play 渠道，中国版单核实。三星说明旧 Tizen 停止新应用分发，旧表不在试点。 | Galaxy Wearable 做设备配对，运行时由口袋车控及同包名、同证书表端用 Data Layer。经蓝牙或加密云回退。仅传最小动作和状态、用户同意云路径，实际配对、手机服务和账号地区待测。 | 复用 JSON 状态、动作契约与 Watch 原生 UI 的可移植结构。替换 SPP 的发现、帧和会话，`MessageClient` 发送瞬态动作提议。已派发/未知回执由核心维护，断链需重新选动作。 [三星 Wear OS 配置](https://www.samsung.com/us/support/answer/ANS10003348/) · [Tizen 分发说明](https://developer.samsung.com/galaxy-watch-tizen/notice.html) · [Wear OS 分发](https://developer.android.com/training/wearables/packaging) |
| **Amazfit / 华米（Zepp OS） · 有条件可接** | Zepp JS Mini Program 的 Device App 页面可设计按钮和确认，表盘/小屏卡片只做只读。支持型号按 API Level 列表。ZAB 经 Zepp 审核分发，开发预览由 Zepp App 处理。 | 用户配对 Zepp App。官方通道为手表 Device App ↔ BLE ↔ 运行在 Zepp App 内的 Side Service，可由其 Fetch 到外部服务。未找到该 Side Service 与口袋车控 Android APK 之间的通用受支持本机接口。两段的数据目的地分别披露，纯云方案还需单独授权和控车评审。 | 换 Zepp UI、SDK、复用消息与确认模型。先做只读/TEST，验证 Side Service 到核心的官方通道、作用域和时效。当前不默认联网自建命令中继、不假定可访问手机本地服务。 [Zepp 架构](https://docs.zepp.com/docs/guides/architecture/arc/) · [BLE 通信](https://docs.zepp.com/docs/guides/best-practice/bluetooth-communication/) · [设备列表](https://docs.zepp.com/docs/v2/reference/related-resources/device-list/) · [ZAB 上架](https://docs.zepp.com/docs/v2/distribute/) |
| **其他 Wear OS · 可接（设备条件内）** | Pixel Watch、海外 Wear OS 版 OnePlus Watch 等共用 Wear OS 开发形态。按系统 API、屏幕和地区适配。未确认运行 Wear OS 的同名国产款单独核实。使用通用手表应用包及对应市场渠道。 | 官方配对 App（如 Pixel Watch App、OHealth）和口袋车控，Data Layer 检测、双端同包名同签名。检查地区服务和 Android 配对，iOS 双端 Data Layer 不适用。 | 复用 Wear OS Data Layer 适配、UI 组件与消息安全。SDK、断线、上架和独立表端更新分别验证。没有 Play 服务的机型按中国区分发指南和厂商契约，独立做测试。 [Pixel Watch 兼容](https://support.google.com/googlepixelwatch/answer/12652073?hl=en) · [OnePlus Watch 3 规格](https://www.oneplus.com/si/oneplus-watch-3/specs) · [中国版 Wear OS 开发](https://developer.android.com/training/wearables/creating-app-china?hl=zh-cn) |

**Wear OS 首试实现约束。** 用 `MessageClient`/请求应答承载瞬态消息，核心仍负责幂等、短时效、车辆和会话确认。持久 `DataItem` 仅考虑只读视图。Google 文档说明数据可能经加密云中继，若产品决定仅限本地，应先实测并证明该限制能够强制执行，无法保证时敏感动作必须走手机或停用该入口。Wear OS Play 发布的手表工件独立管理，须提前确定 APK 包名、跨设备签名、版本号和非独立应用声明。国内缺通用 GMS 的目标组合优先验证 vivo WATCH3 的官方手机 SDK。 [Data Layer 加密和签名](https://developer.android.com/training/wearables/data/overview) · [消息与持久数据](https://developer.android.com/training/wearables/data/client-types) · [非独立应用](https://developer.android.com/training/wearables/apps/standalone-apps)

## 8. 能力包候选

从 `CarAction`、`MiHomeVoice`、`LynkMark`、README、CHANGELOG 和 `docs/` 提取待确认的动作、品牌和 UI 能力。HEAD 的 `.github/ISSUE_TEMPLATE/` 有问题模板，跟踪文件中无独立 TODO/Issue 数据。本地历史语音分支已记录在第 6 节。表内其余槽位是基于这些能力提出的设计候选。 [现有动作](../../android/app/src/main/java/com/otrong/carcontrol/phone/CarAction.java) · [领克候选](../lynkco/discovery.md) · [银河无组件场景研究](../galaxy-app-1.59.0-no-widget-alternatives.md)

| 候选及依据 | 归属与底层依赖 | 开关、验证和风险 |
| --- | --- | --- |
| **补齐主线品牌映射**。吉利汽车通风及油电细项，极氪车锁/尾门方向，领克额外槽位、车型词义是本地调研或兼容表中的待验证项。 | 各品牌适配器 + 访问/舒适/只读能力包。依赖官方真实卡片、已确认的方向、读数单位/刷新回传、官方弹层。 | 对应车主绑定的新映射默认关，先验证只读再将已验动作放入功能清单。通风、`kjck`、`ccqk` 等标记不自动生成动作。防止误控与模板读数。 [吉利汽车](../geely-auto-3.58.0-integration-review.md) · [领克](../lynkco/compatibility.md) · [极氪](../compatibility.md) |
| **更多车品牌/地区版**。例如先排查领克其他区域版或有公开车控契约的车系，均待验证。 | 品牌模块新增包/provider、宿主隔离、状态字段、槽位、确认和语音命名空间。优先官方组件或经授权接口。 | 默认关，适用车 App 版本与地区检测通过后展示。签名、地区、车型和服务条款逐个核对。用户切换后重新绑定并授权。 |
| **更多动作/入口扩展**。银河独立关窗语音、发动机、天窗、领克明确状态的窗位与充电口、极氪非 TEST 语音，均为待验证候选。 | 访问/舒适/动力等能力包 + 品牌映射。依赖明确动作方向、真实槽位、官方权限、手机及端侧确认。 | 逐品牌逐动作默认关。区分当前已有 UI 标识、手动标注和可执行能力。车型和位置证据不足不填映射，敏感动作保留手机与官方验证。 [米家白名单](../../android/app/src/main/java/com/otrong/carcontrol/phone/MiHomeVoice.java) · [领克语音](../lynkco/voice.md) |
| **状态更新订阅 / 推送**。沿用 Widget 回调扩展。 | 只读能力包，依赖官方卡片更新或公开事件订阅、时间戳、新鲜度、权限撤回。手机本地可做状态变化提示。 | 手动刷新保留基线，后台订阅与通知单独开启。没有官方事件源时显示上次更新时间、节流并允许按需读。避免高频后台刷新、虚假实时性与敏感锁屏通知。 |
| **到家/离家、定时、地理围栏自动化**。设计候选。 | 自动化能力包需位置/定时能力、用户定义的地点和计划、网络和电量状态、明确车控授权。 | 默认关。先用提醒/打开确认页，动作由用户核准。采集位置需明确范围和关闭入口，核实后台限制、重启恢复、时区、失联与重复触发。禁止自动执行解锁、开窗和开尾门。 [Android 地理围栏](https://developer.android.com/develop/sensors-and-location/location/geofencing) |
| **NFC / 桌面捷径**。现有分支有捷径思路，品牌研究有官方数字钥匙路线。 | 本机触发适配器 + 核心确认。桌面捷径和 NFC 标签仅携带去标识化的本机入口。品牌已有正式数字钥匙可跳转其引导。 | 默认关，用户主动添加。可复制的标签、可见链接当作触发，不视为身份或控车授权。保留官方密钥链，车型和手环 NFC 支持待核对。 [Android 快捷方式](https://developer.android.com/develop/ui/views/launch/shortcuts) · [本地数字钥匙调研](../geely-auto-3.58.0-integration-review.md) |
| **车况详情与行程展示**。已存在油电、里程、车况。行程是新增候选。 | 只读状态/行程能力包，依赖获准的官方数据、字段时间和单位、状态对比。行程需要合法数据源、权限和保留期。 | 当前快照按绑定启用。行程、近期开销等展示待证实数据源后单开。默认不保存历史位置，缓存按车和账号隔离。 |
| **家庭多车 / 多用户**。设计候选，当前以单活跃品牌和 primary 卡片为主。 | 核心配置与车辆身份 + 家庭能力包。依赖官方账号或授权角色模型、可稳定识别的车辆与卡片、设备授权、切车事务。 | 默认关。先做显式切车、独立授权并显示车名，切车注销旧票据。跨用户和撤销须验证。禁共享凭据和模糊车名匹配，防止请求落到其他车。 |
| **设备预览 / 回执诊断**。README、安装助手和穿戴主题计划已有基础。 | 核心诊断 + 各 WearUi / Transport 状态。依赖同版主题、分辨率、只读消息和日志。 | 诊断按需打开，保留本机脱敏结果，支持用户自主导出。预览标记仿真状态，图标资源、主题、震动和字体按真机验收。 [穿戴主题计划](../wearable-theme-plan.md) · [安装助手](../wear-installer.md) |

## 9. 分阶段路线

| 阶段与量级 | 范围 | 验收标准 | 风险、真机与决策点 |
| --- | --- | --- | --- |
| **P0 核心解耦 · L** | 抽品牌注册、Widget 宿主与读数、动作路由及确认、穿戴通道接口。先用当前四品牌、米家和 Vela/SPP 作为内置适配。保持现有 UI、包名、权限和配置迁移。 | 现有品牌切换、绑定复用、旧端协议、两路通信、动作方向、确认与回执与基线一致。覆盖重启和升级、手动停止、解绑、品牌切换、重复或过期请求、领克存量确认。新旧路由可以用卡片样例对照，派发仅走一条链。 | 强耦合处是目标修订与状态变化、旧绑定、通道恢复。用已配对的 Vela 和 Watch 5 验证升级与断线。决定存量敏感默认及领克例外的迁移节奏，P0 只冻结基线并加边界。 |
| **P1 新语音试点 · M** | 分离通知和前台捷径入口，用一台支持小布的 OPPO 国行机测试 TEST，再按证据评估一个明确的低风险动作。新增入口默认关。 | 唤醒和手动触发均可区分，事件只入站一次，错包、越权、过期、错误品牌和重复均拦截。录制前后台、锁屏、拒权、丢网、无通知权限时的回退和时延。允许从手机确认界面安全结束流程。 | 确定型号、ColorOS 和小布版本、可配置的官方入口，验证系统更新和通知格式。如果仅能进入确认页，以前台流程验收其余接口，自动转交保持关闭。 |
| **P2 新穿戴试点 · L** | 建通用 `WearTransport`、能力协商、端侧状态/确认视图。选一台支持配对的三星 Wear OS 表，手机 Data Layer + 手表 App，先状态、再 TEST、再逐动作验证。缺 GMS 的国内路线以 WATCH3/BlueXlink 单独评估。 | 测双端版本不匹配、连接边界、往返延迟、重新配对、后台、锁屏/卸腕、断线和重复回执。显示车辆和动作，错误方向/切车一律失效，拒绝时无派发。真机证明 Wear OS 云路径和策略可用性后再开放相关动作。 | 需要目标机型、手机 ROM、SDK/分发资格、端侧签名与用户的云中继决策。保留 Vela / SPP 端兼容验证。 |
| **P3 能力包与扩展 · L** | 稳定访问、舒适、寻车、安全与状态能力组。从吉利汽车、极氪、领克的缺证据动作和状态订阅中选一批。按实际收益评估独立小包或 Play 拆分，之后再扩其他候选。 | 按品牌/车型/官方 App/状态记录真实映射。没有证据只读或隐藏。新包可独立停用。更新失败可回核心，旧配置不被覆盖，已派发与车辆最终结果分列。带新增权限的功能逐项确认。 | 需要对应车辆、车型/区域验证与用户排序。官方 App OTA 可能改变槽位或确认。跨包签名、体积收益、分发/合规和生命周期成本应有实测数据。 |

## 10. 待用户决策

1. 首个新语音是否选 OPPO 小布，优先用哪台手机、哪版 ColorOS？首试接受 TEST 和前台确认页，还是要求先证实通知直达？
2. 首个新穿戴是否选三星 Wear OS？若目标安卓没有可用的 GMS 配对环境，是否改用文档已列机型 vivo WATCH3？
3. 手机端是否继续以 GitHub Releases 和项目镜像为主？是否接受为 Google App Actions、Wear OS 分发或 Dynamic Feature 增加 Play 审核和独立渠道维护？
4. 高体积、低覆盖的厂商 SDK 是否接受独立安装伴侣小包？用哪些体积、启动、耗电和覆盖数据决定拆包，接受多少额外安装步骤？
5. 存量米家敏感动作直转交及领克匹配弹层代提交如何迁移？建议后续明确升级提示，让解锁等新增和迁移后的入口都回手机并完成官方确认。
6. 是否允许明确告知后使用厂商端到端加密云中继，或要求控车消息仅走经验证的本地链路？是否对语音和穿戴分别设置？
7. 新品牌、吉利汽车/极氪/领克缺证据映射、只读订阅和多车之间如何排序？可提供哪些地区、车型和官方 App 版本作验收？
8. 要支持到哪一版旧手环和 Watch 协议？版本或签名不兼容时，优先保留只读、提示更新，还是暂时停用该通道？

## 11. 未验证项

- **车辆。** 吉利汽车通风、不同动力配置的读数、车型和控车，极氪车锁/尾门方向与非 TEST 语音，领克额外槽位、官方弹层和实际车辆状态，其他品牌/地区车型的公开入口。银河 11 项是当前识别范围，尚欠逐车型逐动作验证矩阵。
- **语音。** OPPO 及一加通知来源与语音触发、vivo/荣耀意图或捷径的可信参数、荣耀与小布技能的车控类别、Bixby 例程和 Capsule 的地区适配、小艺旧 Android 入口、Gemini 的第三方车控交接。未测试锁屏、后台到达、实测时延、场景重放与 OTA。
- **穿戴。** 华为目标型号的应用级通道与可分发性、OPPO 国行 Watch 背景回传、vivo BlueXlink 对目标手表和手机的 SDK 准入、荣耀双端 SDK、Zepp Side Service 到独立手机 App、Wear OS 的地区/GMS/云模式与配对。其余穿戴设备均未由本项目在本轮实测。
- **分发和运行。** 各市场实审、当前发布签名与 Play/跨端迁移、模块节省的体积/内存/延迟、独立包回滚。仅静态核对版本及公开元数据，未下载验证 v0.3.8 APK/RPK 资产。主线及指定分支未定位到 FetchBridge，外部同名接口待提供。

## 12. P0 与 OPPO 试点实施记录

- 手机继续使用单 APK 静态注册。Android namespace 为 `com.otrong.carcontrol.phone`，安装包 ID 为 `com.garage.bandcontrol`，版本为 0.3.8 / 58。品牌选择后创建对应 Widget Host。四个 `BrandAdapter` 共用存量卡片解析，向路由提供车况以及带品牌、卡片、槽位、方向和修订的目标信息。核心在点击前重新解析目标，官方视图留在宿主。
- `ModuleRegistry` 登记四个品牌、米家与 OPPO 语音以及 Vela 和 SPP。语音适配器在通过来源和当前品牌准入后按需创建。穿戴沿用「启动通信」开关，有权限的已开启配置照常恢复。切断通道会释放监听并作废该会话的票据。小米 SDK 保留存量重连机制，系统服务探测结果用于诊断。
- 直接读取原 `garage` 的 hostId 对应卡片、卡片 ID、标记、允许车控、动作确认键和通信开关。没有品牌键的旧银河卡片按银河迁移。保持穿戴 v1 的 15 秒单次确认及同一动作方向的有效重绘兼容，米家继续沿用 30 秒手机确认和各品牌的存量规则。领克同卡 5 秒匹配弹层确认集中在 `LegacyLynkConfirmation`，调用方仅限存量米家和存量穿戴。
- 从 `e59e800` 采用 `com.coloros.shortcuts` 来源和正文、展开正文、标题的精确匹配思路。沿用当前品牌命名空间，要求通知使用权并为当前品牌单独启用。接收窗口为 30 秒，同源、同品牌、同请求类型间隔至少 5 秒，并排除重复投递和冲突字段。来源依据 Android 通知来源包及包可用性，API 29 起同时核对实际发布包和 UID。原始通知正文仅参与本次匹配。
- 在手机「米家语音」区域打开「小布语音试点」并为当前品牌启用后，可复制 `<当前品牌命名空间>:TEST` 和 `<当前品牌命名空间>:OPEN_CONFIRMATION`。TEST 只记录接收结果。确认页请求可以通过用户点击通知进入，也可以在应用内查看。桌面捷径只打开同一核对页，使用当前品牌，并要求手机处于解锁状态。页面可结束核对，实际操作车辆由用户在品牌官方 App 完成。
- `88bbb68` 中的荣耀 AI 空间通知和 vivo／荣耀捷径列入后续接入。平台侧来源、参数和触发能力须分别核实。
- 待一台 OPPO 国行机验证目标 ColorOS／小布版本、语音和手动触发、实际包名与通知字段、通知直达和桌面捷径、锁屏和后台到达、权限撤销与实测时延。Vela、SPP、官方卡片和车辆交互的升级行为也待设备验收。
