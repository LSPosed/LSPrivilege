# KMP UI与全量图标后续需求

## Context and scope

完整迁入的有效设计/范围与验收正文；不是新增实施批。原批准/历史结果按原Beads记录，工具工件齐备不代表实现或门禁通过。

来源：`043fdf6a:tools/engineering/.beads/issues.jsonl`；保留语义代号和原锚点。本文中的历史进度/门结果文字仅是其具名输入的沿革，当前状态从proposal列出的Beads读取。旧机制由正文已注明的后继差异取代；基线不重新授权实施。

## Decisions

<a id="record-gl-75t"></a>

## P-UI-CORE-001：按最终 plugin owner 细化 KMP UI

<!-- migrated-source: 043fdf6a Beads gl-75t description -->
本节是迁入OpenSpec的现行设计/验收正文；Beads只保存执行状态、原批准和实际证据。历史来源仅作追溯。
设计待重开：最终plugin owner形成后，冻结app/shared、唯一I18nRegistry、platform shells与feature/presentation；不自动批准Desktop产品或生产实现。
原始来源（已归档/承接）：docs/archive/20261121-1301-backend-root-execution-unification-plan.md#p-ui-core-001

<!-- migrated-source: design gl-75t -->
<!-- source: f882e670:docs/plan/backend-root-execution-unification-plan.md:L4908-L4967 -->
<a id="p-ui-core-001"></a>

###### P-UI-CORE-001/批次01：App KMP shared UI、平台壳与 feature/package 收口（远期目标已记录，exact design待重开）

> 状态（2026-12-20）：用户确认 Android/JVM 共享 UI、presentation 与纯 Kotlin Host 以 `jvmSharedMain` 为唯一共享 owner；不再使用 `commonMain`。Desktop 是 KMP 目标平台，但 Desktop 产品入口和专属 actual 可以延期，未实现部分保持 `NOT_RUN`，不以空壳 actual 冒充交付。唯一KMP `I18nRegistry`、共用catalog schema、authenticated package bundle与Host declarative renderer仍是后继范围，未因本次 source owner 纠正而自动批准实现。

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
      files/i18n/app/en.json                    # app builtin bundle; same schema/resolver as plugin catalogs
      files/i18n/app/zh.json                    # scriptless Chinese fallback; add Hans/Hant only with real translation
      drawable/                                 # icons/images remain ordinary Compose Multiplatform resources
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

