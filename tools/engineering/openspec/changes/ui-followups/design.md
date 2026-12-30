# KMP UI与全量图标后续需求

## Context and scope

完整迁入的有效设计/范围与验收正文；不是新增实施批。原批准/历史结果按原Beads记录，工具工件齐备不代表实现或门禁通过。

来源：`043fdf6a:tools/engineering/.beads/issues.jsonl`；保留语义代号和原锚点。本文中的历史进度/门结果文字仅是其具名输入的沿革，当前状态从proposal列出的Beads读取。旧机制由正文已注明的后继差异取代；基线不重新授权实施。

## Decisions

<a id="record-gl-75t"></a>

## P-UI-CORE-001：按最终 plugin owner 细化 KMP UI

<!-- migrated-source: 043fdf6a Beads gl-75t description -->
本节是迁入OpenSpec的现行设计/验收正文；Beads只保存执行状态、原批准和实际证据。历史来源仅作追溯。
此前步骤12已获用户实施授权（当前新增批次暂停生产，见上文最新范围）：原位将 Android Host UI 接到已完成的非 UI 调用链；沿用下文 app/shared、Host Compose Multiplatform resources、plugin i18n、platform shells 与 feature/presentation 边界。Material/Miuix 共用业务命令和状态，页面不复制安装、选择、执行或回收逻辑，不新增管理机制。Desktop 产品仍属后继步骤13。实际进度和验证以 Beads gl-75t 为准。
最新范围（2026-12-30）：已获后续批准的页面批次及证据由 Beads 保留；[安装助理](host-pages.md#installation-impact) 已完成完整设计、预览及独立审查，并获用户明确批准实施。当前原位接通依赖预解析、兼容性影响、Operation／contract 差异与统一助理，复用原 Host 判定及 component 双主题；只做必要验证，不新增管理层。实现和验证结果由 gl-75t.8 记录，不以设计批准代替设备证据。
Operation 按入口引用事实与 Host 非 UI 选择命令已按后续授权实施；用户现要求将冲突选择 UI 单独设计、审查，暂不改生产代码。具体页面与交互以 [冲突选择 UI 子设计](operation-choice-ui.md) 为唯一正文，共享选择语义仍见 [Operation 合同](../felix-connect-plugin-runtime/design.md#operation-access-and-host-choice)。插件显示信息复用父合同的可选 PluginInfo 与 context.manifest，作者使用自己的 i18n；contract 名默认显示，有可用译名则显示译名，否则原名或 ID；总览每项显示当前插件或待选择，所选插件完整包标识 group:artifact 和版本默认可见；点击进入该项候选页，简介进插件详情，只有 Operation 签名及实现诊断收起。插件管理入口与运行准备共用完整子页，采用每合同一行的总览与单项选择，完成回填草稿、返回取消单项修改，总览统一保存；原批量分组/例外状态退役，页面组合 component 的双主题入口；不引入持续偏好策略，不增加独立隔离域 Tab；此 UI 子批次待用户批准实施，不沿用此前步骤12的笼统批准，不影响其他既有 UI 工作。
原始来源（已归档/承接）：docs/archive/20261121-1301-backend-root-execution-unification-plan.md#p-ui-core-001

<!-- migrated-source: design gl-75t -->
<!-- source: f882e670:docs/plan/backend-root-execution-unification-plan.md:L4908-L4967 -->
<a id="p-ui-core-001"></a>

###### P-UI-CORE-001/批次01：App KMP shared UI、平台壳与 feature/package 收口（步骤12：Android Host UI接线）

> 状态（2026-12-20）：用户确认 Android/JVM 共享 UI、presentation 与纯 Kotlin Host 以 `jvmSharedMain` 为唯一共享 owner；不再使用 `commonMain`。Desktop 是 KMP 目标平台，但 Desktop 产品入口和专属 actual 可以延期，未实现部分保持 `NOT_RUN`，不以空壳 actual 冒充交付。随后用户纠正 i18n owner：Host App 使用 Compose Multiplatform Resources 管理自己的文案和资源；插件 i18n 独立，Fluent 只是插件友好的推荐方案而非 Host/插件共同 authority。旧唯一 `I18nRegistry`、JSON Host catalog 与统一 `LocalI18n` 目标被本裁定取代；当时的定义修订不自动授权生产实现；本轮用户已明确授权步骤12按此边界实施。

整体app子系统采用根级共享KMP产品库和独立平台 entry shell：

~~~text
shared/                                         # Gradle :shared; KMP Android + JVM library
  build.gradle.kts                              # Kotlin Multiplatform + Android-KMP library + Compose Multiplatform
  src/jvmSharedMain/
    kotlin/org/lsposed/lsprivilege/
      presentation/                             # platform-neutral state, intents, presenter/store contracts
      ui/                                       # shared App root, navigation, screens, components, Material/Miuix themes
      platform/                                 # narrow ports only; no Android Context/Activity/PFD/Shizuku
    composeResources/
      values/strings.xml                        # Host App default strings; generated Res.string authority
      values-zh-rCN/strings.xml                 # Host App locale variant
      drawable/                                 # Host icons/images remain ordinary Compose Multiplatform resources
  src/androidMain/kotlin/                       # Android-only actual and platform adapters
  src/jvmMain/kotlin/                           # JVM actual; no desktop entrypoint here
  src/jvmTest/kotlin/                           # shared Host/UI behavior on a desktop JVM
androidApp/                                     # Gradle :androidApp; current Android application shell
  src/main/AndroidManifest.xml
  src/main/aidl/                                # Binder/RunHost wire remains Android-owned
  src/main/kotlin/                              # Application, Activity, Service and Android composition
desktop/                                        # future Desktop application; implementation deferred
  src/main/kotlin/org/lsposed/lsprivilege/desktop/
    Main.kt                                     # future Window entry calling the shared App root
    composition/                                # future filesystem/process/plugin-host adapters
~~~

`:shared` targets=`android`与`jvm`，`jvmSharedMain`拥有两端共同的 Host、UI、presentation、navigation 与 resources；共享层不得依赖Android Host implementation、AIDL、Context/Activity、PFD或Shizuku。`:androidApp`消费Android target并继续拥有APK、Activity/Application、Service、AIDL、DataStore、SAF、Shizuku和Android carrier；未来`:desktop`消费JVM target并拥有JVM `main()`／Window和desktop adapters。平台差异先用普通共享实现，确实无法共享时才进入窄 `expect/actual` 或platform port。Desktop actual可以延期，但不得以此把共享实现放回Android，亦不得预建无真实行为的actual。平台入口必须从同一共享Composable根进入，Activity不持有可移植的screen/navigation实现。

Host App 可见文案直接使用 [Compose Multiplatform Resources](https://kotlinlang.org/docs/multiplatform/compose-multiplatform-resources-usage.html) 的 `values/strings.xml`、locale variants、生成的 `Res.string`/`StringResource` 与 `stringResource`；图标、字体和其他 Host 资源继续由同一 `Res` 管理。Host 不把自己的文案注册进 plugin message registry，也不要求 plugin settings 使用 Host 的资源键、formatter 或 bundle identity。Android 壳的 `res/` 只保留 Manifest label、Service／Notification 等 Android framework 必须按 resource ID 读取的最小平台壳文案，这些 platform-only 文案不能被 shared UI 或 plugin 引用。

Host 的系统语言或用户显式语言选择通过 KMP/platform locale adapter 驱动 Host `Res` 解析；Android 和 Desktop 不各自维护第二份 Host language selection。Host 在 plugin Compose 根暴露当前 locale 与标准 resource 环境，但 plugin 自己决定使用 Fluent、自己的 Compose resources 或其他 i18n 库，并独立定位自己的消息 bundle。Host locale 改变应使当前 plugin surface 获得新 locale 输入，但不要求 Host 与 plugin 经过同一 registry、formatter 或生成器，也不把 plugin bundle generation 变成 Host App 文案重组的前提。

“同一套UI”冻结为同一个`jvmSharedMain` composable tree、navigation/presentation state、Material/Miuix theme、字符串／图标资源和用户action合同；不是复制一份desktop screens，也不是要求两个平台具有相同系统能力。Android的root执行、Shizuku、SAF、安装权限和真实设备状态由`:androidApp`/`androidMain`实现窄port；desktop的文件选择、filesystem、process／toolchain与窗口行为由后续Desktop批实现。shared UI按Host capability/readiness渲染可用、不可用或未实现状态，不散布`if (desktop)`并且不让PC伪装能运行Android-only backend。

2026-11-18 source侦查基线为旧`app/src/main/kotlin/org/lsposed/lsprivilege/ui`共133个Kotlin文件，其中至少35个直接引用Android／Activity／Context／`LocalContext`／Lifecycle等平台面；该历史数字只解释为何必须逐caller迁移。现行规则是把纯Compose UI、state与action移入`jvmSharedMain`，系统调用留在platform adapter。资源与i18n数字仍只是当时迁移基线，不把缺少翻译本身冒充代码错误；exact P-UI后继批仍须验证default key完整、placeholder/plural签名、locale fallback和RTL布局。Miuix发布desktop variant只证明共用视觉栈有可行入口，不替代后续Desktop compile、交互与目视证据。

原有UI收口需求继续作为该批输入而不是独立并行迁移：

- `ui/component/**` 是可复用组件库，当前没有 caller 不是删除依据；Host UI 应优先复用其中组件以保持 Material/Miuix 双主题兼容。完整页面与业务流程在 `ui/screen/**` 等页面 owner 中拼装，不把大页面塞回 component。只有组件已被明确取代或重复、真实消费者已迁移且删除另有授权时才移除；
- `ui/screen/module` 归为 Backend/Payload/Finish feature；Screen、presentation state与action按feature共置或以中立model单向连接，消除 `ui.screen <-> ui.viewmodel`及Android lifecycle类型进入共享实现；
- `BackendStatusTone` 移入中立status-card/UI model owner，消除component对backend UI的反向依赖；UI kit可以依赖component，component不反向依赖kit/backend；
- Host navigation、screen 与 reusable component 的文案合同使用 Compose Multiplatform `StringResource`/`Res.string`；plugin 文案保持 plugin-owned，不跨 Host/plugin key fallback，也不为统一类型引入 `I18nTextRef` 或第二个 Host catalog；
- Android `Application`只作platform composition owner；`jvmSharedMain`中的`LSPrivilegeAppRoot`是唯一共享Composable根，由Android Activity调用，未来由desktop `main()`调用。Home、Execution、Plugins、Settings、ColorPalette及plugin嵌入面不各自通过`LocalContext`寻找Application容器；其中 Execution 是原 Paths 页面改名后的 Host 执行入口，不是已删除的终端式 `RunPage`；
- 最终结构门要求platform composition↔shared UI service-locator环为0；不新增DI framework、全局singleton或第二catalog。Material/Miuix外观、字符串、多语言、语义icon与页面路由保持。当前批只以shared JVM、Android Host/App门证明当前实现；真实desktop window交互门到Desktop actual进入实施批时才成为其验收，不阻断当前Android交付，也不得提前写PASS。

本结构不会让同一个`.glplugin.zip`代码payload自动跨平台：Android package仍可含DEX／Android DSO，desktop package以后按JVM JAR/classes与desktop native variant另行设计；PC首批可以只消费Document、extractor、toolchain或data provider。共享app UI只复用presentation，不取消plugin package的Host runtime／ABI选择。



### KernelSU UI 来源与本地接线边界

用户要求在步骤12中重新从 KernelSU 上游获取主页、模块页及相关组件。此次固定来源为 `tiann/KernelSU@747fc27a73651f152578496f953ee0efb6787919`（Miuix `0.9.5-rc07`），不跟随浮动 main。历史本地提交 `2933b838` 的 `SuperSearchBar.kt` 归一化包名后与上游 `05b13d6fb6dbe141386b9cd3188a165095ae535d` 完全相同；这只证明该文件的来源，不把整批移植伪记为同一版本。

- 主页：沿用上游 Material 安全区及 Miuix GlassTopAppBar、滚动和宽屏遮挡处理，内容继续消费本地 `HomeUiState/HomeActions/HomeViewModel`。
- 模块页：上游 `screen/module` 的列表、搜索、刷新和操作布局适配到原 `screen/plugin`。安装、启停和撤出走已有 `UiCompositionOwner → AppContainer → PluginManager`；保留精确发行包身份、冻结对象及共享数据语义。KernelSU 的 ksud、root 授权、刷入、重启和模块私有协议不移入。
- 组件：原位同步所需 Glass 搜索、导航、insets/overscroll/padding helpers 及 UI 库API兼容修改。KMP资源、窄平台适配、现有导航目标及Host偏好存储仍为本地接线边界；不引入上游 `SettingsRepositoryImpl` 或第二个业务状态源。
- 用户已批准跟随新版 Miuix 删除 iOS-like / TapToHalt 选项：旧持久化值 `2` 映射到 Cross-Axis（`1`），读取时兼容，后续偏好写入归一化；Material/Miuix均只显示默认与 Cross-Axis。
- 上游原生 README/SVG 渲染、模块脚本和快捷方式增强不因本轮页面来源刷新而成为产品需求。Material/Miuix保持相同业务动作。
- 来源与许可随 shared 产物的 `META-INF/NOTICE.KernelSU`、`LICENSE.KernelSU` 保留。实际构建、审查和设备结果只记原 Beads `gl-75t`；页面源码更新不等于步骤12整体完成。

<a id="acceptance-gl-75t"></a>

### 验收定义与原边界：gl-75t

<!-- migrated-source: acceptance_criteria gl-75t -->
此前步骤12已获用户实施授权（当前新增批次暂停生产，见上文最新范围）：原位将 Android Host UI 接到已完成的非 UI 调用链；沿用下文 app/shared、Host Compose Multiplatform resources、plugin i18n、platform shells 与 feature/presentation 边界。Material/Miuix 共用业务命令和状态，页面不复制安装、选择、执行或回收逻辑，不新增管理机制。Desktop 产品仍属后继步骤13。实际进度和验证以 Beads gl-75t 为准。

批准/审核/实际结果：Beads `gl-75t` notes；本段不维护实时勾选或新PASS。

<a id="record-gl-72l"></a>

## P-UI-ICON-002：全量图标目录设计

<!-- migrated-source: 043fdf6a Beads gl-72l description -->
本节是迁入OpenSpec的现行设计/验收正文；Beads只保存执行状态、原批准和实际证据。历史来源仅作追溯。
REQUIREMENT RECORDED / DESIGN PENDING：输入style/weight、并集配对/fallback、升级生成、APK/编译成本按原需求设计；不混入已完成ICON001，不阻断B1。
原始来源（已归档/承接）：docs/archive/20261121-1301-backend-root-execution-unification-plan.md#p-ui-icon-002

<!-- migrated-source: design gl-72l -->
<!-- source: f882e670:docs/plan/backend-root-execution-unification-plan.md:L656-L663 -->
<a id="p-ui-icon-002"></a>

##### P-UI-ICON-002/需求01 Material/Miuix 全量图标目录（开发者需求已登记；设计待定）

2026-11-08开发者明确要求目录最终覆盖Material与Miuix当前依赖版本导出的每一个icon，而不是只覆盖项目current callsite。当前依赖静态证据为Material Extended 1.7.8共11,105个Kotlin图标源/类（五个普通style各2,083，加690个AutoMirrored），Miuix Icons 0.9.4共156个图标名、每个extended icon通常有default及Light/Normal/Regular/Medium/Demibold六个入口；对应上游Android archive约34 MiB与1.8 MiB。

该需求不回滚已批准的001语义入口和current caller迁移，但取代“项目目录永久只收录current usage”的长期结论。002须在单独设计中冻结style/weight命名、Material与Miuix并集配对、单侧fallback、生成输入权威、依赖升级重生成、R8可达性/APK体积与编译时间判据；在这些合同和逐文件scope获批前，002只作为后续需求，不把全集引用夹入001 source。



<a id="acceptance-gl-72l"></a>

### 验收定义与原边界：gl-72l

<!-- migrated-source: acceptance_criteria gl-72l -->
REQUIREMENT RECORDED / DESIGN PENDING：输入style/weight、并集配对/fallback、升级生成、APK/编译成本按原需求设计；不混入已完成ICON001，不阻断B1。

批准/审核/实际结果：Beads `gl-72l` notes；本段不维护实时勾选或新PASS。