App可见文案不再建立一个与plugin并行的静态资源authority。`:shared`通过[Compose Multiplatform resources](https://kotlinlang.org/docs/multiplatform/compose-multiplatform-resources-usage.html)携带`files/i18n/app/*.json`的raw bytes，但它们在启动时以保留typed identity `HOST_APP`注册进[决策03保留目标](../plugin-architecture/design.md#retained-i18n-goal)中的唯一`I18nRegistry`；shared UI与plugin settings均使用`I18nTextRef(bundleIdentity,key,args)`与同一`LocalI18n`，不保存Android `R.string`整数，也不直接以生成的`Res.string`取文案。`Res`继续处理图标、字体与catalog raw files；Android壳的`res/`只保留Manifest label、Service／Notification等Android framework必须按resource ID读取的最小平台壳文案，这些platform-only文案不能被shared UI或plugin引用。原§19.5.47.1属于已被取代的旧exact批；本段只保留统一文案authority与UI目标，registry/formatter的exact API、版本与实现细节随本UI批重新细化，不继承旧240行scope或旧批准。

`:shared`只提供`LocalI18n`的Compose adapter：`SYSTEM`跟随platform adapter提供的ordered locale list，或把用户显式选择的canonical BCP-47 tag交给唯一`I18nRegistry`；不再拥有第二locale state。Android和Desktop只实现系统locale读取／变更通知与持久化adapter，不各自维护第二language selection。locale改变或plugin bundle generation变化必须触发shared UI与当前plugin settings surface一起recompose，不要求重启或重新安装plugin。

“同一套UI”冻结为同一个`jvmSharedMain` composable tree、navigation/presentation state、Material/Miuix theme、字符串／图标资源和用户action合同；不是复制一份desktop screens，也不是要求两个平台具有相同系统能力。Android的root执行、Shizuku、SAF、安装权限和真实设备状态由`:androidApp`/`androidMain`实现窄port；desktop的文件选择、filesystem、process／toolchain与窗口行为由后续Desktop批实现。shared UI按Host capability/readiness渲染可用、不可用或未实现状态，不散布`if (desktop)`并且不让PC伪装能运行Android-only backend。

2026-11-18 source侦查基线为旧`app/src/main/kotlin/org/lsposed/lsprivilege/ui`共133个Kotlin文件，其中至少35个直接引用Android／Activity／Context／`LocalContext`／Lifecycle等平台面；该历史数字只解释为何必须逐caller迁移。现行规则是把纯Compose UI、state与action移入`jvmSharedMain`，系统调用留在platform adapter。资源与i18n数字仍只是当时迁移基线，不把缺少翻译本身冒充代码错误；exact P-UI后继批仍须验证default key完整、placeholder/plural签名、locale fallback和RTL布局。Miuix发布desktop variant只证明共用视觉栈有可行入口，不替代后续Desktop compile、交互与目视证据。

原有UI收口需求继续作为该批输入而不是独立并行迁移：

- 删除经最终复扫仍无包外 caller 的 `ui/component/profile`、`rebootlistpopup`、`miuix/effect`；这项新用户要求取代旧 D7 “所有 component 文件一律保留”的历史 fixture 结论；
- `ui/screen/module` 归为 Backend/Payload/Finish feature；Screen、presentation state与action按feature共置或以中立model单向连接，消除 `ui.screen <-> ui.viewmodel`及Android lifecycle类型进入共享实现；
- `BackendStatusTone` 移入中立status-card/UI model owner，消除component对backend UI的反向依赖；UI kit可以依赖component，component不反向依赖kit/backend；
- current `BackendUi.categoryLabelRes/displayNameRes`、`BackendUiCatalog.text(Int)`、`BackendStatusCard`等`@StringRes Int` presentation合同统一改为`I18nTextRef`；App文案用保留的`HOST_APP`，plugin文案用从authenticated `publisherId+packageId`派生的`PLUGIN(...)`，两者经同一registry／active locale／format engine解析，但不按同名key跨bundle fallback；
- Android `Application`只作platform composition owner；`jvmSharedMain`中的`LSPrivilegeAppRoot`是唯一共享Composable根，由Android Activity调用，未来由desktop `main()`调用。Home、Run、Backend、Payload、Finish、Settings、ColorPalette不各自通过`LocalContext`寻找Application容器；
- 最终结构门要求platform composition↔shared UI service-locator环为0；不新增DI framework、全局singleton或第二catalog。Material/Miuix外观、字符串、多语言、语义icon与页面路由保持。当前批只以shared JVM、Android Host/App门证明当前实现；真实desktop window交互门到Desktop actual进入实施批时才成为其验收，不阻断当前Android交付，也不得提前写PASS。

本结构不会让同一个`.glplugin.zip`代码payload自动跨平台：Android package仍可含DEX／Android DSO，desktop package以后按JVM JAR/classes与desktop native variant另行设计；PC首批可以只消费Document、extractor、toolchain或data provider。共享app UI只复用presentation，不取消plugin package的Host runtime／ABI选择。



<a id="acceptance-gl-75t"></a>

### 验收定义与原边界：gl-75t

<!-- migrated-source: acceptance_criteria gl-75t -->
设计待重开：最终plugin owner形成后，冻结app/shared、唯一I18nRegistry、platform shells与feature/presentation；不自动批准Desktop产品或生产实现。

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
