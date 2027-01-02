## Context and scope

> 最新实施授权：用户已依次批准9A、9B、9C。唯一SDK、真实bundled、原安装器/Host/worker和远程catalog均已切换统一模型，不生成旧格式作兼容。进度证据归gl-c84.7；下述“本轮仅设计”是先前批准边界的历史记录。

> 当前实施状态（2026-12-29）：用户已批准9A–9C实施，9B代码已提交66627e44，独立代码审查阻断0；必要Diagnose AVD验证通过。9C已完成原位切换与必要验证，下文设计阶段暂停语句保留为当时沿革。

> 最新描述层裁定（2026-12-28）：用户同意按旧统一模型更新设计和路线图，保留唯一Gradle DSL及现有功能，原位删除重复层；本轮不改生产代码。§2、§5、§7及9A–9C取代默认MF／Feature／Repository／code-space目标。方向及设计更新获准，不等于生产实施获准。

> 最新用户裁定（2026-12-28，已授权实施）：删除 Host 插件升级迁移协议，插件作者自行负责兼容性。用户进一步确认“同域同插件共用数据，作者负责兼容”，取代新旧 Settings／Storage 数据代隔离与 Host 迁移要求。以下旧迁移实施记录仅为历史证据，不再构成产品能力、验收门或剩余任务。

### API31／37 验收环境修订（用户批准）

用户明确“没有实体设备，拿avd代替”。步骤8的 Android API31／37 平台差异验证使用现有 arm64 AVD，经原 Diagnose 安装、真实不同 PID 的 App UID worker、原传输与 Host 服务执行；功能断言和所需场景不变。已有 API35／36 实体设备及 minified Host 证据继续保留。AVD 结果仅证明对应系统镜像上的平台行为，不外推实体硬件、厂商内核、native 攻击效果或后续步骤11的硬件验收。镜像实际 API、ABI 与平台版本按 getprop 记录，不仅凭 AVD 名称认定。该替换解除“必须等待API31／37实体设备”的阻塞，实际用例通过前不关闭步骤8。

### 插件更新的数据责任

- Settings／Storage 按 Host 隔离域及既有插件／模块稳定身份定位；版本或工件摘要不参与持久 data 路径，新旧版本使用同一份数据。Host 不决定业务 schema、不自动复制或转换数据、不创建升级数据代、不回滚插件升级。作者可用普通 Operation 和既有存储 API 自行处理兼容及并发写入。
- 删除 SDK `PluginDataMigration`／`PluginSettingsMigration` 等迁移类型、data 块三类 migration 声明、KSP 实现标记及目录校验、Host 迁移命令／适配器／协调器、迁移输入输出暂存和启动恢复、迁移进度 JSON、Settings／Storage authority 与数据代切换文件、专用 Diagnose 迁移服务与用例。不得以通用 workflow 或另一套恢复器保留这些职责。
- 普通 Context／Container 继续固定实际域、Settings 文件和 Storage 路径；更新或禁用不令已有对象失效，也不在 worker 重新选域。但固定路径不承诺内容快照，新旧版本对同一数据的写入可彼此可见，业务格式与并发协调由作者负责。
- Resource 保持原 contract 匹配、普通导入／显式转换、revision、copy-on-edit、冻结值及晚读取规则；仅删除其 Host 升级迁移命令。Room 本身的 schema upgrade 是 Host 数据库维护，不是插件升级协议，保留；普通 Resource／Artifact 事务、内容保留与无引用回收继续使用原实现。混合文件按实际消费者拆除；`LeasedHostObjectPayload` 和 `MigrationByteArrayPayload` 当前仅迁移使用，可随迁移删除；普通 `prepareDataContent` 主体保留，删除其迁移专用参数。
- 本项目未生产，不新增旧迁移格式转换或恢复分支，也不在本次代码删除中清理用户的持久文件。现有开发期 authority／数据代文件不再决定新路径；不声称旧实验数据自动转入共享路径。
- 最小验收：真实 Diagnose 同域两个版本读写同一 Settings／Storage、另一域隔离、管理更新／关闭后的旧引用及 Container 使用相同捕获路径；复用已有 Resource／Artifact 证据，仅对实际受影响的原链做必要验证。删除已取消合同的专用迁移测试，不把它们重新改造成新资格工程。


### 作者职责收缩（用户追加批准）

用户在职责自查后明确“剩下的也批准”。本节只收缩已列出的公共职责，不降低自动来源匹配、普通 Kotlin Operation、多版本或 Resource 原始内容与冻结合同。

- 删除 ResourceType 的 matcherPoint/hooksPoint、ResourceMatcher、ResourceCrudHooks、ResourceCommitRequest/ResourceHookResult 及 Host 前后回调调度。作者在普通服务／contribution 中处理校验、归一化后调用基础 Resource API。显式 converter、原始导入 bytes、current/original 导出、revision、copy-on-edit 和冻结保留继续由原数据服务承接；删除 hooks 不意味着可丢弃原始内容或改为单一最终 bytes。
- ResourceCodec 不再要求 supportedContracts getter。参与 Host 自动选择的 codec 以现有 data.codec/canonicalCodec 声明为唯一支持范围输入，SDK 打包输出原静态投影，Host 构造前沿冻结计划筛选；构造后只核实际 Class/合同类型，不重复读取另一份支持列表。显式传入 codec 由调用者与 codec 自己按 contract 编解码，失败沿原错误路径报告，不自动猜另一 codec。包内 Resource 保留 canonical 选择；无需新增注解、第二注册表或DI能力。
- ConfigurationDocument 空标记删除，业务 DTO 是普通类型。OperationOutcome 作为用户指出的旧协议残留退出通用 SDK；实际 Diagnose/KernelSnitch 消费者由其业务结果模型接续，通用 Container 仍返回任意 R，保留业务抛错、取消、运输失败的区别。ExternalEffectState 按真实使用者收回业务边界，不将该清理扩成攻击算法或资源终结行为修改。 KernelSnitch 保留自身结果分支与 effect 一致性；旧通用 Outcome 对 code/message 的格式、单行及长度约束不移植为插件 DTO 的强制规则，现有 Operation 实际返回值不变。
- 现有 Context／明确依赖／扩展点集合的生成 factory 能力保留，不新增自动DI或强制作者内部对象进入 Host。

> 最新用户裁定（2026-12-23）：普通业务实例归调用者持有，框架只负责代理、注入和实例化；对象图不可达后按JVM/ART GC回收。撤销普通Operation逐方法关闭准入及缓存对象关闭失效要求，不采用调用块API。不能为保留旧选型而让全局registry强持有业务实例；高级DS方向由下条最新范围取代。运行任务与外部资源的确定终结仍独立管理。

> 批准沿革：用户已批准 `3c6167a4` 的精确依赖图＋Android加载器＋caller私有Koin设计并要求继续实施。先收口唯一SDK入口及真实bundled迁移，再在Diagnose实际调用链解决具体类Operation多版本；不另建资格工程、不做冗余测试。新实现必须接替原职责并迁走实际消费者，随批删除已无消费者的旧入口及重复层，不在旁边保留第二套运行链。既有无关WIP保全；历史资格只证明原范围，新链仍须实际验收。

> 当前授权：用户已批准 `a8e5191b` 的直接生成factory替换Koin并恢复实施。先收口唯一SDK与真实bundled，再在Diagnose实际调用链解决具体类多版本。优先撤除仅为Felix/DS/Koin增加的接入代码，原位调整原有职责；保留仍有效的作者合同、构建产物与材料/类型核验，不将废弃osgi链改装为另一套并行框架，不整体回滚混合的用户WIP。

> 用户最新裁定：默认factory的有限IR替换已批准，由现有SDK Gradle插件自动带入，不要求作者增加第二个plugin ID或注解。立即删除`plugin-devel/examples`独立工程；后续测试用途统一加入真实`bundled-plugins/diagnose`，由实际bundled插件及正式安装/调用链承接。下文scan工件、类名及既有验证记录仅指此前局部资格历史，不再作为后续实现/验收入口；不将其整套迁入diagnose或另建替代example。作者说明中的代码片段不构成独立可执行示例工程。

<a id="scope"></a>

本次使用CDA EVOLUTION修订同一设计。feedback.md顶部最新方向取代Felix必留、默认/高级DS及包级求解前提；9ecac523等资格仅证明历史机制原范围可行。保留业务标记、contract兼容、精确选择、冻结与最简调用；优先Android，通用Container仍后续，Desktop最后。旧投入与已写文件不是选型理由。此前批准及资格来源保留在Beads，此前 `3c6167a4` 固定图差异已完成独立审查并获用户批准；构造层差异亦已获用户批准，按原位替换顺序实施。
两份用户材料是重审输入，不是每条建议的自动批准。真实需求从[当前需求账本](../plugin-architecture/design.md#current-requirements-ledger)、[SDK业务场景](../plugin-sdk-exact-design/design.md)、[Host非UI消费者](../complete-plugin-host-non-ui/design.md)及实际 Diagnose/独立Provider恢复。旧文档中的实现限制在下表逐项重判，不沿用“既有合同一律不可改”的前提。

| 仍需交付的结果 | 来源与证据性质 | 不据此保留的旧机制 |
| --- | --- | --- |
| 可信插件，builtin/外部同路径；独立安装启用、多版本共存 | 需求账本 USER-STATED | 专有包协议、固定模块类层级、sandbox |
| 插件自定义具名扩展点→独立贡献→全部适用贡献聚合→普通服务；静态发现与按需激活分离 | 用户重申IDEA/VSCode参考；AttackContracts的providerPoints等真实consumer | 删除旧EP容器不等于删除扩展机制 |
| 普通同步/suspend本地调用最简；不同域／请求插件可选择不同provider，同插件入口共用选择 | 用户原要求、Diagnose/Provider及binding消费者 | 强制拆Operation接口、每方法dispatcher、全局禁止默认选择 |
| 选定执行的代码、配置、资源不随管理升级/卸载变化 | 用户冻结要求；晚加载native反例 | 第二份模块求解器、每持久domain一framework |
| 显式App UID/Shizuku等物理执行；普通R/业务自定终态与未交付结果区分 | 需求账本用户纠正、Diagnose session | 普通方法透明RPC、Container只允许Operation root或固定OperationRef格式 |
| 原始bytes为权威、稳定数据contract、显式转换、统一查询、copy-on-edit、成功保存再选择 | 需求账本 USER-STATED | 通用Service容器、自研组件codec注册机制 |
| Provider只产出值，UI切换保留业务准备；文件/设置/日志/语言能力 | 实际Diagnose及独立Provider | 巨型PluginContext、每界面独立runtime |
| JNI/JNA/System.load/loadLibrary及本地原生引用自由 | 需求账本 USER-STATED | 同进程数据强制编码、Host绑定业务symbols |
| 取消/在途工作/清理失败有owner，不能改写已交付业务结果 | Host runtime实际消费者 | 同一对象由DS和Host各维护一套终结容器 |
| 远程发现/更新、离线分发、全部ABI、data-only、未知文件usage | Host非UI已具名需求 | catalog.json通用资源模型、旧manifest整包塞扩展 |

没有查到“每个逻辑domain必须隔离静态变量”的用户裁定；该隔离不能冒充需求。Custom具体语言引擎仍未选，不为它预建跨所有语言的动态值协议。不同版本可变数据如何并发迁移是业务事务问题，不是Bundle版本或DS scope自动解决的能力。

## Decisions

<a id="capabilities"></a>

### 1. 核心主线与作者体验

推荐主线为Host生成并核验精确依赖/类型来源图，Android加载器只执行固定路由，caller侧生成factory执行构造与注入（本轮推荐）。移除Felix Framework、Connect、ResolverHook、默认DS中转和SCR/ConfigAdmin运行平台；高级DS不是本轮需求，不为它保留Framework，也不宣称新链兼容任意DS插件。业务能力不依赖包版本范围求解，类/资源路由只是精确图执行。成熟D8、字节码/metadata工具及现有Feature/Repository描述工具按价值保留，不因取消OSGi运行时重写所有构建/分发。Host仍持有选择、冻结、物理运行及材料责任。

| 能力/旧限制 | 本版决定 |
| --- | --- |
| 业务服务类型 | Operation标识供caller直接使用的业务能力；ExtensionPoint标识插件参与的扩展合同；普通内部接口不因被实现而自动发布 |
| 组件实现与依赖 | Operation实现单标记，扩展点合同与Contribution分别声明；薄适配保留明确发布与构造事实；生成factory执行实例化/注入，调用者持有业务实例，框架不建立长期强实例缓存 |
| 构造参数 | 原无参/PluginContext构造保持简单；固定服务或集合构造按业务合同由生成factory按精确参数执行，不复制注入容器；不得因此转移实例所有权 |
| object、companion、顶层函数、已有factory | 能力保留；仅对实际Kotlin构造形态保留限定生成适配；已批准默认factory IR由唯一SDK插件自动带入 |
| 原Operation/Contribution/ExtensionPoint | 保留显眼业务区分；KSP保留必要声明翻译、发布接口选择、Kotlin构造适配，不以删光KSP为目标 |
| 默认选择/ranking | 未显式选择且业务声明允许默认政策时，可在开执行前选择并记录；显式及冻结选择永不被ranking覆盖。需人裁定的业务入口仍呈现歧义，不随机运行 |
| 动态服务 | 管理/发现可变，已交付业务图保持固定；未找到独立核心需求要求DS动态Reference或ConfigAdmin，不预建对应通道 |
| 反射/第三方依赖/Custom | 可信插件能力不因换加载器新增全局禁令；普通反射、JNI/JNA等保持，默认SDK不宣称隔离恶意代码；确有平台缺口局部诊断 |
| 模块连接 | 从精确工件、源码依赖及业务绑定构建固定类型来源图；不将Import/Export/uses候选求解升为产品需求；新图不能按搜索顺序猜供应者 |

取消OSGi运行平台是本次有来源的方案/承诺修订，不是通过删测试证明能力已交付。若出现具名产品消费者必须使用包范围组合、动态Reference或其他标准运行能力，先记录实际反例，再重评独立Resolver或Framework，不提前架设备用平台。

默认作者不必同时标记业务注解和等价Component/Activate/Reference，也不手写DS XML、实现类清单或普通用途的LDAP。默认Operation/contribution不生成标准组件。标准DS输入不再是本目标的运行能力。只有业务选择/具名用途/稳定身份确需作者说明的信息才保留显式参数。

| 使用者 | 默认入口 | 底层承接 |
| --- | --- | --- |
| Operation作者 | Operation直接标记实现class；原有其他形态逐项资格 | 发布明确具体类型；普通final/suspend方法按Kotlin原生语义调用，不为关闭拦截改写方法 |
| 点owner | ExtensionPoint合同、ExtensionPointName与extensions(point) | 完整适用贡献集合由Host选择与冻结，不按ranking缩为一个 |
| 贡献作者 | Contribution类/已承诺factory；唯一业务合同可推导point，id默认实现名 | 薄适配写明确业务发布类型及definitionProvider入口，非业务辅助接口不附带发布 |
| 普通调用者 | resolve<T>()后普通同步/suspend调用 | 不强制改名get、withService或逐段借用块 |
| 需要context的作者 | 原PluginContext构造 | 生成构造定义，caller侧factory按精确key注入本provider的Context |
| 物理执行caller | container.execute { 普通或suspend代码 }，返回原R | Container独立，不要求OperationCalls/DTO/Serializable |

唯一公开构建入口为`org.lsposed.lsprivilege.plugin-sdk`，真实SDK源码/配置归`plugin-devel`，根settings通过`pluginManagement.includeBuild("plugin-devel/sdk-gradle-plugin")`加载同目录的SDK构建，随主工程导入、不另行手工链接；用户已明确删除根`buildSrc`，不恢复薄bootstrap；真实bundled已使用此入口，旧producer ID/实现已删除且不留别名，不把旧.glplugin包装为标准ZIP。KernelSnitch直接标记具体Operation类，不增加interface+Contribution拆分。真实业务测试以Diagnose及独立Provider为入口，不恢复example。

**发行 SDK ABI 保留接线（2026-12-27）。** 动态插件 DEX 与 Host 分别编译，Host R8 不能仅凭静态引用删改 SDK。原 release 基线将 `PluginDefinitionProvider` 改名为 `ca4`、`CollectionsKt` 改名为 `f60`，实际 APK 无原名 `PluginContext`。本批在原 api JAR 的 `META-INF/proguard` 交付 SDK/SPI、元数据及 SDK 已导出的共享库 public/protected 入口规则；JNA 的 JNI/反射入口保留全部成员。UI SDK 的 KMP Android 产物没有自动携带共享资源规则，因此通过原 android DSL 的 `optimization.consumerKeepRules.file` 引用同一规则文件，保留 plugin.ui 与 Compose runtime 入口，不新增 SDK 插件或模块。Android 不提供的 JNA AWT 窗口辅助类型、Log4j Core javac/GraalVM 处理器类型仅按实际缺失类作精确 dontwarn，不关闭 R8。

原 `:androidApp:assembleRelease` 在修正后通过（41s，`build/androidApp/plugin-sdk-release-android-abi.log`）；api.jar 与 UI consumer 导出规则逐字核验一致。最终 `LSPrivilege-v2.0.12(1849)-arm64-v8a-release.apk` 的 mapping 核对 PluginContext、Operations、ResourceReader、PluginDefinitionProvider、AttackUiProfile、CollectionsKt、Composer 均保留原名；apkanalyzer 核对 Operations 的 resolve/resolveOrNull、泛型签名及 Kotlin Metadata 存在。非作者 optional_operation_code_review 对四文件定点审查无确认阻断。这关闭本批已确认的发行产物 ABI 删除/改名问题，不代表所有动态符号或 minified Diagnose 运行已通过；完整压缩版调用链、真机与 Container 仍按原门保留未验证边界。先前失败日志分别记录 Diagnose JavaCPP 编译依赖缺失和 R8 缺失平台类型，不以最终成功抹去排障记录。

**发行 Host 实际启动补证（2026-12-27）。** API31 AVD 安装正式 release 后，首次因生成目录中 `strings.jvmSharedMain 5.cvr` 重复资源而崩溃。按指定清理脚本检查时，匹配目录触发 fail-closed；未删除测试结果目录或日志，仅定点删除四个已确认重复的生成 `.cvr` 文件并由原 Gradle 任务重建，启动恢复。随后真实 bundled 导入报 `Provider com.bea.xml.stream.MXParserFactory not found`：StAX 1.0-2 的 FactoryFinder 用固定 API 字符串拼接服务资源路径，而 R8 将该文件改名为 `META-INF/services/ml5`。原 app proguard 仅补 input/output/event factory 三个类名保留，provider 实现仍可混淆。`assembleRelease` 通过（34s，`build/androidApp/plugin-sdk-release-stax-services.log`）；最终 APK 的 `META-INF/services/javax.xml.stream.XMLInputFactory` 恢复，实际界面已进入 `DOMAIN_MISSING: default-app-uid`（`build/androidApp/plugin-sdk-release-stax-ui.xml`）。这是正式压缩包的启动及导入阶段证据，仍不是 Operation 调用通过；首次安装默认域与管理入口需按原路线接通，不通过测试预写默认选择掩盖。

上述 StAX 三条规则已由非作者 optional_operation_code_review 定点复核，确认 factory API 名保留而 Woodstox provider 仍可混淆，无确认阻断。后续缺口须保持“管理页只读目录，无需启动插件”的原合同：未选择调用域时也应能查看、启用及选择插件，不能通过自动启用全部 bundled 或预写测试域来绕过管理接线。

**管理目录与执行状态分离实施（2026-12-27）。** 原 AppContainer 的目录投影改接现有 `PluginManager.managementSnapshot()`，不再从 `PluginHostRuntime` 提取；删除运行时中的重复 inventory 字段与旧投影接线。原 Bootstrap 拆出已有 bundled 导入步骤，启动先发布静态管理状态再准备执行 RuntimeSet；目录刷新只导入和读取管理快照，不关闭或重建执行 RuntimeSet。启用记录 Missing 按原合同表示空启用集合，Corrupt 仍显示具名不可用，不伪装为全部禁用。没有默认启用或预写调用域。正式 release 构建通过（39s，`build/androidApp/plugin-management-without-domain.log`），API31 AVD 中无调用域时三项真实 bundled 卡片显示，下拉刷新后仍正常（`plugin-management-without-domain.xml`、`plugin-management-without-domain-refresh.xml`）。仅关闭静态目录与 runtime Ready 的错误耦合；管理按钮变更、域选择、Operation 及 Container 运行不因此标记通过。

本批代码提交 `f3ab9a0a`，非作者 optional_operation_code_review 对三文件定点复核无确认阻断。验证使用当时完整工作树的正式 release；本批提交包含 Host 接线和目录状态模型，不夹带仍在工作树中的页面布局与其他 UI 改动，不宣称三文件提交已经交付完整插件管理界面。

**原 Diagnose 压缩运行门（2026-12-27）。** shared 原 AndroidDeviceTest 通过 `-PminifyPluginRuntimeTests=true` 显式启用 AGP KMP optimization；测试规则复用正式 app 的 `proguard-android-optimize.txt` 与 `androidApp/proguard-rules.pro`，另仅保留 JUnit 测试/runner 的反射入口并容忍 AndroidX Window 四个可选 OEM 类型。未建独立工程、测试插件或替代 Host，未 keep Host 实现或资源 DTO。初期失败分别停在 OEM 缺类、JUnit 类/runner 构造器被裁剪、缺默认 Android 枚举规则导致 Jackson `SerializationFeature.values` 被裁剪；按产物和源码定位后修正规则，未修改业务断言。最终配置没有 dontshrink/dontoptimize/dontobfuscate。

命令 `ANDROID_SERIAL=emulator-5554 ./gradlew :shared:connectedAndroidDeviceTest -PminifyPluginRuntimeTests=true -Pandroid.injected.device.serial=emulator-5554 -Pandroid.testInstrumentationRunnerArguments.class=org.lsposed.lsprivilege.data.plugin.DiagnoseCallerRuntimeDeviceTest#resourceCallerReleasesPrivateGenericTypesAndMaterial --console=plain` 通过（27s，`shared/build/resource-minified-runtime-default-rules.log`；API31 AVD XML 2026-12-27T07:51:30，1 test / 0 failures/errors/skips）。沿原真实分发包、caller factory、ResourceReader 与 ResourceDataMapping 完成泛型子集读取，未请求 getter 不执行，撤出后旧引用仍可用，引用释放后 loader 入队及材料回收。此为 AGP KMP 压缩测试 APK 的实际链段证据，保留该工具对受测库的 mapping 处理边界；不将其等同正式 app 完整交互、全部混淆场景或物理真机。完整 UI 仍按步骤12的原非 UI 前置推进，不以这次资格绕过路线图。

压缩门接线提交 `1924435a`；非作者 optional_operation_code_review 对构建新增配置与测试规则定点复核无确认阻断，未另跑门。验证基于当时完整工作树，提交仅含这两个文件的本批增量，不夹带已有依赖版本调整。

**A301SO 数据平台实测（2026-12-27）。** 在实体 A301SO/API35（启动前 uptime 615534.58s，无同名测试进程）沿原 shared AndroidDeviceTest 的 R8 模式，只运行两个相关用例：真实 ContentResolver 的流式 import/export、用户取消、协程取消及 provider open 失败；真实 Diagnose 泛型 Resource 子集读取、撤出后引用保留、释放后 loader/材料回收。`resource-a301so-content-and-retention.log` 成功（8s，XML 07:55:08，2/0）。现有测试 provider 的读路径复用真实 Diagnose 分发包，写路径用管道接收；没有独立资格工程。原 URI 归档用例迁出旧 scan fixture，管理期望按捕获 revision 验证 replace/withdraw/restore 各推进一代，随后单独运行该受影响用例，`diagnose-a301so-content-uri-management.log` 成功（25s，XML 07:56:29，1/0），未重复前两项。两次命令均显式指定同一物理设备 serial 与对应 class/method，使用临时 store，不操作正式 app 数据或攻击路径。此证据不证明大文件内存界限、SAF/MediaStore picker 完整交互、断电恢复、所有迁移提交窗口或 native/攻击成功。

测试收口提交 `8a9e4e06`，非作者 optional_operation_code_review 对这两个测试文件定点复核无确认阻断；生产接口未改，工作树其他改动未夹带。

**Artifact 导入取消实施（2026-12-27）。** 原 `PluginDataRuntime.ArtifactManagerImpl.ingest` 在创建 writer 前、每次同步读取前后及取得发布锁后检查调用协程的取消状态；已取消的未发布输入沿原关闭／清理路径退出，不改变已经发布后的结果判定。真实 Diagnose 的普通 Operation 在 reader 正常返回一个字节时取消子 Job，验证取消传播、只读取一次、reader 关闭和原目录内容不变；reader 本身不抛取消异常。复用原 Host 准备及 `openDataRuntime(AndroidPluginDocumentIo)`，管理 runtime 关闭后仍由普通对象执行，不新建测试工程。首轮 helper 漏开 Data runtime，失败停在 `Host Data runtime has not been opened`，未触达本批行为；补齐与正式 Host 相同的初始化后，仅重跑该受影响方法。

命令使用 `ANDROID_SERIAL=adb-QV770MFGJ1-XxNlpb._adb-tls-connect._tcp ./gradlew :shared:connectedAndroidDeviceTest -PminifyPluginRuntimeTests=true -Pandroid.injected.device.serial=adb-QV770MFGJ1-XxNlpb._adb-tls-connect._tcp -Pandroid.testInstrumentationRunnerArguments.class=org.lsposed.lsprivilege.data.plugin.DiagnoseCallerRuntimeDeviceTest#cancelledArtifactImportStopsWithoutPublishing --console=plain`。实体 A301SO/API35 通过（35s，XML 2026-12-27T08:05:52，1/0）；原日志 `shared/build/diagnose-a301so-artifact-import-cancel.log`、最终日志 `shared/build/diagnose-a301so-artifact-import-cancel-data.log`。证据仅覆盖该取消路径，不承诺抢占打断阻塞中的同步 I/O，不代表 Resource codec 的 ByteArray 接口已改为流式，也不关闭整个 Data 批次。

代码提交 `1309213e`；非作者 optional_operation_code_review 定点复核无确认阻断，未重复运行门禁。提交仅包含取消处理及其真实 Diagnose 场景，未夹带既有 JavaCPP 用例或其他暂存改动。

**A301SO Provider／Data 整链实测（2026-12-27）。** 现有 `DiagnoseCallerRuntimeDeviceTest#independentContributionsAggregateThroughOrdinaryOperation` 首次在实体 A301SO/API35 的 R8 模式执行。首轮已通过独立 Provider 保存、字段子集读取、直接与转换导入、current/original 导出及删除后晚读，随后在测试自有 `PlanHeading` 的 snapshot 失败；R8 mapping 显示该测试 DTO 的成员已全部裁剪。原测试规则仅新增该类型的精确 keep，不改生产 mapper、真实插件 DTO 或业务断言；这取代前文“测试门未保留资源 DTO”的全称描述，不代表任意 Host 自有 DTO 的构建期保留已实现。代码提交 `d2ee99f7`，非作者 optional_operation_code_review 定点复核无确认阻断。

仅重跑同一方法后通过（38s，XML 2026-12-27T08:10:26，1 test / 0 failures/errors/skips，用例13.954s）。实际链还覆盖 Resource migration 成功/幂等、验证失败不改变旧值、Prepare 后禁用导致 STALE、旧 snapshot 保留、管理撤出与删除归档后普通 Operation 聚合两项 contribution，以及 native/JNA 晚调用结果。命令沿原 `:shared:connectedAndroidDeviceTest`，显式 `ANDROID_SERIAL=adb-QV770MFGJ1-XxNlpb._adb-tls-connect._tcp`、同值 `-Pandroid.injected.device.serial`、`-PminifyPluginRuntimeTests=true` 及上述单个 class/method。失败日志 `shared/build/diagnose-a301so-provider-data-chain.log`，最终日志 `shared/build/diagnose-a301so-provider-data-chain-model.log`。未重跑其他已通过用例，不宣称提交窗口进程死亡、断电、大文件内存界限、完整 UI 或整个 Data 批次已完成。

**A301SO 域／数据代与进程恢复实测（2026-12-27）。** 未修改代码，沿原 shared AndroidDeviceTest R8 模式，只执行此前尚无实体设备证据的 `settingsAndStorageMigrationsKeepDomainAndCapturedGenerations` 与 `killedMigrationProcessRecoversThroughOriginalHost`。实体 A301SO/API35 一次通过（14s，XML 2026-12-27T08:12:13，2 tests / 0 failures/errors/skips；分别3.404s与3.576s），日志 `shared/build/diagnose-a301so-domain-and-process-recovery.log`。命令显式 `ANDROID_SERIAL=adb-QV770MFGJ1-XxNlpb._adb-tls-connect._tcp` 与同值 `-Pandroid.injected.device.serial`，`-PminifyPluginRuntimeTests=true`，`-Pandroid.testInstrumentationRunnerArguments.class` 仅包含上述两项。

前者经真实标准分发及原 Host 命令覆盖两域隔离、域外且禁用的精确迁移目标、捕获后的旧代写入留旧代、新对象读新代、幂等与失败保留，Resource 原规则未改。后者确认独立 PID／相同 UID，杀死实际 Prepare 等待中的测试进程并等待 Binder death，再首次经原 bootstrap 准备同一 store；持久账本恢复为 FAILED/MIGRATION_PROCESS_DIED，之前已提交的 legacy Resource 仍可读取。此证据将原模拟器观察补齐为实体设备观察，仍只覆盖该 PREPARING 死亡点，不冒充 PREPARED／提交窗口、断电或所有故障点穷举；不因此增加新独立资格工程或默认重跑其他用例。原 Data 任务保持 in_progress，后继步骤按实际所需已验证产出与原路线依赖推进，未关闭整体完成审计。

**Resource 导入／默认导出取消实施（2026-12-27）。** 原 `ResourceImportCoordinator` 在创建 writer、同步读取前后及交给 Host library 前检查当前 Job；原 `ExportCoordinator.copy` 改为 suspend，在读取前后和 finish 前检查，继续使用原 prepared／sink／snapshot 关闭路径。未新增公共 API、运行时或 custom Exporter 限制。原 Diagnose 整链的 `CancellingDocumentIo` 仅委托真实 ContentResolver 读写并在正常返回时取消 Job，验证导入只读一次且 reader 关闭／无新 Resource，以及默认导出写一次后 writer 关闭／未 finish／源内容不变。

代码提交 `fdae3f70`，作者自检及非作者 optional_operation_code_review 定点复核无确认阻断。A301SO/API35 R8 原 `independentContributionsAggregateThroughOrdinaryOperation` 一次通过（43s，XML 2026-12-27T08:16:44，1 test / 0 failures/errors/skips，用例9.631s），日志 `shared/build/diagnose-a301so-resource-copy-cancellation.log`；命令沿原 shared connectedAndroidDeviceTest，显式同一物理 serial、minifyPluginRuntimeTests 和上述单方法。因为新增本批取消行为才重跑该受影响用例，其他通过项未重复。仍不承诺阻塞 I/O 可抢占或 custom exporter 的内部取消策略；Container 的 gl-luo.5 仍受 Data 原依赖约束，本批未改 worker 或宣布 Data 整体完成。

**包内 Artifact 标准接线（2026-12-27）。** 收口核对发现原 `PluginDataRuntime.projectPackageResources` 没有生产调用者，唯一 SDK 也没有其显式数据声明。现 `data.artifact` 引用原 `content.file`，最终打包核同 bundle 的声明及实际文件；原目录／捕获输入新增不可变 Artifact facts，原 DataRuntime 初始化调用收窄后的 `projectPackagedArtifacts`，继续使用既有 catalog/store。目录只发布显式输入，不按本次图缺失项删除其他图记录。包内记录填入插件 owner、PACKAGE retention 及精确 origin module；DataRuntime／snapshot／reader 保留实际材料，不用弱引用冒充晚读所有权。原未调用入口已被此生产调用替代，没有平行 store。`StandardPreparationInput` 同时补齐已有 Settings／Storage data lists 的不可变复制，保持捕获事实不能被外部列表改写。

代码提交 `db8d1c4c`，非作者 optional_operation_code_review 对身份、来源和材料持有定点复核无确认阻断，并定点复核补齐的 owner 字段。真实 Diagnose 发布原 fixture，普通 Operation 按自身精确 module 取得 package Artifact；撤出／runtime close 后取得 snapshot，snapshot.close 后已打开 reader 仍读完，校验 owner、retention、长度、digest 与原 bytes。A301SO/API35 R8 单例 `packagedArtifactSurvivesWithdrawalAndSnapshotClose` 首次通过（66s，XML08:28:09）；补 owner 事实与断言后只重跑此受影响用例，最终通过（51s，XML2026-12-27T08:33:17，1/0，用例2.761s）。日志 `shared/build/diagnose-a301so-packaged-artifact.log` 与 `shared/build/diagnose-a301so-packaged-artifact-owner.log`，命令仍为原 shared connectedAndroidDeviceTest、同一显式物理 serial、minifyPluginRuntimeTests 与上述单方法。没有运行独立资格工程；此例不证明多版本 Artifact 行为或 loader GC，结构化 package Resource／纯 data-only kind 也未因此完成。

<a id="operation-binding-contract"></a>

<a id="operation-access-and-host-choice"></a>

#### Operation：插件访问对象、Host 选择与先绑定再使用

此前“先绑定再使用”修订已取代函数入口每次 resolve 的旧目标，用户当时已批准该绑定改动恢复实施，并收窄 DI 范围；这一历史授权不覆盖下文新增的插件访问对象与 Host 冲突选择差异。Operation 仍是通用本地能力，统一资源读取仍走 contribution。沿用 `resolve<T>()` 命名，无需新增一套 bind 容器；语义是取得 caller/domain 已冻结选择对应的实例，然后正常使用。

**统一绑定语义。** class 返回具体类型实例；整体发布的 object 返回选定类型空间的 object；单函数返回已绑定接收者和实现的类型化 callable。可选形式 `resolveOrNull<T>()` 返回实例或 null，函数提供等价的生成绑定入口。绑定成功后普通调用不重新 resolve、不回读 live selection，不逐方法检查插件是否已禁用。重复显式 resolve 可以重新构造普通 class，不承诺框架全局或 caller 级单例缓存；一个已持有的实例/callable 多次调用复用它的接收者。object 遵守实际 defining loader 中的 Kotlin 单例语义，不承诺每个 caller 一个副本。

**可选不等于吞错。** 显式可选绑定仅在当前冻结选择中无可用候选时返回 null。单选歧义与失效的精确选择由 Host 在对应调用入口准备时处理，不再以插件捕获 AmbiguousOperation 作为正常交互。合同/实际 Class 不兼容由 Host 阻止对应准备；构造异常和循环依赖仍是实际构造失败，不降为 null。必需依赖缺失使依赖它的入口不能就绪，不阻止其他独立入口；不为发现候选执行 factory。损坏的工件/声明/类型来源图仍可阻止对应图准备，不能承诺任意坏插件都无影响。可选引用不能解决调用者字节码缺少合同类型导致的链接失败：合同 API 工件仍须可分发、可链接，缺的是实现候选。

**本轮范围与取代关系（SDK 引用阶段已实施；按入口事实及 Host 选择阶段已获实施授权）。** 用户要求返回可访问插件的结构化对象，提供 manifest 与 Operation 访问，保留直接 resolve；Host 准备阶段解决冲突，插件管理页提供入口，暂不增加隔离域 Tab。本节取代“歧义留到插件 resolve 时抛错即可”的目标；旧代码/测试证据只证明旧行为。公开环境图和插件可修改绑定计划不纳入本批；用户本轮补充允许 resolveAll，并要求查询原始/兼容实现来源，以下原位细化。对象列表支持枚举各插件及其全部公开 Operation 描述，不等于一次构造所有业务实例。

**可访问插件对象。** 拟议 SDK 入口为 `context.plugins.available(): List<AccessiblePlugin>`；每项对应捕获视图内的一个精确安装版本，提供只读 `manifest` 与 `operations`，同时保留原 `context.operations.resolve<T>()` / `resolveOrNull<T>()`。`manifest` 是统一只读访问视图：静态身份来自唯一 plugin.conf，展示信息按下文可选 PluginInfo 实现求值（group/id/version、模块、平台与公开声明仍为静态），不暴露 Host 私有路径、内部 binding graph 或可写管理状态，不建立第二份 manifest 格式。多版本保留独立列表项，不按 id 合并、不自动选择最新版本。列表是当前 caller 的可访问安装集合；全局已安装但当前不可访问的插件只属于 Host 管理清单，不能从插件对象反向扩大可见性。这是 SDK 可见性规则，不是阻止可信插件使用 JVM/native 的安全沙箱。

<a id="plugin-manifest-presentation"></a>

**插件 PluginInfo 本地化展示（用户最新修订，待原位实施）。** 本次按 EVOLUTION 原位细化 Context/manifest，不另建元数据服务。既定动态展示保留可选 `displayName`、`description`、`icon`；本轮另补静态产品信息，见下节，复用插件自己的 i18n，通过 `context.manifest` 统一访问；Host 冲突页主要选择插件，不让作者维护 Operation 解释文案。取代 uiDescription/KDoc tag 和强制 Host 文案资源提案。已核对事实：当前 PluginContext 尚无 manifest 属性，管理页直接以 artifactId 显示；已有 Operation.displayNameKey 不是插件显示名；包已有精确身份、files、localization 与生成 factory。以下均为目标，不将现有元数据字段误报为已接通。

作者实现入口的目标形态（SDK 名称在本节统一）：

```kotlin
interface PluginInfo {
    fun displayName(context: PluginContext): String? = null
    fun description(context: PluginContext): String? = null
    // 已声明的包内图标资源 id，由此实现所属的精确 module 解释。
    fun icon(context: PluginContext): String? = null
}

object Info : PluginInfo {
    override fun displayName(context: PluginContext): String =
        MyI18n.pluginName(context.localization.locale.value)
}

// 绑定后的只读视图，不要求调用者再次传 Context。
val name = context.manifest.displayName
val description = context.manifest.description
val icon = context.manifest.icon
```

MyI18n 是作者自己的库示意，不是 SDK 新增 i18n。没有 PluginInfo 实现时使用 manifest 静态展示值；存在实现时 UI 优先使用其本地化展示文本，不能再由 manifest 文本覆盖。作者实现只提供展示值，不实现 id/version/依赖等加载事实。`context.manifest` 的公开只读视图（与作者回调接口分开）保留静态字段，并给出非空显示名、非空简介、可空的精确包资源图标引用；视图图标已绑定资源 owner，不把裸 id 留给 UI 用当前版本重新解析。AccessiblePlugin.manifest 复用同一视图合同，绑定目标插件自己的 Context，不能传访问者的 Context 冒充目标。读取静态属性或枚举 available 不触发展示实现/业务构造。

**发现与唯一产物。** SDK 从作者本插件声明中识别显式实现 PluginInfo 的具体 object/class，允许零个或一个入口；多个入口需作者消除歧义，不能扫描依赖 JAR 自动选一个。复用原生成 factory 及既有构造能力，不新增 manifest 注解、Operation 标记或专用 DI。SDK 在唯一 plugin.conf 内记录入口的 module 与生成 factory 精确引用，构建无关核心接受同一事实；Gradle 不另造一份注册 DSL。新增可选 presentation 区只承载此入口及静态 displayName/description/icon 引用（description 必填），不重复发布目录；没有入口时使用静态信息；必填静态字段缺失的包不能继续按旧的可选字段合同接受。静态字段在 manifest 只写一次；必填 author、description、versionCode 不能因存在 PluginInfo 而省略。插件仍复用自己的翻译实现，不增加 Host 翻译表。具体 schema/入口生成接线在实施批次落实，本轮不修改 schema 或生成器。

**求值与失败。** Host 先显示静态缺省，displayName 最终回退 release.artifact；description 缺省为 manifest 必填描述，icon 最终用 Host 通用图标。加载前、被禁用或上下文不可准备时均可完成管理与冲突选择。只对现有加载路径能够提供精确目标 Context 的入口求值；若其构造依赖仍需选择，不为显示名称发起另一个选择循环，不构造整套业务 Operation、不自动启用插件。待原准备完成再刷新动态信息。动态回调在既有 presentation owner 的后台工作中调用，不在 Compose 重组或 UI 主线程执行；静态页面及选择按钮不等待其完成。字段 null/空名称/普通异常只令该字段回退，取消沿既有机制传播；不能保证强行中断不合作的第三方代码，不增加超时、后台重试或常驻管理器。初始化未完成/回调重入读取自身展示字段时给静态缺省，不递归触发新求值；读取 context.manifest 的静态身份不受影响。

视图显示最近一次属于本精确 Context 与当前 locale 的结果，尚无结果时为静态缺省。Host 复用既有 locale StateFlow 在页面/Context owner 内重新求值三项；语言变化后立即使用缺省直至新结果完成，旧语言迟到结果不覆盖新结果，插件更新的迟到结果同样不能覆盖另一安装。作者可用自己的 i18n 实现返回文字，不强制提供 Host 资源 key、不自动翻译、不要求框架理解作者的 locale 库；框架只传递 Context 的既有 locale 输入。首批不承诺插件任意内部状态变化会自动推送刷新。

**所有权与图标。** 展示实现/Context 只随原 owner 或普通对象引用持有，不放全局 provider/Class/闭包缓存；发布到 UI 的是文本与已绑定的图标资源值。图标沿既有 files 打开精确包资源，复用页面图像解码与流关闭，不引入独立图标仓库/下载器；读取或解码失败用通用图标。旧视图/图标引用继续保留原材料，禁用或更新不使已持有对象强制失效；管理页新捕获视图才采用新安装。普通名称、翻译或图标变化不改变选择键、候选资格、Class 身份或冻结绑定。动态展示值不是新的加载权威，简介也不是 Host 对功能/性能/兼容性的背书。

**最小接线顺序及范围。** 先在原 SDK/唯一 plugin.conf 增加可选实现入口和只读视图；再接原 Context factory、精确 files/locale 与共享 presentation；最后原管理页和冲突页共用展示投影。原位删除管理页固定 `name = artifactId` 作为唯一名称的接线，保留 artifactId 缺省；撤掉 UI 文档 tag 提案；冲突页默认显示 contract 名，有现成译名则使用，否则显示声明原名或 ID，只有方法签名及实现细节收进详情。原已有 Operation.displayNameKey 的其它消费者不在本轮批量删除。description 只进插件详情；总览每个合同只显示当前插件或待选择，点入单项页选候选、完成回填草稿、返回总览统一保存；所选插件与候选均显示完整包标识 group:artifact 及精确 version，候选附 icon/name，身份不随动态名称或语言变化；不扩展 releaseNotes、生命周期回调或第二 i18n 框架；本轮新增工具／设置页面及Attack入口由下节承接，不再受先前“无菜单／设置”范围限制。设计验收反例为：名称 getter 依赖尚未裁定的 Operation、切语言时旧请求迟到、同名不同版本图标晚读取；这些情形均不得改变候选/冻结或阻止用户选择。后续获准实施后只在 Diagnose 原链补展示新增差异的必要验证，不重跑已通过基础运行门。

<a id="host-ui-contracts"></a>

### Host页面所需共享合同（本轮目标，未实施）

页面、字段排列及接线验收唯一正文在 [Host页面设计](../ui-followups/host-pages.md)。本节仅定义SDK／运行时合同，不在UI文档再维护一份接口。

**静态Manifest产品信息（用户最新裁定）。** 唯一 plugin.conf 必须声明 `versionCode: Long`（有符号64位整数）、`author`、`description`，作者／描述为非空白文本；缺失、类型不符、数值溢出在 SDK 与 Host 原严格校验处拒绝，不推算、不用 group 冒充作者、不用 PluginInfo 补齐缺失必填字段。`versionName` 只用于展示；安装助理、仓库与 Host 的升级／降级／同版本判断统一比较 `versionCode`，原 ComparableVersion(release.version) 更新比较分支被取代。versionCode 高／低／相等分别表示升级／降级／同版本候选，相等但材料不同可替换或同时保留，相同精确材料不重复安装；不将版本号用于 Operation 合同兼容判断。既有 release.group/artifact/version/variant 与摘要仍标识精确材料，release.version 不再决定更新顺序。静态 displayName、versionName、icon、updateUrl 沿既定展示和来源合同；versionName 缺省可显示 release.version，但不参与数值判定。签名 catalog 从同一 plugin.conf 投影这些字段，下载后核对，不手填另一份版本／作者描述。

作者回调接口 `PluginManifest` 原位改名 `PluginInfo`，只提供插件自己的 i18n 展示，不定义或覆盖 ID、versionCode、依赖、来源、平台和候选资格。实现存在且展示结果可用时，UI 使用该接口的文本；没有实现时使用 manifest 静态文本。保留现有 `context.manifest`／`AccessiblePlugin.manifest` 只读访问入口，不为这次改名增加第二个查询对象：其中身份、版本号、作者、来源来自静态 manifest，displayName／description／icon 是按精确 Context 和 locale 求值后的展示结果；原始静态描述仍由唯一 plugin.conf／Host 安装描述模型持有，不将同一视图属性同时定义为原始和有效文本。作者只实现 `PluginInfo`；本次不增加可本地化 author 方法，作者栏按 manifest 原文。现有 displayName／description／icon 方法继续允许逐字段缺省：null 或普通求值异常使用该字段的静态值，空白名称回退静态名称，description 返回空字符串表示作者显式不展示正文；取消沿原机制传播。正常返回的接口文本优先，不能由静态值覆盖。此处沿用原显示／失败行为，仅明确字段含义；实现回调仍在原后台 owner 求值，不在页面重组构造插件。`PluginManifestView` 保留为读取包信息的视图类型，只有作者实现接口改为 `PluginInfo`；不保留旧作者接口的别名或双识别路径。必填字段在已解析的 Host 描述与只读视图中使用非空 Long/String；没有静态元数据的手工 Context 不再凭 PluginIdentity 捏造空 manifest 默认值，应由实际 Context 提供视图。现行 Int?／可选作者描述／release 字符串排序是待替换实现，不是新需求限制。此修订会重新打开原身份／详情接线任务；之前的运行证据保留但不证明新合同完成。

构建无关sdk-core承接这些输入，现有lsprivilegePlugin Gradle入口仅适配；不增加Maven/Ant扩展、targets DSL或第二描述文件。同步原生成器及严格解析器字段集合，不只改DSL接受项。

<a id="extension-info"></a>

#### 后端名称与描述（最新用户裁定，取代通用 info 提案）

**目标接口（仅设计，尚未实施）。** AttackDefinition 直接提供必填的 Composable `name`、`description` getter，返回 String，让 Host 的现有 Text／Badge 决定排版。作者可直接调用自己的 Compose 本地化能力；不新增 info 包装、注解、翻译注册或自动 DI。id 仍为稳定的非本地化身份，切语言不更换绑定身份。

```kotlin
interface AttackDefinition<T, R> {
    val id: String
    @get:Composable val name: String
    @get:Composable val description: String
    val status: StateFlow<AttackStatus>
    val executeParam: T
    @Composable fun ConfigurationContent() {}
    @Composable fun Content() {}
    suspend fun execute(param: T): R
}

```

Host 在自己的 Composition 中读取已选实例的 name／description；插件读取可观察的语言状态或自己的 stringResource，使语言变化正常触发重组。普通不可观察变量不会自动触发刷新，不为此补轮询或 DI。未构造候选继续用 plugin.conf 静态名称／描述，不为列举启动 Composition 或构造全部后端。非 UI 身份、日志与绑定仍用 id／静态信息，不在后台线程调用 Composable getter。旧后台读取 name／description、监听 locale 后缓存字符串的方案被本节取代。Composable getter 应只返回文本，不渲染控件或执行准备工作；不能用 try/catch 包围 Composable 调用来承诺吞掉任意插件异常。空白值使用精确静态回退；旧二进制兼容检查复用已有准备链，异常不伪装成成功本地化。

#### 后端实例统一（用户已批准实施，当前接线中）

本节取代本change中后端必须`open(context) -> AttackSession`及`providerPoints`的旧合同。2027-01-01用户要求：AttackDefinition自己持有状态、提供UI与执行；Provider属于插件业务，插件可嵌入Host提供的选择器。最新用户已授权本节 Attack 接线实施：删除 open／AttackSession，Host 将 execute(T) 放入原 Container，UI 保留在 App，通过 @Container.Callback 更新原实例。PluginEnv 与 Context 粒度迁移按下文独立合同接线，实际进度及证据见 Beads `gl-luo.11`；既有旧接口测试证据不算新接线完成。

**作者接口。** 保留原扩展点ID，目标泛型为 AttackDefinition<T, R>。Host能力的作者访问方式以本节“插件级Context与无参PluginEnv”为准，不扩展自动DI。删除open、AttackSession、onResult和onResourceSelected；status、配置与执行都归同一个definition。execute返回R，Host负责接收结果和既有错误展示。Container不是execute的固定参数，也不改成无参execute；Container作为已有通用能力保留；Host 捕获选中 definition 与一次读取的 T，通过普通 lambda 在 worker 执行，原 App 实例继续供 UI 使用。未标注字段只修改 worker 副本，App 业务状态通过 @Container.Callback 原实例方法更新，不假装共享内存。

**插件级Context与无参PluginEnv（用户已批准实施）。** 入口统一命名为`PluginEnv`，不保留旧名别名或转发包装。 同一捕获环境、同一隔离域、同一精确插件共用一个Context；不同Operation／contribution不再创建独立Host环境。插件完整身份按下文最新决定采用 authorPackage／groupPackage／id／versionCode／contractHash 五项；三个命名层级独立，外层分发 ZIP、JAR 摘要和平台 target 不参与身份，不按显示名或 versionName 判断。同一插件的不同模块共用插件级Context；模块来源仍精确保留。删除发布项级configuration及选择记录：后端业务配置归实例，其他业务配置由作者自行持有或存入原Settings／Storage；不另建插件配置JSON管理协议。合同选择键缩为域＋精确请求插件＋合同，必要时保留现有精确provider限定；同插件各入口共用该选择，不因选择入口不同变更Context。旧按caller发布项选择和传binding／owner的候选被本节取代。

**保留按入口检查。** 发布项和方法仍用于声明身份、构造依赖、引用事实及prepareEntry，不把这些精确元数据删除。检查本次入口实际需要的合同，读取插件级统一选择；不把插件所有入口的依赖并成强制启动条件。动态resolve走同一冻结插件选择，缺失／歧义仍沿原Host准备／选择流程；未使用合同不提前拦其他功能。不同入口的实际类型要求分别核验，一个入口不兼容不制造另一套Context或静默重选。跨插件仍各用自己的选择，依赖插件代码不会因被别的插件调用就取得调用者Context。旧持久记录若同插件同合同存在不同选择，不能取第一条或静默覆盖，需沿原选择入口提示重新选择；过时发布项配置不自动搬成插件业务配置。

**类加载核对与最简单接法。** 当前AndroidCallerPreparation每次捕获打开PluginModuleRuntime；Android/JVM模块loader已有containerOrigin，固定Class来源与捕获材料可复用。PluginModuleRuntime明确把org.lsposed.lsprivilege.plugin.api/ui前缀委派给Host，且禁止模块与依赖同名类。因此不能在共享SDK API里直接放一个持有当前Context的object，也不采用每模块同名私有类后放宽重复检查。

SDK在每个使用Host能力的代码模块生成一个很薄的PluginEnv入口，使用由现有插件／模块身份确定的唯一生成包名，避开Host API前缀；由该模块自己的loader加载，不进入纯Operation合同JAR。作者只需IDE导入本模块生成的PluginEnv，调用始终是PluginEnv.context。生成工作放原构建系统无关SDK核心，Gradle只接已有生成源码／编译输入，不新增构建DSL、插件注册或编译器插件。生成包名模块间唯一，同插件不同版本可同名但由原不同loader隔离，未修改合同／DTO身份或依赖重复类规则。不同模块的薄入口返回同一个插件级Context，无Context构造参数、owner、binding参数、线程环境或堆栈猜测。

入口getter以自身PluginEnv::class.java.classLoader为固定锚点，经共享SDK内部的小接口访问该loader绑定的原runtime和所属精确插件。该接口由现有Android/JVM loader实现，替代而非并列建立全局查找表；不能引用Host实现类到插件工件。Host在原runtime中把Context创建从publication收缩为精确插件，原位复用现有Context服务创建职责，不新增manager。getter不保存第二份可切换静态Context，也不触发候选业务构造。loader所属插件来自捕获模块图，不从线程或调用栈推断。

**三层命名、数值版本与合同摘要（用户已批准；本段取代旧身份方案）。** 作者包名 `authorPackage`、插件组包名 `groupPackage`、插件本地 `id` 是三个独立字段；完整插件标识为五元组 `(authorPackage, groupPackage, id, versionCode: Long, contractHash)`。作者包名不是展示作者名；插件组不是旧 Maven group 的别名；本地 id 不包含隐含作者／组，不从两个字段拼接后再反拆。三个字段分别校验包名／本地标识并精确比较，不要求作者包名和组包名互为前缀。例：`("dev.alice", "org.ghostlock.diagnostics", "probe", 42, H)` 与 `("dev.alice.org", "ghostlock.diagnostics", "probe", 42, H)` 不同，不能因拼接字符串相同而合并。

`versionCode` 是唯一作者输入的有符号64位整数版本，进入完整身份并沿原规则用于同一三层命名下的升级／降级比较；不再以旧 release.version 字符串排序或把它当第二个运行版本。现有展示模型若仍有 versionCode 属性，只投影同一值，不允许 presentation 再声明另一份数值。`versionName` 仅显示，可使用 `"1.2.0"`；缺省显示数值版本的十进制文本。`contractHash` 由工具生成，作者不手填或覆盖。旧 release 的 group／artifact／version／variant、Gradle GAV 和 target 不能替代这五项；平台及 ABI／minimumApi／minimumJava／构建 variant 仍是材料适配事实，不加第六个身份字段。

模块逻辑身份为完整插件标识＋conf module id；Operation、extension point、contribution 保留模块下既有声明和精确发布定位，逻辑选择不带材料摘要。既有 implementation FQN／factory／publicationId 仍可作为原声明和捕获中的入口定位事实，但不进入 contractHash，也不因此产生另一个插件身份；原来同插件同合同的多个发布项及其 Host 精确选择仍保留，不借本次摘要设计新增“一合同只准一个实现”的限制。PluginIdentity／InstalledFeatureIdentity／ModuleIdentity／ExactRef、安装管理项、域可见集、选择、shortcut 与 Container 服务来源都原位承接相同五项插件身份，不保留一条经 module 或 action 派生材料摘要重新分叉插件的路径。模块移动若改变公开声明的逻辑 module id，属于公开入口变化；仅移动物理代码根不是。

**合同叶子来自现有支持的公开投影。** 已核对 KSP `DeclarationProjectionWriter`／`CanonicalOperationSignatures` 与 SDK-core `OperationClassProjection`／`OperationContractMetadata`：声明、canonical callable 及 default 参数事实已有来源；SDK 在 D8 前也已有公开 API、关联 DTO 和 Kotlin Metadata 投影。现有 declarations.json／api.jar 整体均不是摘要输入：前者混入 publication 实现／展示字段，后者还含 operation-origins.json 的 producer 坐标与 sourceArtifactSha256。新增的只是从这些原事实中提取稳定合同分量，放在原生成链及唯一 plugin.conf 内，不新增作者清单、运行注册表或独立 ABI 工程。

合同投影以本插件已支持的公开 Operation（具体类／object／函数形式仍保留）、extension point 及 contribution 的对外声明为根，按下列边界形成叶子：

| 纳入规范合同 | 明确排除 |
| --- | --- |
| 逻辑 module id、声明 kind／id；contribution 对应的目标合同 kind／id／类型；extension point 的 SINGLE／MULTIPLE | implementation／declaredProductType 的具体实现来源、definitionProvider、原物理 publicationId、class／object／factory 实例化方式和构造注入依赖 |
| 原公开 callable 的名称及映射名、参数顺序与类型、返回类型、可空性、泛型／bounds、receiver／context、vararg、suspend、可见性；默认参数存在及位置；原声明允许的执行域 | 方法／getter／构造体、默认参数表达式或执行结果、私有状态、未进入公开合同的 helper、静态初始化和运行日志 |
| 既有 API 投影中本插件拥有且被公开签名引用的 DTO／接口／枚举形状：类型名、公开／protected 成员、构造签名、属性、类型关系及原已支持的语言／数据映射注解；ResourceReader 已投影的 key／value 类型及 schema | DTO／serializer 的实现体、仅因运行打包需要同装的辅助代码；任意第三方库完整 ABI 或整个 class 文件；不依赖 MethodNode／Metadata／KSType 的原始字节序或 toString() |
| 外部合同／签名类型按既有声明类型与合同标识记录其引用；实际共享 Class 与类型兼容仍由原准备链核验 | resolved component/buildPath/projectPath、JAR／ZIP／编译输入摘要、producer/origin、材料路径、代码根顺序、native／ABI／target、资源／Artifact清单及原bytes、本地化、图标、展示作者／描述／versionName、时间戳 |

具体 Operation 的 canonical 对外类型名本来就是调用合同，不能因它来自作者类而删掉；被投影出去的 `__Implementation`、contribution 的具体实现名及 factory 则不纳入。一个 DTO 只改变方法体而公开形状不变时叶子不变；改变公开属性类型／可空性、成员签名或数据映射时叶子变化。外部类型仍按当前支持的合同引用建模，不把本次扩大为任意依赖 ABI 的传递证明。纯资源插件采用同一规范定义的空公开合同投影，不以资源 bytes 补出一个“合同”。

KSP 的 `canonical-callable-v1` 目前会把部分泛型／context／属性记为 UNAVAILABLE，不能把这些标记、诊断文本或空字符串当作相同完整合同。对 SDK 已支持并已生成公开 API 的这些形态，在原 SDK-core 中复用结构化签名与 Kotlin Metadata 事实完成同一规范投影；不取消原 generic／具体类调用体验，也不顺手支持此前未承诺的全部 ABI。真正未映射的合同部分具名报告生成缺口，不能静默略去后签发完整 contractHash；其解决范围是本批已有支持输入，新增语言形态仍沿原能力边界处理。hash 相同也不是行为等价、二进制可赋值或升级安全证明，Host 实际 Class／合同检查不被摘要替代。

**规范化和聚合边界。** 原 SDK-core 在同一次公开合同生成中形成规范叶子，Android D8／JVM 打包前共同消费；Hash 输入不含平台名称，同一合同的 Android／JVM 必须得到相同叶子和摘要，若公开合同本身不同则摘要可不同。算法有明确规范版本，属于 contractHash 编码协议，不成为插件身份的另一维。叶子使用结构化记录，不用未转义的字符串拼接：字段按固定规范顺序、字符串按精确 UTF-8 编码、布尔／null／整数按规范形式编码；声明与类型集合按逻辑 module／kind／id／规范类型／签名排序，同合同事实及其合法重载集合一致归并，真正重复冲突沿原规则处理，不按实现遍历顺序选一条；集合型域／接口等排序去重；参数、type argument、tuple／构造参数等语义有序序列保留顺序。不把 class 文件、JAR entry、JSON map 插入或 KSP 遍历顺序当成合同。

**用户已批准合同级 Merkle 聚合。** 一项受支持的公开 Operation／extension point／contribution 合同声明形成一个叶子，包含该声明的规范签名和按现有投影取得的关联公开类型／ResourceReader schema；不为每个方法、资源文件或 class 创建一棵树。叶子稳定键为有明确字段边界的 `(moduleId, declarationKind, declarationId, targetContractKind, targetContractId, canonicalContractType)`，非 contribution 的目标字段取自身合同；其中类型是原公开合同类型，不是实现类。多个发布项指向同一合同叶子时归并其原规范合同／合法重载事实，不按实现 FQN 增加叶子；形状冲突保留原诊断语义，不发明新准入限制。叶内关联类型按规范类型名排序，引用以类型标识表达，循环 DTO 不递归展开为无限文本。

聚合直接采用 [RFC 9162 §2.1.1](https://www.rfc-editor.org/rfc/rfc9162.html#section-2.1.1) 的 SHA-256 域分隔和树形：`H = SHA-256`；空合同集合根为 `H(空字节串)`；单叶为 `H(0x00 || canonicalLeafBytes)`；多个叶子按稳定键的 UTF-8 字节序排序后，在严格小于叶数的最大2次幂处分为左右两段，内部节点为 `H(0x01 || leftRoot || rightRoot)`。奇数末叶不复制填充。`canonicalLeafBytes` 是带规范版本的、对象字段名按 UTF-8 字节序排列且无空白的 UTF-8 JSON 记录；字符串用 JSON 标准转义的唯一写法（引号／反斜杠、控制字符用固定小写 `\u00xx`，其余字符原样 UTF-8），不将显示字符串或任意 map 输出直接加入树。叶子正文包含其稳定键，不能因排序外置而丢失合同标识。

根以64个小写十六进制字符写入唯一 plugin.conf 的 `identity.contractHash`；合同投影规范版本作为生成格式事实参与每个叶子的编码，包格式门固定其含义，不成为第六个插件身份字段。未来更换规范不能静默重算已发布标识。SDK 自动生成，Host 在原描述读取处从同一规范合同事实重算核对；哈希／树的纯运算不依赖 Gradle、编译器运行时或业务实例。只复用此树形与域分隔，不引入 CT 的日志、签名体系、proof、树数据库、增量缓存或新 manager。相同合同的 Android／JVM 消费同一 D8 前叶子规范，不将 target 或 producer/sourceDigest 混入根；不使用 API JAR／整份 conf／资源包摘要代替合同根。

**唯一 SDK 入口的原位适配。** 保留 `org.lsposed.lsprivilege.plugin-sdk`／`lsprivilegePlugin` 和构建系统无关的 sdk-core，作者写四项，工具生成第五项：

```kotlin
lsprivilegePlugin {
    authorPackage = "dev.alice"
    groupPackage = "org.ghostlock.diagnostics"
    id = "probe"
    versionCode = 42L
    presentation {
        versionName = "1.2.0"
        author = "Alice"              // 展示名，不是 authorPackage
        description = "Local diagnostic operations"
    }
}
```

最终唯一 conf 的身份段为 `identity: { authorPackage, groupPackage, id, versionCode, contractHash }`；`target`、模块材料、展示和运输坐标在身份段之外。三个命名字段与 Long 值经原适配传给核心 identity 输入；同一生成结果写入 producer marker、引用产物与最终 plugin.conf，不在 Gradle 和核心各自算 hash。`PluginBundleBuilder`／`OperationReferenceArtifacts` 的旧 releaseJson 原位换为这四项声明输入；公开合同生成结束后添自动 contractHash。Maven／Gradle GAV 继续作为标准组件／运输坐标，通过原 producer marker 明确关联完整插件标识，不再从 project.group 或 artifact 名猜三层身份，也不将 authorPackage 与 groupPackage 的拼接冒充唯一命名空间；作者不需要在另一套 plugin manifest 重复填写身份。默认发布文件路径在原适配中按显式字段无歧义编码，既有 KMP target publication 映射保留。非 Gradle 接入提供同样 identity 结构和原源码／模块／已解析依赖事实，不依赖 Gradle Project 或 task。

生成 PluginEnv 包名使用三个独立命名字段和逻辑 module id，保持边界及现有可读／无碰撞转义，不把 versionCode／待生成的 contractHash 放进源码包名；因此合同生成不依赖自己的摘要，两个完整身份的同名入口仍由原 loader 隔离。普通作者继续只导入本代码模块 PluginEnv，class／object 自选，无新 Context 注入或手工注册。

**安装、平台材料与冻结。** 原安装状态／提交入口以完整五元组为键确定当前采用的已验证物理产物，管理快照、候选与新捕获消费这一权威。五项完全一致时只允许不安装或沿原替换入口接管当前材料，不能作为两个插件并行；同 bytes 从不同 ZIP 重复带入也不增加插件／Context。五元组不同可以作为不同完整身份按原域及选择规则管理；同三层命名且 versionCode 相同而 contractHash 不同，显示为同版本不同合同，不伪称升级或自动选一份。合同兼容依旧逐合同／实际 Class 检查，不以整个插件 hash 不等直接判断不兼容。

原 `FeatureManagementState` 材料 locator、检查后提交的 revision 比较和 installed／withdrawn 处理继续承接当前材料事实，不新增 manager／账本；材料长度、校验摘要、路径、签名及来源仍严格核验，但不参加逻辑身份。target 在原材料适配处决定是否能在当前 Host 使用；即便同一完整身份有 Android／JVM 材料，也不显示两个逻辑插件或以 target 建两份业务选择。当前 Host 选择适用材料后固定进图，多个适用且不同的产物仍经原安装替换处理，不靠发现顺序／摘要大小／安装时间选第一份。

同一捕获、域和完整身份共用 Context；manifest／PluginInfo／选择／Resource 来源均使用这五项，模块再加逻辑 id。files／localization 只聚合本次指定完整产物的模块，不混合同一身份在不同捕获中的新旧材料。捕获后固定当时的代码、资源、native、模块图、服务路径和选择，不回读当前安装映射；替换、禁用和撤出只影响后续捕获。旧普通对象与 worker 继续保留原 Class、原材料与原资源 revision，物理保留仍沿原 retention；不能因为五项身份相同就把旧 Class 或普通引用换成新代码。Settings／Storage 按原数据 family 规则共用普通数据，不承诺把旧对象的业务数据值冻结。

**旧记录与本批切换边界。** 旧 release 或旧 GAV 不能证明新增 authorPackage／groupPackage／自动合同摘要。缺任一项的旧包应在原安装诊断中明确要求用新 SDK 重建，不假造缺省作者／组，不从展示 author、Maven group、包路径或 ZIP 来源反推。原安装／域／选择／shortcut／资源来源记录保留其原字段与原数据；只有重建产物具备五项且已有明确对应关系时才按原修改入口写新身份，无法精确对应的条目保持具名不可用，不能清空整个 state、丢弃资源原内容或自动重绑到“看起来相同”的插件。临时未提交方案的 contentSha 身份及来源反查机制不作为兼容格式维护。开发期 SDK 包格式在原格式门升级并要求重建，不并列读写两套 plugin.conf。

原 API／Host／SDK／真实 bundled 作者／管理消费者与冻结 wire 同步承接上述五项身份，旧运行 release 身份与摘要参与逻辑等价的入口原位退出；物理校验和旧数据原内容读取继续保留。实际实现、独立审查和验证记录以 Beads `gl-luo.11` 为准，此前仅针对旧身份通过的证据不替代新链验证。必要验证限原真实 Diagnose：三层中任一字段分别不同不合并；改变实现体／资源／展示／打包顺序 hash 不变，改变受支持公开签名或 contribution 合同 hash 改变；同合同 Android／JVM 相同；相同完整身份只替换／不安装、不同完整身份按域并存；替换后新捕获用新材料、旧捕获跨线程及 worker 晚读原材料。继续复用原用例，不另建资格工程，不重跑无影响 Callback／native 矩阵。

**生成与引用事实同步。** 原SDK入口分析需识别生成PluginEnv.context.operations／extensions与旧Context访问的等价性，继续记录所属发布项／方法的实际引用，不能因全局getter而全部标为unknown或提前要求插件全部依赖。使用唯一生成包名时，业务编译前先提供薄入口，API引用产物不递归收入它。普通依赖库不自动附会调用者插件身份：访问入口属于编译时引用的模块；第三方通用库需要Host服务时由业务显式调用／传普通参数，不做隐式caller替换。

**启动与worker顺序。** 模块图／声明检查仍不访问业务Host服务；生成provider元数据与构造执行保持分离。原捕获runtime及插件级Context入口就绪后，才允许业务factory、object初始化或插件代码运行。Context可按需创建，但其固定来源必须已绑定；未就绪访问明确失败，绝不降级为App默认或当前选中插件。Container恢复时，先按既有冻结载体重建精确模块图、域、插件选择和服务路径并绑定loader，再恢复／执行业务对象与lambda；lambda即使仅静态调用PluginEnv而没有显式捕获Context，也须从其类来源保留相应插件环境。原载体若未携带所需插件级服务事实，原位补齐，不能依赖静态字段序列化或worker安装目录。这个顺序是待实施接线，当前containerOrigin指针本身不算已完成。

**保留资源可见性，模块服务不冒充插件身份。** 已核对 `StandardPreparationCopies.materializeReleaseContents`：当前 files／localization 聚合同一精确 release 的全部模块，并明确拒绝重复路径、资源 ID 和 locale，不是逐模块互相隔离；旧文字把它们当成模块独占服务的前提被本次物证取代。为保持现有功能，共享 Context 继续提供同一捕获 release 的 files／localization 实例，经 PluginEnv.context.files／localization 访问；不删除聚合、不移动 Diagnose 资源声明、不扩大到其他插件或版本，资源声明和图标的原模块来源元数据继续精确保留。精确模块身份、Settings／Storage 及原带模块来源的 logger 经 PluginEnv.module 访问（薄模块视图，复用原模块服务）。模块存储路径与日志来源保持不变，不为共享 Context 虚构首模块或扩展日志模型；不能以取得共享文件视图为由把某个模块当作插件身份。保留当前重复资源拒绝规则，不新增资源发现器；仅模块来源不同不产生不同 Operation 选择或发布项配置。作者自己的本地化仍可直接使用 Compose 资源。此处是保持旧资源可见性所需的职责映射纠正，相关接线与验证仍待完成。

**现有实例入口（用户补充；实现与验证待完成）。** 用户进一步要求 info、manifest、resources 等同样从所属环境取得实例，不向作者注入 Context，也不要求作者手动创建。PluginInfo 的 displayName／description／icon 改为无参方法；现有生成 factory 按精确插件取得并缓存该实现，class／object 仍由作者选择，不强制 object。共享 Context.manifest 复用这个已缓存实现，无需新增公开 context.info。清单视图、Host 结构化 ResourceLibrary、包内文件与本地化继续分别通过 PluginEnv.context.manifest、PluginEnv.context.resourceLibrary、PluginEnv.context.files／localization 访问，不另造 resources 别名或统一包装，不混淆包内文件与 Host 资源库。

```kotlin
class ExampleInfo : PluginInfo {
    override fun displayName(): String? =
        PluginEnv.context.localization.locale.value.let { if (it.startsWith("zh")) "示例" else "Example" }
}
```

```kotlin
// 目标API，尚未实施。SDK生成本模块PluginEnv，IDE导入即可。
// 作者不写构造参数或绑定代码。
@Contribution
class ExampleBackend : AttackDefinition<ExampleInput, String> {
    // 名称、状态、两个无参UI见下方完整示例。
    override suspend fun execute(param: ExampleInput): String {
        PluginEnv.module.logger("ExampleBackend").info("Starting")
        return param.text.uppercase()
    }
}
```

**原位删层与冻结。** 删除DefinitionInput的Host服务作者注入分支、按发布项Context创建／configuration投影、选择键中的caller发布项，以及Host管理页对应重复选择；保留生成factory、按入口依赖图与具体发布身份。Container服务身份同步按捕获插件／必要模块服务归属恢复，不保留第二套发布项Context格式。域间或捕获间不共享运行Context；同域同插件存储的共用数据规则不变。旧对象／类持有旧loader和捕获runtime，更新／撤出不覆盖其入口；晚资源／native继续用原材料。无进程全局强引用表、ThreadLocal、生命周期强制失效或新管理器。

**必要验证（待实施，不新增资格工程）。** 仅在真实Diagnose受影响链核对：同插件两个发布项共用Context及合同选择；未使用的缺失Operation不拦其他入口；跨模块薄入口返回同一Context与原 release 聚合资源实例，模块身份、存储路径和日志来源不混；不同域／版本／捕获不串；跨线程及撤出后首次静态入口访问仍用旧材料；worker静态访问无显式Context捕获时恢复正确服务。构建检查入口在模块实现工件而不在合同JAR，并覆盖现有Android D8与JVM加载。设计审查不算这些接线已通过。

**参数读取与调用。** Host接受运行请求时，在原owner启动裁定点对当前精确definition只读取一次executeParam，然后把同一个T交给该definition.execute(param)。读参数沿现有UI状态线程进行，读取后切换执行协程不重新取值；原防重入和迟到选择校验保留。getter应是快速的配置取值／校验，不承担I/O或后台准备。取值失败不调用execute，沿现有输入／基础设施错误分类展示并释放运行占用；取消仍传播。T无Serializable限制，不新增DTO注册、映射器、自动深拷贝或注入规则。不可变data class适合固定本次输入；传入可变对象就是普通引用，作者负责需要的复制，不把它叫自动快照。冻结Context／Resource仍沿原捕获材料规则，参数取值不能重新选择live版本。

<a id="container-transfer"></a>

**本轮Transfer增量（用户批准先设计再实施）。** Host将execute(T)放入Container，UI留在App；取代此前“execute直接修改App实例字段”的示例含义。当前批次只验证通用Container的`@Container.Callback suspend`成员方法入口改写：真实Diagnose的class、object、普通返回、等待交互取消、并发运行原接收对象不串。完整Attack接口／PluginEnv迁移及实际页面接线不在本批，不能把此增量PASS记作这些上层已完成。不恢复旧独立Container测试工程或已删除整套测试。

**合同与归属。** Transfer注解属于通用Container SDK，表示在本次Container调用的发起侧原接收对象执行，非固定Android进程名。未标注方法和字段遵循当前进程普通Kotlin语义；无自动执行位置分析、字段同步、隐式远程Operation或作者重复接口。调用方仍用原Container.execute，标注方法直接调用；参数／返回值用原对象图，不要求业务Serializable。首批覆盖class/object中的非inline suspend实例方法，其他声明形态不冒充已支持，打包遇到无法转换的标注给具名错误而非静默忽略；此范围只界定本次交付，不新增永久SDK禁令。

**Container.Ignore 字段排除（用户已批准，差异审查阻断已关闭）。** 新增通用 SDK `@Container.Ignore`，目标为 JVM 实例 FIELD、运行时保留；Kotlin 作者可在有 backing field 的属性上使用，显式形式为 `@field:Container.Ignore`。在原 Container 对象图 FieldSerializer 中排除标注的实例字段边，含继承字段，不另建映射或注册层，不改变未标注字段和 Java transient 的已有规则。App 原实例及其字段不变，原 @Container.Callback 回调仍可访问；仅对无构造器还原的对象副本，被排除字段保持 JVM 默认值（引用 null、数值零、布尔 false），不自动初始化、代理或按需取回。作者不得把 Kotlin 非空声明理解为 worker 中有值；读取可能失败，应只在发起侧或 @Container.Callback 方法体中使用。仅通过被排除字段可达的普通对象不会进入初始捕获图，不能因此被当作已关联 App receiver；继续沿既有具名失败处理。static 字段本来不通过对象图，SDK 对 static backing field 上的该注解明确报错；object／companion 的本地类初始化不受该注解控制，不承诺清零，也不因此禁止 object 的 @Container.Callback 方法。排除只影响字段边：同一值通过其他未排除字段或参数可达时仍正常传输。过滤同样适用于 Container 与 Callback 的参数和返回图；返回 App 的新副本不会自动补回被省字段或成为初始 receiver。该注解不表示方法本地执行，也不是安全隔离或敏感数据全面扫描。真实 Diagnose 用一个 UI-only 非空实例状态字段验证 worker 未携带、App 回调仍更新原状态；SDK 对 static 标注的具名拒绝用受影响打包检查核对，复用本批 Attack 用例而不新增独立工程。

**原位生成与实例路由（用户批准的 Callback 绑定修订）。** 在原 SDK 实现工件打包链、D8 前改写标注方法入口，保留普通调用名、原方法体和 continuation 恢复入口。入口按接收实例的实际定义类加载器及其精确捕获运行环境判断执行位置，取代 CoroutineContext Element 判断；协程上下文只继续承担取消和调度，不再决定本地或远程。App 原实例直接调用执行原 body；worker 实例通过该运行已有反向通道回到发起侧原实例。改写仍在 Operation 合同投影之后，以实际 owner/name/descriptor 分发，不硬编码源码类名，不把桥放进纯 API 合同产物。

worker 角色在现有加载器创建时固定，在业务类初始化之前即已可判定；不能把 containerOrigin 非空等同 worker，因为 App 同样使用精确 runtime。复用现有加载器／runtime 挂接一个内部桥接合同，不新建全局注册表或 manager。初始图解码完成后，运行绑定现有 callback endpoint 与初始 receiver 身份映射，再执行闭包；准备中调用明确报告未就绪，不执行 worker 原 body。class 仍按初始对象身份映射定位，object 仍按精确 graph/source/Class 定位发起侧 INSTANCE。缺失接收者映射、运行结束、通道失效均明确失败，不能降级本地或换到当前运行。第三方线程或独立协程调用同一 worker 实例时使用同一绑定；不会因线程上下文丢失悄悄改执行位置。不同运行各有精确加载环境，绑定不得被后续运行覆盖。

终结复用现有运行 owner：关闭 callback 准入并解除 endpoint、初始 receiver 图等强引用，已有通道负责取消在途请求；保留 worker 角色和结束状态，使被第三方线程留住的旧对象后续调用明确失败。检查与关闭并发时，已经获准的请求可以通过原通道完成或取消，但不得在关闭后新建无归属请求或永远等待。普通 App 对象寿命仍归调用者，不因 worker 结束而失效。线程和 native 函数本身的停止仍由其既有机制负责，不承诺注解抢占它们。

本差异仅在真实 Diagnose 调用链补充：没有继承调用协程上下文的第三方线程回到原实例；运行终结后保留 worker 实例再调用明确失败且不执行本地 body；class/object 的并发运行路由互不串用。终结用例必须经过原 Container 终结链，不能手动伪造关闭标志代替。旧普通返回／等待交互取消及 Attack 已通过用例不重复跑；本差异在新证据前仍为待实现／待验证。

**原对象与作用域。** 原Container捕获链保留本次所需的发起侧接收对象及精确类来源，worker携带同一运行内的接收者标识；反向请求只在该运行查找，不能按类名或插件ID选一个全局对象。class的两个实例必须分别路由；class接收者复用初始Kryo图的对象引用编号，App保留编号→原对象，worker保留恢复对象→编号；参数／返回图不得覆盖初始编号。object的GETSTATIC可能不经过对象图，故以graphId＋精确定义来源＋实际Class名在原捕获runtime取得App的INSTANCE并核验真实Class身份，不能全局Class.forName或只按FQN选取；不把worker实例当App实例。执行期间的引用由原FrozenContainerInvocation／捕获owner持有，终结释放；不建立进程全局receiver manager。worker临时new且未关联App原对象的class接收者不能在App偷偷重建，反向调用报告具名基础设施失败；本批class入口是App创建并由闭包捕获的对象。仅有Transfer接收者而无其他Context服务时仍保留本次owner，不能沿原空services早返丢失关联。字段普通传值／恢复不等于状态共享，后续参数／返回对象不自动成为原接收者，Compose状态迁移不属于本批验证。

**传输与终结。** 沿原RunExecutionRpc双向Flow、ContainerGraphTransfer和对象图传输增加具名Transfer请求／响应／取消分支，不以Storage操作名冒充业务回调、不新开连接或另套传输。已有请求关联与终结清理原位扩展。接收循环只分发，挂起交互在子协程中执行，不阻塞取消及其他响应。调用侧业务异常通过已有对象图／远端异常回退返回；取消继续传播，不自动重试有副作用方法。运行取消、transport结束或worker终结必须取消在途回调，使App方法finally执行并释放关联；迟到回复不能进入其他运行。复用ContainerGraphTransfer逐片ACK背压，Storage与Transfer必须共用唯一图编号分配或明确隔离命名空间，不允许相同id互相取图。单次Transfer取消同时终结对应pending job、回包、半成图及ACK等待；取消不能被挂起回调或发送等待阻住，迟到分片沿原机制丢弃／应答，不等待排空才能终结。不新增排空超时或固定容量满即断开规则。通用Transfer默认遵循原调用侧可用执行上下文，UI主线程调度由后续Attack接线明确，不把本批普通回调测试当Compose线程接线已通过。

```kotlin
// 目标作者形态；本批在真实Diagnose提供等价实现。
class Probe {
    var last = 0
    @Container.Callback
    suspend fun report(value: Int): Int {
        last = value
        return last + 1
    }
    suspend fun work(value: Int): Int = report(value)
}
val original = Probe()
val result = container.execute { original.work(7) }
// App原original.last == 7，result == 8；普通work确实在另一个PID。
```

**必要验证。** 真实bundled Diagnose经过SDK打包、安装、原Host准备与真实App UID worker/kRPC执行：class与object回调记录App PID／对象标识，worker本地代码记录不同PID；正常值和带挂起恢复的返回正确且回调仅一次；等待交互时在App确认已进入再取消，检查App finally完成和原运行终结，无靠超时排空退出；两个重叠运行使用不同原对象及令牌，交错回调／返回不串。现App UID service只有一个RunHostSession，本批复用已有App UID＋Shizuku两个执行域和独立launcher实现重叠，明确不外推同域多worker；不为本批新增多worker管理。测试超时只作为失败上限，不代替取消证据。仅新增这些用例及受影响编译/API/打包检查，复用已通过的native、存储和旧Container证据。具名增量失败定位后再改／重跑受影响项，不追加全矩阵。

<a id="attack-dialog"></a>

**两个无参UI入口与执行弹窗（已实施，验证见 gl-luo.12）。** configurationUi 对应现有 `ConfigurationContent()`，留在执行页编辑本实例配置；attackUi 对应现有 `Content()`，执行时在 Host 的现有 component Dialog 内展示。两者仍是同一 App 原实例上的无参 Composable，本次不重命名方法、不增加 AttackUiScope、UI 参数包、自动 DI 或独立 UI contribution。Host 继续通过原 Container 执行 execute(T)，通过原 Callback 更新 App 实例；弹窗不成为执行 owner。

**尺寸与布局。** 复用 ContentDialogMaterial／ContentDialogMiuix 及各自库的默认宽度、位置、窗口约束，不添加手机／平板宽高表、SDK 尺寸参数或页面专用 padding。Material 原生 AlertDialog 居中；Miuix 原生小窗口靠底部、大窗口居中，两主题动作与状态相同但不要求像素相同。日志、进度、输入与业务按钮均由插件布局，Host 不拆解 Composable、不强制业务按钮／确认区，也不在任意插件 LazyColumn 外无条件套滚动容器。插件内容在有限可用空间内安排滚动，键盘、短窗口及大字体下仍须能触达交互。两个 UI 可省略；Host 通用状态、错误与停止操作不依赖插件是否提供内容。

**关闭与结果。** 点击运行前 executeParam 读取失败仍留在配置页显示原错误；原运行入口接受执行后展示 Dialog。运行中（包括等待插件交互、已请求停止但尚未终结）拒绝返回键／返回手势、点击遮罩及其他 App 内 dismiss，不提供收起／最小化入口。Host 在弹窗中提供可访问的“停止”操作，调用现有取消链；请求取消不是终结，不强杀、不添加取消超时，不承诺可立即中止不响应取消的 native 代码。成功、失败或取消的实际终态到达后，保留本次插件内容、结果／日志和 Host 通用状态或错误，允许通过返回或点击外部关闭，不自动消失、不合成业务成功结果。关闭后返回执行页；重新运行仍须用户从原 Run 入口发起。

**所有权边界。** Host 复用原运行状态判断可否关闭，终态显示期间继续持有本次 App definition 和展示所需引用；不能为了释放运行资源提前清空结果。Dialog 重组、主题／窗口变化不得启动、重复执行或取消任务。关闭终态弹窗仅结束本次展示，既有准备实例与冻结材料按原 owner 规则释放，不新增结果仓库或磁盘保留机制。用户按 Home、切换 App 或锁屏不属于 App 内收起，不尝试拦截；进程仍在时回来展示同一运行／终态，不额外承诺进程死亡后恢复运行。等待交互只在 attackUi 内呈现，不新增通知、后台提醒、重新打开管理层。作者业务状态仍由普通 Compose State／StateFlow 管理；Host 接收 R 并负责现有通用运行状态与错误；业务清理沿原 try/finally，不吞取消。

**本差异实施与验收边界。** 后续原位迁移执行页内联 Content／旧 overlay 到上述 Dialog，保留执行页 ConfigurationContent；不保留两份执行 UI，不改 Container、Callback、实例构造或冻结协议。接线与旧内联执行 UI 替换已完成，实际验证范围与证据见 Beads `gl-luo.12`。验收只在真实 Diagnose 调用链核对：配置留页；运行及等待交互时返回／遮罩不能关闭；停止请求不提前允许关闭；成功／失败／取消后内容保留且可关闭；日志可滚动、交互可达；手机与大屏、Material／Miuix 复用组件约束；系统离开再回来不重启执行。只补受影响 UI 行为，不重跑已通过 Container/native/多版本矩阵；设计审查及示意预览不是实现或设备 PASS。

**真实链与原位删层。** 当前AttackRuntimeHost.open先构造贡献再definition.open(context)，handle保存definition+session；execute调用session.execute后又session.onResult。目标沿原Host准备链仅持有选中的一个definition，状态订阅、Content、execute均使用它；Host内部open方法可以保留，不能将其改名当成作者open仍存在。删除session工厂及双对象回滚/关闭分支、独立Session实现、AttackUiScope接口及Host适配成员和相关API dump/keep/fixture；原handle、Container、取消、运行防重入、结果与日志链继续复用，不宣称能删整个AttackRuntimeHost。

**状态与寿命。** 每个独立准备句柄沿现有factory拥有独立后端实例，同一次准备内切页、重组和主题切换不重建它；当前handle单次执行终结、完成后显式“返回准备”重新选择创建新handle/definition的行为保留，不顺带新增同实例重复运行协议；独立句柄的配置不得串用。不要新增接口禁止object发布：已有object/factory用法逐消费者核对，object本身的共享语义不能冒充独立实例。目录继续读静态元数据，不构造所有候选。精确绑定、旧材料晚读取和普通引用寿命不变。关闭Host句柄取消其自己启动的任务/订阅并释放持有，不把普通后端对象强制失效；后端execute里获得的流等使用普通use/try-finally管理，本批不新增全局生命周期回调。

**Provider退出后端管理。** 当前handle包含providerPoints、resolveProvider/openProviderContext、openedProviders、providerScope/providerPreparations/providerLocks，以及prepareProviderNow中的发布和session通知。这些从Attack句柄删除；Provider的解析继续使用当前捕获Context的普通contribution入口和Host既有冲突选择，不按名称自行挑第一个，不回读当前安装集合。插件可自行调用Provider并决定是否把返回数据存成Resource，也可嵌入Host选择器；不再要求向AttackDefinition申报允许点清单。普通Provider接口本批不整体重写，它仍可能有非Attack消费者。

**插件显式保存的 Provider 来源（用户已批准最小支持）。** 在现有 `ResourceCreateRequest` 增加可选 `provider: ExactExtensionRef? = null`，未提供仍为 UserCreated，提供则沿原 create 写入既有 ResourceOrigin.Provider；不开放伪造 Package/import 等其他来源种类，不改变更新、资源 owner 或冻结规则。原 ExtensionArea 增加 `references(point): List<ExactExtensionRef>`，直接从同一捕获 binding 的既有精确 keys 返回，顺序与 extensions(point) 一致且集合相同、不构造实例、不回读当前安装。Diagnose 从同一冻结 point 的唯一 ref 与实例调用并保存，保留原精确 Provider 来源断言；缺失/歧义沿原选择规则，不按类名反推来源。只复用既有解析和存储路径，不新增注册器、Provider manager 或另一种资源格式。

**可嵌入选择器（待实施能力）。** 当前SDK ui-api尚无对应可直接复用的公开选择器，不能把旧prepareProvider改名冒充完成。在现有ui-api/component边界提供一个可组合的Provider/资源选择入口：输入为插件提供的已捕获候选及当前选择，选择回调返回选中的业务值或资源引用，绝不回调AttackSession。仅选择已有项不自动运行Provider、不自动发布；需要生成新资源时由作者显式动作启动现有Provider调用并沿原ResourceLibrary提交，成功后更新选择。加载/失败/取消局限于该选择器；处理中的工作随UI协程取消，已返回的值归插件持有。所有显示和交互复用Material/Miuix component。选择器具体参数名以实施前对现有公开资源/候选类型的核对为准，不新建候选注册表、Provider manager或另一套冲突策略。

**最小作者示例（目标接口，非当前可编译示例）。** `Res.string` 表示插件自己的 Compose 资源，不是新增 SDK 翻译接口。

```kotlin
data class ExampleInput(val text: String)

@Contribution
class ExampleBackend : AttackDefinition<ExampleInput, String> {
    override val id = "example.backend"
    override val name: String
        @Composable get() = stringResource(Res.string.backend_name)
    override val description: String
        @Composable get() = stringResource(Res.string.backend_description)

    private var text by mutableStateOf("")
    private var result by mutableStateOf<String?>(null)
    private val state = MutableStateFlow(AttackStatus(AttackStatusKind.Unavailable))
    override val status: StateFlow<AttackStatus> = state.asStateFlow()
    override val executeParam get() = ExampleInput(text)

    @Composable
    override fun ConfigurationContent() {
        TextField(value = text, onValueChange = {
            text = it
            state.value = AttackStatus(
                if (it.isBlank()) AttackStatusKind.Unavailable else AttackStatusKind.Available
            )
        })
        // 可嵌入Host选择器；回调直接更新本实例配置。
    }

    override suspend fun execute(param: ExampleInput): String {
        PluginEnv.module.logger("ExampleBackend").info("Starting")
        return param.text.uppercase().also { result = it }
    }

    @Composable
    override fun Content() {
        result?.let { Text(it) }
        // 这里只展示自己的业务结果；通用运行状态和错误由Host展示。
    }
}
```

Host的类型化调用核心等同于 `val input = definition.executeParam; val result = definition.execute(input)`，外层继续复用原owner、取消与错误处理；异构后端在现有handle内部捕获T，不把参数转换成Map或通过反射按名字调用。示例直接通过PluginEnv访问Context，不接收Host构造参数或Container；业务需要Context时直接使用本模块生成的PluginEnv.context，需要其他普通Operation时沿原绑定入口调用。插件UI可使用自己的Compose控件，Host可嵌入组件仍保证双主题。UI重组不重新取执行参数、不触发执行。

**验收边界。** 实施仅迁移真实Diagnose两个后端：配置字段直接在definition；无AttackSession/AttackUiScope/open/providerPoints/prepareProvider残留；目录不构造未选后端；同一实例支持配置UI编辑、状态更新、executeParam只取一次、execute(T)及无参执行UI读取自身业务结果；Host通用错误和取消展示不依赖插件Content；Composable文本随插件可观察语言变化重组，候选仍只读静态信息；主题/页面切换不重置配置、独立准备不串状态；显式Provider选择/准备成功后更新自身字段，失败不丢原选择；运行取消与冻结后晚读取仍走原链。只补受影响行为，不重跑native/多版本无关矩阵。文档审查不代表这些已实现或设备通过。

**静态页面链（既有实现保留）。** 原Contribution注解的可选name／description沿生成声明写入唯一plugin.conf，未构造候选只读该精确发布的静态值。真实Diagnose默认英文静态值和精确来源回退保留。已构造项的后台普通getter／locale字符串缓存属于待替换旧层，不能继续作为新的Composable文本入口；改为页面Composition直接读取同一个已选实例，不建全量实例或文本缓存。未选项不遗留上一个实例的翻译。

**页面。** 原执行页 SelectionField 同时呈现候选名称、描述及既有插件／包／版本信息，使用现有双主题组件而不另造选择页。插件 Action 菜单复用同一候选状态显示名称；首页状态卡复用原已选项名称，业务支持状态由同一已选definition决定。已构造项的当前文案仅覆盖 exactRef 相同的候选；切换后先前项恢复自己的静态字段，不能遗留上一个实例的翻译。无需为了显示描述重新排序或重建插件列表。已有未提交页面布局改动保留，安装助理／冲突继续暂停。

**必要验收。** 原 SDK ABI及真实 Diagnose Android/JVM 构建确认两个静态字段进入最终 plugin.conf；仅新增 Diagnose 实际 Host/页面链用例，检查列举无后端构造、静态候选名／描述、选中后实例本地化、语言切换和空白文本回退、未选项继续静态、退出／刷新及精确捕获来源不回读新版。检查受影响选择器与首页双主题展示，不启动攻击或重复旧测试。实现和设备结果按原 Beads 记录，不能将接口或编译完成当作页面成功。

Host声明的四个扩展点位于API的`org.lsposed.lsprivilege.plugin.api.host.extensionpoint`下，各自使用一个子包：`attack`、`resourcereader`、`exporter`、`pluginui`。每包包含扩展点声明及其专用DTO和合同：attack目标删除AttackSession、AttackUiScope；保留AttackStatus/Kind和AttackInputException。AttackPhase不再作为插件UI输入，Host内部运行阶段仍沿现有控制器使用，不为本次简化新建或复制状态枚举；exporter包含FrozenExportSource、ResourceExportView、ExportSink、ExportWriteResult。ResourceReader输入输出为插件泛型，PluginUi没有额外专用DTO，不造空类型。仅供多个Host扩展点共同使用的合同/DTO直接归入`host.extensionpoint`：ProviderDefinition、ResourceProvider、ResourceProviderScope服务于后端和它声明的Provider扩展点，位于该根包；不能仅因“多处使用”就放回公共API。通用注解、Context、Container，以及可脱离Host扩展点独立使用的Resource/Artifact能力保持公共API，不按传递引用复制进各点。扩展点ID不变，不保留旧包别名或重复注册。

**后端自身提供 Compose 内容（最新目标）。** 原lsprivilege.attack贡献同时提供ConfigurationContent()与Content()，无独立UI贡献、profile或模板注册。API只依赖与Host一致的Compose runtime／编译插件，不引入主题控件。原AttackUiProfile、关联ID与第二选择链继续删除；PluginUi工具／设置页不受影响。页面与主题切换复用同一准备实例及冻结材料，Compose effect随页面结束，不拥有运行关闭权；执行与终结由原Host owner管理。此段取代旧的“创建session再渲染”及“Content自行判断Idle显示配置”目标。

**身份展示最新裁定。** 包名只在对象详情页展示。当前活跃的后端选择器、UI配置选择器、插件列表／Action、仓库卡片及保存下载摘要不再拼接包名；版本和正常名称可保留。名称缺失不能改显示完整 declaration ID／PluginReleaseIdentity，以插件名称或本地化通用标签回退。内部 exactRef、查询键、搜索能力和身份判定不改，不能以隐藏包名为由合并不同对象。安装助理和冲突页继续暂停，本次不编辑其生产布局；它们此前“包名默认可见”的设计约束被此最新裁定取代，恢复实施时再应用。详情页的完整身份与必要技术错误详情保留，不对作者自有正文做字符串黑名单替换。

**普通Compose页面扩展点。** 在原ui-api新增以下目标合同，复用Contribution、factory、Context与Compose运行时：

```kotlin
@ExtensionPoint(id = "lsprivilege.pluginUi", cardinality = ExtensionCardinality.MULTIPLE)
interface PluginUi {
    val title: String
    @Composable fun Content()
}

@Contribution(id = "tools")
class ToolsUi(private val context: PluginContext) : PluginUi {
    override val title: String
        get() = if (context.localization.locale.value.startsWith("zh")) "工具" else "Tools"
    @Composable override fun Content() {
        Text(context.manifest.displayName) // 目标manifest视图；其余为普通Compose
    }
}
```

示例的两种文字仅为普通Kotlin示例，作者可换成自己的i18n，不存在localization.text等虚构API。title属于页面，不重复写到插件名。列表仅查本插件精确公开目录，不构造页面。多入口菜单先用声明ID／已有精确实例标题，不为取所有标题构造所有页面；只在选中后准备其构造闭包，未使用页面的Operation依赖不能阻止其他页面。选中后实际title随原locale观察更新，失败回退ID。不是强制标题静态提取或新翻译协议。

原capture／prepare增加本次精确入口输入，沿现有domain可见集合与binding固定图，不覆写持久Attack caller；插件页面无需Attack。现有导航owner持有普通PluginUi实例及材料，重组／配置重建复用；退出结束Compose effect、释放本页引用，不强制失效仍被普通对象持有的Context／类／资源／native。不增加UI session、close协议、全局实例缓存或UiManager。进程死亡后的对象恢复不属于冻结承诺。

**Attack状态（用户纠正）。** AttackStatusKind仅保留Available和Unavailable；默认未报告为Unavailable。AttackStatus继续携带后端提供的本地化title/description，缺配置、不支持等具体原因由后端文本表达，不再有MissingConfiguration或Host专用缺配置渲染分支。Host仅用两态决定可用/不可用图标与色调，文本优先采用后端值，空值回退通用可用/不可用；不得给不可用后端强加Host准备失败说明。Host自身未选择、准备中、冲突待选与准备失败仍是控制器状态，与插件业务状态分开；状态继续不是执行准入门。配置/资源变化由同一definition更新；首页与执行页订阅同一捕获实例，不调用execute探测、不新建实例或轮询。验证沿原Diagnose同一后端配置前后状态及双主题首页链，不增加新工程或重跑无关矩阵。

**选择与owner。** 卡片Action与执行页选择器复用同一精确选择命令。只认AttackDefinition，不以AttackUiProfile冒充。现有AppContainer持有当前准备handle及订阅，移除页面DisposableEffect的run关闭责任；Running时owner内原子拒绝切换，既有运行继续，不隐式cancel或排队。Idle切换保留旧handle/definition及配置直至新capture准备成功；失败、取消或需选择不释放旧项。新结果提交与运行启动在现有owner同一裁定点重验owner身份、请求代次及Running；仅成功提交后更新持久选择并释放旧准备引用。迟到／过期／运行已开始时释放未交付新引用，不替换旧run。旧普通对象仍按原寿命；页面导航不取消run。共享层不直接依赖Android实现，新增调用仍走UiCompositionOwner，Desktop的actual仍后置。

`plugin.operations.available()` 返回该精确插件的公开 Operation 描述（声明身份、合同、class/object/函数形态与可展示签名），不执行构造/factory、激活或 native 业务代码。描述枚举包括尚需 Host 准备的项，描述存在不等于可执行；不是 `List<Any>`。单项描述不含 Host 候选选择图。`plugin.operations.resolve<T>()` / `resolveOrNull<T>()` 表达从该精确插件取得类型 T，复用已有构造/注入及类型化函数 bind 入口；不会转到其他插件，插件内同合同多个发布项仍交 Host 精确选择。未知类型只能浏览描述，不新增按字符串反射调用任意方法的通用分发器。

```kotlin
// 目标 API，尚未实现；普通作者仍只使用现有 @Operation。
val plugins = context.plugins.available()
val descriptions = plugins.flatMap { it.operations.available() }
val selected = context.operations.resolve<ScanOperations>() // Host 为本 caller 选定
// provider 是上面列表中的精确插件对象，不是裸 id 或自行构造的描述。
val fromProvider = provider.operations.resolve<ScanOperations>()
```

**全部实现与来源查询（本轮增量，仍仅设计）。** `operations.resolveAll<T>(): List<T>` 获取该 caller 捕获可见范围内、同一合同的完整有效实现集合；`plugin.operations.resolveAll<T>()` 再限定该精确插件。直接单选结果不裁剪集合，集合获取也不写回单选；零候选返回空列表，多候选本身不是冲突。同一精确发布项经多条可达路径只返回一次；目录中重复发布身份仍为错误，不能靠去重掩盖。两个精确版本仍是两个候选；按精确发布身份作稳定顺序，不暗示排名或执行优先级。全部成员及各自依赖须经 Host 准备，不能为绕过单选依赖冲突而部分返回。相关目录损坏、类型不兼容或成员构造失败不静默跳过；构造失败原样失败、不交付部分列表、不重跑已发生副作用或擅自 close 可能逸出的对象。只是列表获取，不扩展 List<T> 自动 DI；class/object/函数仍复用原构造及 typed callable 语义。函数生成入口提供同等“绑定全部”能力，携带原声明和重载身份，不按函数类型猜选。

查询接口拟为 `operations.describe<T>()` / `describeAll<T>()`，插件对象上的同名查询附加精确 provider 范围。它们是冻结绑定的只读信息，不是解析器/管理 API：提供合同引用来源、将使用的精确 provider/发布项、实现类或函数声明、相对来源关系。describe 与 resolve 必须读取同一捕获绑定；describeAll 与 resolveAll 对应同一成员集合/顺序。元数据查询不构造实例；Host 在就绪前的准备/候选 UI 也使用同一来源信息，但不能把尚未选定的候选显示为“当前实现”。没有绑定时 describe 没有已选实现（返回 absence，不选择、不弹 UI）；调用者可通过插件对象浏览发布描述，冲突仍交 Host。

`ORIGINAL / COMPATIBLE` 是所选发布项相对于该 caller 编译期引用来源的关系，不是发布项的永久标签。ORIGINAL 指原始提供插件的稳定身份（group/id）、原模块及原发布声明；版本和精确摘要另列，所以原提供者兼容升级仍可为 ORIGINAL，但必须显示引用版本与实际版本不同。COMPATIBLE 指其他提供者/发布项，且已满足同一合同和实际 Class/公开签名兼容性；包名不同可以兼容，包名相同也不能据此认作原始。类型不兼容是不可绑定，不属于 COMPATIBLE。只有 contract API 而无原实现、旧引用缺来源或来源不唯一时，relation 为未确定（拟 nullable），同时给可用来源事实；不能猜 ORIGINAL，也不能把未确定或 shape 未核验当 COMPATIBLE。该关系不等于签名认证、官方可信或业务行为完全相同，不新增信任管理层。

```kotlin
// 目标 API，尚未实现。类型名称只用于示意。
val info = context.operations.describe<ScanOperations>()
val scan = context.operations.resolve<ScanOperations>()
// info?.relation: ORIGINAL / COMPATIBLE / null（无法确定）
// info 的 reference/provider 分别保留编译时来源和实际精确版本。
val allInfo = context.operations.describeAll<ScanOperations>()
val all = context.operations.resolveAll<ScanOperations>()
```

“已加载/要加载”指当前冻结访问器的选定实现，不新增全局 isLoaded 状态。解析前可查描述；解析后同一个访问器仍报告同一精确 provider。更新后新 Context 的查询不代表旧实例来源；需要显示旧实例来源时保留获取时描述/原访问器，不依赖原始对象的运行时类名、实现后缀或全局强引用注册表。查询未知第三方原始对象的来源不在本批范围。

<a id="unified-operation-api-artifact"></a>

**统一 JVM class API 引用产物（用户批准 SDK 首批实施）。** SDK 从原 Operation 声明生成仅含 Operation 合同、必要的合同元数据/绑定桥接及来源信息的 JVM class JAR，供调用者、第三方兼容实现与包内 API 同源使用。它是运行时真实合同类型及来源标识，不只是摘要标签。作者继续直接标记 class/object/函数，不手工维护接口。DTO、原业务实现及其依赖不递归搬入 API JAR；消费方仅在编译期取得它们的开发引用材料，运行时由 Host 复用精确提供插件材料。此裁定取代未提交草案中的“提取公开类型及运行支持闭包进入 API”方案，不要求作者重写 DTO/getter 或新建 API 模块。

引用产物统一使用 JVM `.class`，不是 Desktop 专有 API，也不要求插件实现增加 Desktop target。包内保留这份 class API；Android 构建适配复用现有 D8 从它及确定的依赖产生运行 DEX，JVM 直接消费 class，DEX 只是派生产物不是另一份合同。采用构建期 D8，不新增设备端 D8 服务或在 resolve 时转换；如以后要求仅 class 插件包在设备上直接安装，设备转换属于另行明确的能力。本次统一的是引用格式，Android-only 签名仍只能由具备该平台类型的目标消费，不能把 android.* 转 DEX 等同于 Desktop 可用。

本轮实施前事实：AndroidLibraryProducer 导出的 androidPluginJvmApiElements 是 AndroidAarBundleTask 提取的普通 classes.jar 内容；AndroidDexBundleTask 才调用 OperationClassProjection 并生成包内 META-INF/lsprivilege/api.jar，Android 路径会将对应根换为 DEX。此产物不能直接当完善的 Kotlin 编译 API：现抽象类投影尚未完整重建 Kotlin Metadata/公开注解等源语言信息。实施应在同一生成阶段保留/重建 Kotlin 可编译语义（属性、参数名、可空性、泛型、suspend、默认参数、vararg、声明可见性与函数 bind 入口），保留公开 ABI/必需桥接，引用和运行共同使用这份输出，不以“Java 能编译”代替 Kotlin 作者体验。元数据读写优先使用与工具链匹配的官方 [kotlin-metadata-jvm](https://kotlinlang.org/docs/metadata-jvm.html) 严格读写 API，复用现有 ASM 处理字节码，不手写 Kotlin Metadata 编码；顶层声明还须保留对应 kotlin_module 信息。库可读写不等于本投影的所有 Kotlin 形态已验证；未覆盖的 inline/reified/value-class 等形态不得因此宣布已支持。原生成业务体/版本私有 receiver 仍留实现载荷。第三方可用自己包名实现同一生成合同，Host 仍按实际 Class 核验，不能凭同签名/同名强转；具体 class/object/函数的兼容实现生成路径需在真实构建输入中核对，不另造反射分发器。

**输入输出类型的归属与打包。** 将合同生成与类型材料提供分开：合同保留真实方法签名对 DTO、泛型、callback、父类型等的引用；SDK 记录其精确来源，不递归抽取或重写这些类型的实现。开发编译视图可以包含原提供方的完整类型/实现材料及已解析依赖，但不因此把它们复制进消费者运行包。

| 材料 | 开发编译 | 运行时归属 |
| --- | --- | --- |
| 自动生成的 Operation 合同与来源 | 唯一 canonical 合同 class、Kotlin 元数据及必要绑定入口 | 包内同源合同；Android 运行根由 D8 派生 |
| 提供插件的 DTO、helper 与业务实现 | SDK 提供仅编译期视图，不裁剪 getter/init/default/helper 行为 | 原提供插件精确材料保留真实代码；caller 与兼容实现通过固定路由共用实际 Class |
| 签名及实现依赖的外部库 | 使用原解析的实际平台、版本与工件；构建适配传入编译所需依赖 | 提供插件已有的精确运行材料或既定 Host/平台来源；不因为消费者编译引用而再打包 |
| 消费者自己实现所需的库 | 保持其正常依赖声明 | 按消费者原打包规则归属，不能误把全部依赖都改成 compile-only |

“仅编译期”只约束消费者是否带副本，不表示原提供方可省掉自己的运行依赖。Host 仍从唯一 plugin.conf 与精确依赖图定位已有安装材料，不能运行时临时上网寻找 Maven 工件。构建系统的依赖 scope 本身不完成 Host 的版本、可见性或 Class 身份校验。Gradle 可映射 compileOnly/compileOnlyApi，Maven 可使用 provided 等编译供给方式，但二者传递性不同，SDK 适配必须提供完整编译输入，不能以配置名等价代替行为一致。

**canonical 合同与开发视图。** 原完整 JAR 可能含同名 final Operation 类，不能和生成合同直接堆在 classpath 上靠顺序碰运气。SDK 从同一输入产生确定的编译视图：Operation 定义由 canonical 合同提供，原同名 Operation 条目排除/替换，其余 DTO、支持类及其语义保留。该处理复用原投影，不递归抽取类型闭包、不增加另一份作者维护接口；Kotlin Metadata/kotlin_module 必须与视图一致。原业务体仍由实现载荷承接。本轮已通过官方 kotlin-metadata-jvm 重写 canonical 类元数据并接通编译视图；覆盖范围见下述实施截面，不能把原 abstract class 字节码或本批样本外推为所有 Kotlin 形态完成。

例如 B 声明 `scan(Request): Result`，C 提供兼容实现：A 和 C 编译时使用 B 的生成合同及仅编译期类型材料；运行时所选 C 接收的 Request、返回的 Result，与 A 使用的类型来自同一精确 B 材料。C 不必执行 B 的原 Operation，但若仍使用 B 的 DTO，就仍依赖 B 的类型材料；不能承诺卸载全部 B 材料后 C 仍能使用这些类。材料引用不自动启用 B 的业务发布、不额外加入候选集合，也不绕过既有域可见性。材料缺失或不可访问仅使受影响绑定无法准备。

DTO 构造、copy、getter、helper、反射资源或 native 继续在原提供方材料执行；不强制 Serializable、JSON 或 DTO 副本。跨边界库 X 的不兼容版本不能各载一份后互传对象；Host 拒绝受影响绑定，私有依赖仍可独立多版本。新旧图分别保留其合同、DTO、依赖、资源与 native，捕获后更新/禁用/逻辑撤出不使旧对象失效，晚加载不回读当前版本。精确材料仍由既有 owner 持有，不新增全局实例缓存。

**构建系统无关与适配范围。** plugin.conf、JVM 合同 JAR 和精确材料/引用事实是产品协议，Host 不读取 Gradle configuration、task 名或 Maven/Ant 的工程文件。SDK 的生成、投影、检查和打包逻辑以同一核心提供可调用接口/命令行接入，构建扩展只收集已解析输入、安排编译顺序和发布输出；不另造 targets/工具链 DSL，不维护第二份手写 manifest。Gradle 下保留唯一 lsprivilegePlugin DSL，插件身份和业务声明平台无关，平台来自标准 KMP 配置与实际产物。非 Gradle 接入可传等价声明与解析后的材料，缺失的事实明确报告，不能猜 Gradle 目录。

当前交付范围仍是现有 Gradle 适配。推荐先落实核心可独立调用，再按实际使用需求提供 Maven 薄适配；本次不承诺立即开发和维护 Maven/Ant 专用扩展。Ant 可通过标准 java/exec 任务调用相同工具，暂不另建 Ant task 库。Maven 官方 Kotlin 插件可负责 JVM 编译，但这不等于已具备本 SDK 生成链或 KMP Android 集成。现有 KSP、编译器接入及 factory/函数绑定生成也必须具备非 Gradle 的输入/输出接入方式：仅提供包文件打包 CLI 不算完成构建系统无关。编译器版本约束与平台工具要求照实保留，不转成构建系统绑定。实现时只用一个非 Gradle 调用路径检查相同输入的合同/来源/打包语义，不增加独立资格工程或扩展成三套测试矩阵。

**SDK 首批实施截面（2026-12-29）。** 用户批准先收口核心、Gradle 与真实 bundled 引用链。原投影、factory 编译器扩展、native 检查和 bundle builder 移入同一 `plugin-devel/sdk-core`，原 Gradle task 委托核心；删除原 `androidPluginJvmApiElements` 全实现出口，真实 Diagnose Provider 改用确定编译视图。标准 `<id>-<target>-references` 发布主编译视图及 `api` classifier，依赖元数据包含原实际编译依赖；UI API 补齐标准 KMP 发布，`available-at` 用 Gradle 的 resolved variant owner 对应实际文件。`api.jar` 仅合同 class/来源，原运行共享类型根改名 `runtime-types.jar` 并继续由原 Host 精确加载；包格式升为 2，旧格式明确要求重建，未加兼容层。入口与非 Gradle KSP/编译器接法见 [SDK 核心说明](../../../../../plugin-devel/sdk-core/README.md)。

同源 API/确定编译视图与真实 Diagnose 的 DTO、默认/命名参数、callback、既有第三方类型和双版本冻结调用已有本批证据；独立 KSP/编译器调用覆盖实际 Diagnose 成员函数绑定和生成 factory。该首批证据不关闭按入口引用事实；后续入口事实及 Host 非 UI 命令见本节下方增量，仍不关闭可访问插件对象、ORIGINAL/COMPATIBLE、第三方具体类适配覆盖或 UI 选择闭环；也不声称 Maven/Ant 专用扩展、任意 Kotlin 签名与任意第三方依赖路由已完成。具体命令、审查及结果归 Beads `gl-75t`，不重复跑已通过范围。

标准依据：[Gradle Java Library](https://docs.gradle.org/current/userguide/java_library_plugin.html)、[Maven 依赖 scope](https://maven.apache.org/guides/introduction/introduction-to-dependency-mechanism.html)、[Kotlin Maven 编译配置](https://kotlinlang.org/docs/maven-kotlin-compiler.html)、[Ant Java task](https://ant.apache.org/manual/Tasks/java.html)。这些机制证明可接入的构建基础，不代表本 SDK 的 Maven/Ant 支持已实现或已验证。

**原始来源与引用关系自动生成。** API JAR 内携带由同次声明生成的合同来源（原提供插件稳定身份、module、publication、原版本及生成输入身份），原 plugin.conf 的同一声明来源生成该信息；API 发布元数据指向此 JAR，消费者 SDK 记录实际解析到的 API 工件摘要、variant 和所引用合同，形成 caller 侧引用事实。避免自引用摘要循环：嵌入来源标识使用原声明/输入身份，JAR 自身摘要由消费方计算；不在 JAR 内嵌自己的最终摘要。类型继承/重导出保留原声明来源，包装插件不变成原作者；legacy/外部非 SDK 来源仍明确未确定。Host 对引用工件、类型路由和候选合同关联核验，形成 describe 的 ORIGINAL/COMPATIBLE；来源不是签名信任认证。当前 DeclarationContract 只有 kind/id/type，因此来源记录和统一发布适配已进入 SDK 首批；本批已在同一声明投影生成按入口请求关系，覆盖范围如下；不把旧投影证据当完成。

**D8 与性能边界。** 标准 class JAR 是 D8 支持的输入；现有构建期转换完成后，Android 执行 DEX，不在每次 Operation 调用增加转换或反射层。合同 JAR 不含 DTO 实现闭包，但原插件的 DTO/依赖运行材料仍可能很大，构建时间、包体与加载成本需以实际产物判断，本轮不承诺数值或新增基准门。官方机制见 [D8](https://developer.android.com/tools/d8)；标准公开/私有依赖发布语义见 [Gradle Java Library](https://docs.gradle.org/current/userguide/java_library_plugin.html)。

**选择范围与既有 binding 权威。** 直接 resolve 的选择键目标为域/精确请求插件/合同（取代发布项级caller）；从插件对象取得 Operation 额外限定精确 provider 安装，其选择不能写回或覆盖直接 resolve 的选择。Host 在现有选择记录内表达该可选 provider 限定（持久化映射待实现），不另建一套选择库。获取的实现使用它自己的既有依赖、配置和 Context，不能把外部 caller 的依赖选择强加给 provider。目标插件对象只保存冻结身份与访问入口；Host 应按需持有其类型/材料，不为浏览元数据实例化全套插件。实例交付后的 GC、晚资源/native、Settings/Storage 与 Resource 合同不变。

**准备和用户选择。** 复用 PluginManager/StandardBindingPlan 与既有 AppContainer/UiCompositionOwner 准备入口，由 Host 返回三类准备结果：可交付、需要用户选择、不可准备（名称为语义，不新增插件侧结果包装）。多候选且无有效精确选择时，Host 返回调用者、受影响入口、合同与精确候选的只读展示数据；在业务构造/执行前停止该入口。用户选择后写回既有记录，重验管理状态及 revision，再重新准备；显示期间发生禁用、卸载或更新则刷新候选，不回退最新版或旧窗口候选。取消选择只取消该准备，不禁用整个插件、不清除原有效选择、不重放已经执行的业务。后台/无界面准备把需要选择交给 Host 状态，不能静默选第一个，也不阻塞 Binder 等待 UI。

冲突只作用于准备请求实际需要的依赖闭包及它将交付的 Operation，不能遍历全部已安装/可见插件后将任意歧义升级为全局失败。可选缺失正常交付 null；可选项有多个候选仍是需选择，不能把歧义伪装成缺失。生成引用事实时，同一次可选绑定派生的空值保护按其冻结绑定结果判断，不能把普通 `resolveOrNull<T>()?.method()` 一律降为未知条件；其它运行期条件仍不作必需边。SINGLE contribution 同样复用 Host 单选；MULTIPLE 仍保留完整有效贡献集合，不改为用户任选子集。shape/default/Class 不兼容是对应准备失败，不把不兼容候选交给用户点选后强转。

**Host 以引用关系准备，不以导入合同判定必需。** 替换此前将普通方法体 resolve 一概视作不可提前获知的描述：`resolve<ScanOperations>()` 引用生成 API 中已知合同，SDK/Host 可以在业务执行前列出其候选与冲突，不需要先实例化候选。API 来源提供“有哪些可引用合同”，消费方引用事实提供“哪个 caller/入口、哪种获取方式、引用哪个合同”；两者不能合并为全插件强制依赖集合。

引用事实区分纯类型可见（仅依赖/导入 API）、实际绑定请求（单个必需/可选/全部、可选精确 provider）及无法确定的动态目标。复用构造元数据、生成函数入口、Host 已知准备入口，并在现有 SDK 中新增对编译产物中可确切识别的类型化获取/调用关系的生成（现由 SDK 核心读取编译后 class，不能当作原 KSP 已有能力）；不把所有 API 依赖或所有声明当必需边，不新增 OperationReference 注解。Host 按这次功能入口所请求的闭包准备：仅数据类型引用或另一个入口的 Operation 冲突不影响当前入口；可选无实现可就绪、全部集合为空可就绪，单选多候选交 Host 用户选择。获取集合时只准备该集合成员的实际依赖，不遍历全局插件。运行中调用依然使用冻结选择。

**剩余具名可行性边界。** 引用 API 能确定合同身份，但仅凭 JAR 依赖不能确定任意方法的控制流和必需性。实施前需在真实 SDK/Diagnose 上落实“引用事实→具体准备入口”的来源：直接 typed resolve、生成 bind 与已有构造依赖分别验证，不能只导出一个插件级合同集合。同一方法的运行时条件分支、第三方预编译代码或运行时外部 Class 输入若无法静态确定，标为该入口的未知需求，不擅自升为全局必需、不删掉现有动态调用，也不宣称已完成预拦截。必要的准备输入/分支选择若需作者或 Host 新增公开责任，必须定点裁定；本轮不预先承诺全程序分析或新增编译器插件。不能靠插件捕获歧义、阻塞同步调用等 UI、执行副作用后重放来填空。该未知只阻断未闭合形态的实施；普通已知 API 引用不再整体列为不可预知。

**按入口事实及 Host 非 UI 实施截面。** 用户在 SDK 首批推送后授权继续入口事实与 Host 冲突选择。SDK 核心在现有打包链读取原 class、已有 factory 及同源引用来源，将 `operationEntries` 写入原 plugin.conf 声明，不增加旁路描述或作者注解。入口用方法名和 JVM descriptor 区分重载，构造单列；普通类型引用不产生绑定边。已接通直接 typed resolve/resolveOrNull、生成 bind 和现有构造依赖；本地可追踪调用的实际方法依赖继续按所选 provider 的事实准备，不把被引用类的全部方法合并成必需集合。

原 `PreparedCaller.prepareEntry(name, descriptor)` 返回 Ready / NeedsSelection / Unavailable，`create(type, name, descriptor)` 在构造前消费结果；仅创建对象的原入口仍只检查构造闭包，不声称拦截其后任意方法。原 factory 包装消费同一构造准备结果，取消不会执行 factory。`PluginManager.selectEntryImplementations` 在原写事务内重验域 revision、caller 和完整候选集合，写回原 StandardDomainRecord，再沿原 Android bootstrap 重新捕获。删除旧的所有存量选择全局前置检查及 Diagnose 捕获歧义为正常流程的断言；必要的未准备动态访问错误仍保留，不包装成新增插件接口。

本批不是任意程序的完整静态分析：运行条件使绑定可能不发生、动态 Class、来源不能确定的接收者、未闭合 SAM/回调调用、本地 abstract/native 派发及相关外部代码，保留具名 unknown；显式方法准备返回不可确定，不把它当全插件必需引用或通过执行副作用探测。原不指定方法的普通对象使用没有被全局禁止。当前结果可供 Host 非 UI 消费；AppContainer/插件管理页的选择展示、自动调用入口适配、插件对象、resolveAll 和来源查询仍属后续接线，不以 Diagnose 调用 Host 命令宣称 UI 完成。

**原位实施与删除顺序（步骤12新增设计差异；SDK 与本批 Host 非 UI 已获实施授权）。**
1. SDK：先将同一 API 生成输出接到编译发布与包内 class 引用，Android D8 只派生运行根；补齐 Kotlin 元数据、确定的仅编译期视图、精确类型材料引用及来源/入口引用事实，核心不依赖 Gradle；迁移真实 bundled 编译消费者，删除旧完整业务 JAR 冒充 API 的出口及重复投影路径；再在原 PluginContext 增加只读插件对象投影，原 Operations 上支持精确 provider 范围、resolveAll 与 describe/describeAll，并生成可核验的引用来源；复用 plugin.conf 和现有声明身份，先落实上段动态请求边界，不另建发现注册表。
2. Host：原准备结果和选择记录接候选/冲突状态、精确 provider 限定、revision 重验及局部失败；替换 ScopedOperations 以 AmbiguousOperation 向插件交付待选择状态的正常路径。类型误用与构造失败的必要错误处理保留。
3. UI：具体页面/交互另见 [独立 UI 子设计](../ui-followups/operation-choice-ui.md)，仅设计待批准；插件管理页提供“依赖与实现”入口及受影响项提示，打开面向具体 caller/功能的选择子页面；正常准备遇冲突也进入同一页。显示合同、提供插件/版本及当前选择，提交和重试调用既有 Host 命令，Material/Miuix 同功能；不在 UI 解析依赖，不新增独立隔离域 Tab，也不默设一个切换全应用行为的全局当前域。
4. 仅在 Diagnose 真实调用链验证新增差异：A/B 同合同需要选择、取消不执行且独立入口 C 可用；选择后进入原调用链；两插件对象分别读取 manifest/描述且不构造，按精确插件获取不覆盖直接 resolve；同名多版本 Class 核验、选择期间失效与捕获后撤出仍用原材料。增加消费者凭生成合同及仅编译期材料编译，消费者运行包不重复携带 DTO/提供方实现/库，API JAR 不含 DTO/helper 闭包、第三方不同包名实现同一 API、真实 DTO 构造/copy/嵌套及 callback 往返、一个已有 Maven 类型进入签名的编译传递与运行 Class 同一性、私有不同版本不串用；未使用的合同冲突不阻断另一个入口、已知 typed resolve 在业务副作用前拦截。增加 resolveAll 与单选互不裁剪、空集合、成员失败不静默跳过；同包名第三方/不同包名兼容项、原提供者升级、来源缺失及转发引用的分类；describe 后构造、更新后旧引用查询一致性。为动态请求增加能区分“预拦截”和“运行到一半才失败”的副作用反例。旧断言要求插件捕获歧义的用例原位替换，不重复已有通用 Operation、冻结/native 全套验证。

**事实与取舍。** 已核实：ScopedOperations 在获取时抛歧义、StandardBindingPlan 已有精确候选/诊断、StandardDomainRecord 已持久化 caller/合同选择；本批已接通按入口事实与 Host 非 UI 选择命令；未实现：插件对象 API及本次 UI。选择复用原目录与准备链，避免公开图或新增插件管理系统；直接 resolve 保持最简。关键未知包括按入口生成的引用事实覆盖，以及统一 API 的 Kotlin 语义、canonical 编译视图、精确类型来源与第三方具体类适配覆盖，以及非 Gradle 生成入口；按上段保留具名缺口，不能标 PASS。当前用户已追加批准按入口事实及 Host 冲突选择，非 UI 命令闭环按上段实施；插件对象与 UI 未计作本批完成。

**构造能力边界（用户后续裁定）。** 保留现有构造器、PluginContext/已支持业务依赖与贡献集合注入、声明 factory；不把默认 SDK 收缩为仅能注入 PluginContext，也不为可选引用扩展通用 DI。可选依赖由作者显式调用 `resolveOrNull` 或等价的生成函数绑定入口，在业务代码/factory 中处理缺失。本轮撤销新增的“nullable 参数自动可选”和“有候选覆盖默认值、无候选采用默认值”规则；不改变已有默认参数调用行为，不新增可选构造依赖元数据。函数绑定仍须携带生成入口的声明身份；只有 `(A) -> B` 的构造参数不足以判定哪个函数，不能用参数名或发现顺序猜测。

**成员函数的 receiver。** 顶层函数无需 receiver；object/companion 方法绑定其既有单例；普通类方法复用现有生成构造、构造参数注入和已声明 factory 的实例来源，不另建成员函数实例容器，不要求给整个类补标 Contribution。绑定得到接收者后只转发目标方法。若要多个成员共享同一有状态实例，应先取得该实例再取其成员 callable，或使用同一已声明实例来源；独立绑定两个成员不隐含单例化。任意运行时外部对象动态注册为公共 Operation 不属于本次新增能力。既有 final/构造器限制是实现状态，不能倒推为业务需求。

**作者和调用者形态。** 作者仍只使用现有 `@Operation`，可标 class、object、顶层函数或成员函数，不增加 `OperationReference` 注解。以下 class 用法已由显式可选绑定批实现；函数入口见后文：

```kotlin
val scan = operations.resolve<ScanOperations>()
val result = scan.find(text, strict = true)
val optionalScan = operations.resolveOrNull<ScanOperations>()
val optionalResult = optionalScan?.find(text, strict = true)
```

函数同样是“取得一次 → 调用多次”。现有 SDK 生成 `bind<Name>()` / `bind<Name>OrNull()`，入口从原声明的 owner、Operation ID、名称和重载签名确定绑定，调用者不写 string key、手工包装类或注册表。同一函数名的重载交付同一 typed callable 的多个 `invoke`；同包生成入口重名时工具追加稳定声明后缀，不按 lambda 类型猜选。普通非泛型、无 context/vararg/default 的函数交付 Kotlin 函数对象；泛型/重载等由工具生成 typed callable，作者不维护该类型。绑定只做一次 resolve，后续 invoke 转发已持有的目标，不重选实现。

```kotlin
val next = context.operations.bindNextValue()
val first = next(1)
val second = next(1) // 同一 receiver
val optional = context.operations.bindUnavailableValueOrNull()
val echo = context.operations.bindEchoValue()
val number = echo(42)
val text = echo("generic") // 同一 callable 保留方法级泛型
```

这些名字来自真实 Diagnose 声明。函数绑定的源声明默认参数省略现已按下述原生 mask 转发接通；inline/reified、继承默认值及其他未覆盖形态仍需各自完成。context 参数及 primitive/reference vararg 的本批实际形态已通过编译和调用验证，不能由普通 lambda 或本批成功推断全部 Kotlin 声明信息已保留；现有未覆盖形态也不因此成为永久业务禁令。原“Operations 扩展函数每次 resolve 再执行”的生成入口已由上述绑定入口替换，不并行保留。


**输入输出及多版本。** 调用者获得 Operation 合同 API 及其公开签名所需的编译期类型材料引用（不将这些类型实现嵌入 API JAR）；参数、返回值、公开父类型、泛型边界/嵌套类型、callback 等公开可见类型必须有精确来源。普通本地调用直接传对象，不强制 Serializable、JSON、Request/Report 或字段投影；Container 独立负责物理边界的映射。平台/共享库类型由固定图指向共同来源；插件公开 DTO 也必须在交互双方可赋值，不能各自载入同名 DTO 再强转。签名中包含可见类型不代表复制实现的全部私有依赖。

同一 caller bundle 中 A/B 选同名 Operation v1/v2，只有同一可赋值合同空间兼容时才可沿共同静态类型使用。合同 ID/shape 相同只是必要描述，不替代实际 Class 身份和二进制兼容性；返回的实现私有子类若满足共同公开父类型可以使用，不要求所有实际返回对象类都提升为 API。若 v1/v2 公开 DTO/签名不兼容，保留不同合同/类型空间并诊断不能直接混用，不在本地暗做序列化转换。具体类投影及签名类型的精确材料路由由现有 SDK/加载图职责承接，不另设旁路加载器。

绑定固定实现、接收者及其类型/代码材料；更新、禁用、逻辑撤出不改变已交付引用。晚加载类、资源、native 仍由原材料 owner 保留，直至实际引用/资源使用结束；这不是业务可变状态自动快照。Settings/Storage 继续按隔离域和数据代规则，Resource 继续原 revision/冻结规则。

| 能力 | 当前实现状态 | 待实施与证据边界 |
| --- | --- | --- |
| class/object resolve 后直接使用 | `OperationIdentity` / `ScopedOperations` 已有必需绑定；业务对象不逐调用 resolve | 保持，不增加长期实例缓存 |
| 可访问插件对象 / Host 冲突选择 | 本轮目标，当前尚无该对象 API，歧义仍可由 ScopedOperations 抛出 | 动态请求边界未闭合；SDK→Host→双主题 UI→Diagnose 按上段推进，旧证据不算新链通过 |
| 显式可选引用 | `9cee2294` 已接通 resolveOrNull 与冻结缺失合同的精确 Class 核验 | class 及本批生成函数入口有真实 Diagnose AVD 证据 |
| 已有构造/默认参数 | `DefinitionProviderRenderer` nullable 仍按必需查询，普通默认参数跳过注入；已有单 Context 特例仍注入 | 保留已有能力，本轮不新增 nullable/default 自动注入规则 |
| 单函数先绑定 | `FunctionOperationRenderer` 已生成 bindName / bindNameOrNull；原逐调用 resolve 入口退出 | `cc3f2a7b` 覆盖基础绑定；后续 AVD 已覆盖下述源声明默认参数形态，继承默认值、value-class mangling 等仍未证 |
| 成员 receiver 构造 | 当前生成器已有普通类/object/factory 路径及构造限制 | 复用原路径，核实实例复用而非引入第二套管理 |
| 本地 I/O | 原生对象传递已有；Operation 接口/函数 contract 已加入原 API 闭包起点 | AVD 覆盖同 bundle 双 caller 双版本的 DTO/callback 输入输出；完整外部依赖、嵌套类型等闭包仍未证 |
| 多版本/冻结 | Diagnose 已有具体类及本批已绑定函数的双版本/撤出链证据 | 仅覆盖实际断言的 DTO/callback 与签名，不外推任意 DTO、全部函数形态或物理真机 |

**设计审查记录（2026-12-27）。** 作者按 lsprivilege-author-self-check 自检；非作者 `operation_binding_design_review`（gpt-6.1-sol / medium）按 lsprivilege-design-critic 审查 HEAD `fcf800ff` 上本节、对应规范及目标图差异，阻断 0，无待复审 finding。OpenSpec strict 与本轮 diff whitespace 检查通过；不代表实现或设备通过，用户本轮仅授权设计更新。

**DI 范围纠正记录（2026-12-27）。** 用户明确选择“保留已有构造能力，不扩展自动 DI”，取代上一轮 nullable/default 自动可选注入目标。作者自检后，原 critic `operation_binding_design_review`（gpt-6.1-sol / medium）定点复审 HEAD `b6843d0f` 上正文及规范差异，阻断 0，无待关闭 finding；OpenSpec strict 和本轮 diff 检查通过，仅更新设计，不恢复生产实施。

**实施顺序与最小验证。** 已按 Host 显式可选绑定、函数生成入口及 receiver 绑定的顺序推进；后续继续补未覆盖签名与公开类型材料/多版本路由；逐批删除失去消费者的旧入口，不并行新建运行系统。只在真实 Diagnose 链增加能区分新行为的必要场景：缺失可选而其他功能可用、显式可选绑定有候选返回实例/无候选返回 null、歧义和构造失败不吞错；同一个函数绑定多次调用保持 receiver 状态；同签名不同声明不混淆；A/B 双版本携带 DTO/callback 的实际可赋值交互及不兼容拒绝；捕获后撤出仍沿原实例和晚加载材料。优先复用既有场景，不新建资格工程。原设计修订阶段未运行产品测试，后续实施的实际证据另记如下。

**显式可选绑定实施证据（2026-12-27，`9cee2294`）。** 原 Operations/ScopedOperations 与 StandardBindingPlan 原位接通 resolveOrNull；只有精确冻结合同 Class 对应 MissingOperation 才返回 null，未知/同名异 Class、歧义和构造失败不吞错。非作者 optional_operation_code_review（gpt-6-luna / xhigh）首轮发现缺失路由按名字误接受异 Class，修复后定点复审关闭。实际工作树运行 `:shared:connectedAndroidDeviceTest`，class filter 为 DiagnoseCallerRuntimeDeviceTest 的 independentContributionsAggregateThroughOrdinaryOperation 与 oneCallerBundleUsesBothConcreteVersionsAfterDisableAndWithdrawal；日志 `shared/build/optional-operation-class-identity.log` BUILD SUCCESSFUL 16s，API31 AVD XML 时间 2026-12-27T03:02:30，2 tests / 0 failures / 0 errors / 0 skipped。覆盖正确缺失、存在、构造失败、歧义、未知 Class、第二次真实 capture 同名异 Class；不是物理真机，也不证明函数绑定和完整 DTO 闭包。未重复无关用例。

**函数绑定实施证据（2026-12-27，`cc3f2a7b`）。** 原 FunctionOperationRenderer 入口已替换为 bindName/bindNameOrNull；SDK 原投影增加 Operation 接口为 API 闭包起点，使函数合同及 DTO/callback 具有共同 Class。实际生成暴露并修复旧 KSP 跨轮保留 KSFile 和把 T 写成 T? 的问题。KernelSnitch 的 object 函数通过 compileDebugKotlin；真实工作树两个既有 Diagnose 用例通过 API31 AVD（日志 `shared/build/bound-function-diagnose-call.log`，BUILD SUCCESSFUL 10s，XML 2026-12-27T03:12:50，2 tests / 0 failures/errors/skips）。其中同 bundle A/B 的 v1/v2 已绑定函数在禁用/逻辑撤出、删除原归档、runtime.close 后执行，核对 receiver 计数 1→2、另一个根仍为 1、函数身份、suspend、T/T?、重载及 DTO/callback 输入输出。

非作者 optional_operation_code_review（gpt-6-luna / xhigh）对已覆盖形态无确认阻断；审查提出 context 命名参数和 vararg 数组转发的具名未知。Lead 未新增禁止规则，直接在同一 Diagnose receiver 加入实际形态：当前 Kotlin 2.5 的 compileKotlin 通过（`bound-function-context-vararg-compile.log`，732ms），仅重跑受影响双版本用例并断言 `context:value`、`ints:3`、`strings:a,b`（`bound-function-context-vararg-call.log`，BUILD SUCCESSFUL 7s，XML 2026-12-27T03:20:20，1 test / 0 failures/errors/skips），据此关闭这两个实际行为未知。没有把编译推断当缺陷或引入多余 spread/兼容分支。默认参数省略、inline/reified、任意外部依赖/嵌套类型闭包及物理真机仍不在该通过证据内。


**函数默认参数实施（2026-12-27，`c004f170`）。** 本批按用户恢复实施指令执行。 `bindName` 的 typed callable 保留参数名、原类型和省略标记；作者不增加注解，调用者仍直接 `val call = operations.bindDefaultValue(); call(); call(text = null); call(step = 7)`。唯一 SDK 已有 compiler plugin 使用 Kotlin 2.5 的 `ClassGeneratorExtension`，在编译器写出 class 前将生成的 `invoke$default` 省略 masks 转发给绑定合同内部桥，再调用该 provider 原始 Kotlin `$default`。普通完整实参调用仍直调原方法。默认表达式、求值顺序、前后参引用及私有实例状态由原 Kotlin 编译结果负责；没有复制表达式、按 null 猜省略、枚举所有参数子集或每次重新 resolve。生成的内部 `GeneratedOperationDefault` 事实仅供 SDK 编译处理，不是作者注解或第二个插件入口。转换后的 class 同时进入原 JVM/JAR 与 D8 产物链，没有最终 ZIP 专用补丁或对 Kotlin 输出的后写覆盖。

声明目录在原 shape 内记录源函数的可省略参数事实 `defaultArguments`，在原绑定器与普通 shape 一并核对；泛型等原 shape 仍为 UNAVAILABLE 时，也不能跳过这些已知事实。集合不一致产生该合同的 `ContractDefaultConflict`，不以共同 Class 掩盖不兼容；捕获时对事实列表作不可变副本。桥接参数的 suspend 属性来自声明事实，不按末参是不是 Continuation 猜测。`PluginIdentity.feature` / `ModuleIdentity.artifact` 已公开的 `org.osgi.service.feature.ID` 同批补齐 Host 精确类型路由。

**本批证据边界。** 真实 Diagnose 原独立贡献和双版本用例通过（API31 AVD，XML 2026-12-27T03:55:54，2 tests / 0 failures/errors/skips；`shared/build/operation-default-binding-final.log`）。实际调用包含任意已测子集省略、显式 null、私有计数及前参默认依赖、generic/context/extension/suspend/vararg、Long/Double、33 参数跨 mask 与 extension 位移、object/@JvmStatic，以及非 suspend 的显式 Continuation；调用仍发生在禁用、撤出、删除原归档与管理 close 之后。对真实捕获目录副本清空一个版本的默认事实，再经原加载器和 StandardBindingPlan 验证具名冲突与其他绑定保留；这是目录事实故障注入，不声称已安装运行完整不兼容源码版本。编译期间真实增量路径未使用 daemon fallback；先前复制默认表达式触发私有访问的失败方案已删除，未记为通过。继承默认值、第三方预编译声明、value-class/JVM 名称 mangling、inline/reified、普通具体类直接调用的默认桥、完整外部类型闭包与物理真机仍未由本批证据关闭。已有构造与 DI 边界不变。非作者 optional_operation_code_review 已关闭 Continuation 误分类 finding，限定范围剩余确认阻断 0；Feature ID 路由单独提交 `163bad40`。

**具体类默认调用实施（2026-12-27，`2c820ce8`）。** 原 `OperationClassProjection` 原位保留 canonical 类的 Kotlin 静态 `$default` 入口，将其转发到接收实例的 synthetic 虚桥，再进入该版本私有 Implementation 的原生 `$default`。外部调用不再把这类入口改写到 caller 自己版本的静态实现。mask、Continuation、宽参数与 marker 按原 descriptor 转发；默认表达式仍由该实例版本的 Kotlin 编译结果执行。调用者继续直接 `operation.defaultSnapshot()`，无需 bind 包装或新注解。既有构造能力不变，不扩展自动 DI。

声明目录的默认参数事实直接由同一 functions 集合产生，覆盖具体类、合同声明和函数组；删除 publication 中重复携带的 defaultArguments。默认事实在原 source signature 上另记 suspend、返回类型和显式/默认 JVM 名，避免 generic/context/extension 的完整 shape 为 UNAVAILABLE 时放过这些差异。生成 callable 的身份格式保持原样。

本批在真实 Diagnose 的同 bundle A/B 中分别注入 v1/v2 具体类，撤出、禁用、删除原归档并关闭管理 runtime 后直接调用默认参数方法，覆盖实例私有计数、前参引用、显式 null、完整实参、泛型与 Long/Double suspend 默认参数；另一个根实例计数独立。沿用原捕获目录副本故障注入，修改 genericDefault 的 suspend/返回事实，要求原 StandardBindingPlan 报 ContractDefaultConflict，独立 Operation 仍可绑定。这是目录兼容负例，不是独立不兼容编译产物安装证明。整体 object 多版本、继承/self-type、value-class mangling、inline/reified 和物理真机不由本批证据关闭。

本批证据：非作者 optional_operation_code_review 定点复审无剩余确认问题；`class-default-diagnose-review-verified.log` BUILD SUCCESSFUL 5s，API31 AVD XML 2026-12-27T04:16:45，1 test / 0 failures/errors/skips。审查修正后的两次失败均为测试代码问题（断言导入、renderType 的反引号字面量），读取实际生成目录后修复，再跑同一用例通过。未运行无关门禁。

**整 object 多版本实施（2026-12-27，`916dacd8`）。** `OperationClassProjection` 将声明为 object 的 Operation 纳入原共享 API/私有 Implementation 投影；原 factory 继续读取该版本 Kotlin INSTANCE，没有第二套实例工厂或框架单例缓存。调用者直接构造注入 object 类型，普通方法及默认参数沿绑定实例执行。每个实现类加载空间保持 Kotlin 单例语义：同一冻结图的不同调用根取得同版本同一对象，v1/v2 为不同对象。源码直接访问 object 名称仍指向自己的版本，不将未绑定静态访问偷换成域选择。

真实 Diagnose 新增 `DiagnoseVersionSingleton`，复用原同 bundle 双 caller 双版本用例。先验证跨根引用相同且两版本不同，再在禁用/撤出、删归档和管理 runtime.close 后首次执行 suspend 默认参数方法、晚读版本资源；得到 one:1/two:1，另一个根再调用得到 one:2/two:2。该行为不等于业务可变状态快照，未新增 DI 或永久缓存。整 object 的普通实例路径已据此接通；继承/self-type、静态特殊形态和物理真机不由本批证据关闭。

本批证据：`shared/build/object-operation-diagnose-final.log` BUILD SUCCESSFUL 10s；API31 AVD XML 2026-12-27T04:20:20，1 test / 0 failures/errors/skips。非作者 optional_operation_code_review 定点复审无确认阻断。首次编译遗漏 CallerB 转发方法，补齐后运行原用例通过；无额外资格工程或全套重测。

**公开字段泛型闭包实施（2026-12-27，`d6a3556e`）。** 原 `OperationClassProjection` 的 public/protected 字段遍历除擦除 descriptor 外，也读取实际 JVM Signature，复用方法/类已使用的传递类型闭包。公开 DTO 的 `@JvmField val values: MutableList<Item>` 即使没有 getter、构造参数或其他方法直接声明 Item，Item 也有共享精确来源；未因此把所有私有字段或实现依赖提升为 API。

真实 Diagnose 新增无参 `DiagnoseFieldEnvelope` 及 `DiagnoseFieldValue`，Item 只出现在公开字段的泛型参数中。原函数绑定链把 caller 创建的 envelope 交给所选 v1/v2 provider，provider 读取原 item、写入自己的新 item 并返回原 envelope，caller 核对 `output === input` 后读取新 item。所有调用发生在撤出、删归档和管理 close 之后。修复前同一真实用例复现 `DiagnoseFieldValue cannot be cast to DiagnoseFieldValue`（field-dto-before.log），证明缺失类型来源会破坏原生双向对象传递；不使用序列化转换修补类型身份。

本批实际验证：`shared/build/field-dto-fixed.log` BUILD SUCCESSFUL 38s；API31 AVD XML 2026-12-27T04:24:43，1 test / 0 failures/errors/skips。只运行同一真实 Diagnose 用例的修复前复现与修复后验证；非作者 optional_operation_code_review 定点复审无剩余阻断。物理真机及外部依赖的完整闭包仍未据此验证。

**返回自身类型实施（2026-12-27，`2392c707`）。** 原具体类/object 投影将实现改名后，普通 `fun self(): MyOperation` 的实现 JVM descriptor 也变成返回私有 Implementation，与共同合同入口不同。原投影现按协变返回桥方式保留原 descriptor 的 synthetic bridge，调用版本私有原方法并直接返回同一对象；不创建代理、不复制业务状态、不重新选择版本。原生默认参数桥与此返回桥组合，默认调用和完整实参调用均保持实际接收实例。

本批适用返回类型为声明 owner 本身、实参 JVM descriptor 不因投影改变的普通实例方法。self-type 作为参数、数组/泛型容器中的自身类型及继承仍需独立完成，不能由此推断任意 self-type 已支持；不新增禁令。Diagnose 对同 bundle A/B 选择的 v1/v2 普通类及 object 核对 `self() === original`，普通类另验证 Long/Double 默认参数与显式实参，沿返回对象读取精确版本 identity；调用均在撤出、删归档及管理 close 后进行。

非作者 optional_operation_code_review 对本批定点复审无确认阻断。返回自身类型的实际证据：`shared/build/self-return-diagnose.log` BUILD SUCCESSFUL 46s；API31 AVD XML 2026-12-27T04:28:39，1 test / 0 failures/errors/skips。本批只运行一次受影响的原 Diagnose 双版本用例，未运行无关门禁；不作为物理真机证据。

**旧分发接口退出（2026-12-27，`63e03762`）。** 全仓生产、生成器、bundled 和工具源码核对后，旧 `OperationRegistry`／`OperationDispatcher` 的唯一消费者为 `FakeRunSessionRegistry` 及其自测；真实 Host 已沿 ScopedOperations 与 caller factory 交付对象。本批删除两个旧 SDK 接口、API baseline 对应声明，以及 fake 和仅测试该 fake 的 402 行代码。旧 fake 的统一 method-key 分发、异常转 Outcome 和管理 close 后拒绝调用不再代表普通本地 Operation 合同；其测试不能当现行 Host 证据。普通对象生命周期仍由既有真实 Diagnose 的关闭后调用覆盖，不用另一个 fake 替换。

非作者 optional_operation_code_review 复核删除范围无阻断；既有 testkit 构建版本改动不在本批提交中。仍被旧数据/Container 代码或测试引用的 OperationValue/Call、编码入口和 GeneratedOperationRoute 不在本批强删；此项不代表所有旧层已退出，也不宣称原旧 JVM 测试套件已全部迁移。必要验证为受影响 testkit 主源码编译与实际 API dump 生成（retired-operation-registry-removal.log，BUILD SUCCESSFUL 2s），实际 dump 与提交 baseline 均无已删接口，源码精确名称查询无剩余消费者；未重复运行不受影响的 Diagnose。

**旧生成分发与 Operation 专用编码退出（2026-12-27，`a81648fb`）。** 当前 KSP 只生成 definition provider 和已绑定函数入口；源码与资源核对不再有 GeneratedOperationContract/Contribution/LocalDispatcher/Module 的生成、注册或生产消费者。删除这四类旧 SPI，以及仅被它们引用的 EncodedOperationRequest、OperationRequestEncoder、RootRequestBinder 和 Host 未使用 imports；API baseline 同步删除对应 DefaultImpls。没有新增兼容注册层。GeneratedOperationRoute 仍被旧 JVM 测试 mock 引用，OperationValue/Call/Outcome/Surface 仍有数据/物理边界消费者，均不在此批强删。

非作者 optional_operation_code_review 定点复审无确认阻断。原工作树未提交的 ResourceRefOperationWireTest 依赖已停止生成的 ServiceLoader 模块与 transportAdapter，不能继续代表普通本地调用；其非默认 contract 断言迁入真实 Diagnose 函数组后删除旧文件。A/B 先绑定 resourceReference，再传入 ResourceRef(document, revision=4, typeId=diagnose.document, contract=diagnose.document.v7)，核对返回同一对象及精确 contract。原双版本用例在撤出/删归档/close 后执行并通过（retired-operation-generation-removal.log，BUILD SUCCESSFUL 18s；API31 AVD XML 2026-12-27T04:36:23，1/0）。同批生成实际 API dump，七类及配套 DefaultImpls 均不存在。本地对象传递证据不代表 Container 跨进程 ResourceRef 搬运已完成，物理边界需求仍归原 Container 路线。

**真实 Diagnose native 冻结接线（2026-12-27，`10b3f1f1`）。** Diagnose 改用唯一 plugin-sdk 已有的 AGP Library/AAR producer，CMake/NDK 由标准 Android 构建负责，未新增 native 构建模块或加载器。保留 compileSdk 37.2、JVM target 21 和原 minSdk 31；编译 arm64-v8a/x86_64。第二版本包复用原 producer 的 jvmBundle 输入，包含同名 libdiagnose_counter.so；独立 diagnose-plan-provider 经已有 androidPluginJvmApiElements 编译消费 API，原发布/Feature/Repository链不变。构建切换首次暴露 compileSdk 与 JVM target 差异，按准确编译错误对齐后通过，不将这些失败记作 native 运行失败。

Host 原 AndroidBundleMaterializer、ABI 选择、版本私有 loader 与 captured retention 已有 native 路径；本批实际使用它。新增 private DiagnoseNativeVersion 在首次业务调用时 System.loadLibrary，JNI 库内原子计数用于区分两份相同 SONAME 的加载状态。原同 bundle 双 caller 用例在禁用/撤出、删归档和 runtime.close 后首次进入 native，两版分别 one:1/two:1，另一调用根再调用各自到 2。native-freeze-diagnose-aligned.log BUILD SUCCESSFUL 10s，API31 ARM64 AVD XML 2026-12-27T04:43:04，1/0；设备 ABI 实读 arm64-v8a。producer 变更影响独立插件消费，因此另跑原 contribution 聚合方法，native-producer-contribution-call.log SUCCESS 4s，04:43:47，1/0。

非作者 optional_operation_code_review 定点复审无确认阻断，shared/build.gradle.kts 的既存依赖升级未纳入提交。本批只证明当前 AGP 产物与原 Host 路径上的双份同名 JNI 库晚加载和独立状态；x86_64 只编译，物理真机、JNA、多库依赖链、加载失败路径、native 最终卸载/GC和完整 V6 仍未据此关闭。旧 GeneratedOperationRoute 测试还依赖退役安装/runtime/resource API，未用删 mock 方式伪装迁移完成。

**同 bundle native 依赖链实施（2026-12-27，`65b343b1`）。** 将 Diagnose 的库内计数移到独立共享 `libdiagnose_state.so`，JNI 库通过正常 CMake SHARED target 和 PRIVATE 链接调用它，Kotlin/Host/原用例断言不变。NDK llvm-readelf 检查 ARM64 JNI 库实际动态段含 DT_NEEDED libdiagnose_state.so；两个最终 Android bundle 均含 arm64-v8a/x86_64 的 counter/state 两库，非静态链接或只检查源码配置。原双版本撤出/删归档/close 后首次 JNI 调用，依赖库状态各自 1→2，证明当前同 bundle 同名依赖的解析与隔离。

非作者 optional_operation_code_review 核对源码与实际产物/调用证据后无新增 finding。实际证据：native-dependency-freeze-clean.log SUCCESS 6s，ARM64 API31 AVD XML 2026-12-27T04:50:16，1/0。首轮构建被 D8 的空格数字副本污染挡住，按 AGENTS 清理工具处理：先将三个真实 AGP 报告目录原位规范化名称（保留内容），再删除26个污染文件，0失败；未改变源码或验收判据来消除重复类。本批没有新增加载/预加载/路径回退逻辑；跨 bundle 依赖搜索、JNA、物理真机、失败清理及最终卸载仍未由此验证。

**共享 JNA 精确路径实施（2026-12-27，`5e4c8df8`）。** Diagnose 通过原版本 classloader 的 native resource URL 取得捕获文件，使用成熟 NativeLibrary.getInstance(absolutePath, OPTION_CLASSLOADER) 并持有 lazy library 引用，调用已存在 state 库的导出函数；Host未新增JNA分发器、全局搜索属性或预加载层。最初按库名加 OPTION_CLASSLOADER 加载时，library.file 不满足捕获路径相等断言；本机 JNA 5.19.1 源码说明 process-wide name dlopen 先于末尾资源查找，故不能把该选项当精确来源保证。失败断言只证明文件路径事实未符合要求，不据此宣称已证明加载了另一版本映像，也不禁止可信插件自行按名加载。

非作者 optional_operation_code_review 定点复审无具名阻断。共享instrumentation测试APK补入与androidApp一致的jna:5.19.1@aar运行依赖；shared/build其他既存依赖升级不归本批。原双版本用例在撤出/删归档/close后执行JNI及JNA，JNA核对所选文件为各自捕获native文件、版本标签为one/two、两个初始计数相同且为正、另一调用根各自增加1。没有假定共享JNA与原JNI linker namespace必然共享同一计数初值；动态调用和跨版本状态隔离分别断言。jna-exact-freeze-diagnose.log SUCCESS7s，ARM64 API31 AVD XML2026-12-27T04:56:10，1/0。private JNA、跨bundle库搜索、最终卸载/GC、物理真机和完整V6仍未由此关闭。

**跨 bundle native 实际缺口（2026-12-27，实施中，未通过）。** 现有独立 diagnose-plan-provider 改用同一 SDK 的 AGP/AAR 产物链；新增 JNI 库 libdiagnose_provider.so，链接 Diagnose bundle 的 libdiagnose_state.so。provider 的最终 Android jar 仅包含 provider 库（arm64-v8a/x86_64），state 库从 provider AAR 中排除；NDK llvm-readelf 确认 provider 的 DT_NEEDED 包含 libdiagnose_state.so。原 independentContributionsAggregateThroughOrdinaryOperation 在禁用、逻辑撤出、删除发行归档及 runtime.close 后，通过普通 Operation 聚合执行真实 contribution，首次 JNI 加载失败：`library "libdiagnose_state.so" not found ... in namespace classloader-namespace`。证据 cross-bundle-native-before.log；ARM64 API31 AVD XML 2026-12-27T05:12:02，1 test / 1 failure。本次是明确的运行期失败，不是编译失败，也不外推物理真机结果。

当前 AndroidModuleClassLoaderFactory 仅把本 bundle 的 nativeDirectories 传给 DexClassLoader；依赖类/资源已可达，不代表动态链接器拥有依赖库路径。Host 修复尚未实施；不能靠给 provider 再打包一份 state、插件手工预加载或直接拼接所有多版本目录来关闭此项。下一实现须沿原固定图形成 native 精确来源/DT_NEEDED 闭包，保留同名歧义诊断与冻结材料寿命；实际用例保持成功判据，不改成“预期失败”。本批 fixture 未完成，不作为 V6 通过或已提交实现。

**跨 bundle native 闭包接线（2026-12-27，`50db3f8c`）。** native 事实生成归入唯一 SDK 的共用 AndroidDexBundleTask，AGP/AAR 与 JVM/JAR 输入及现有 version2 task 共用 AndroidNativeProjection；不再只在 AAR adapter 生成。复用所选 NDK 的 llvm-readobj JSON 读取最终 JNI 内容的 ABI、SHA-256、SONAME、DT_NEEDED；平台依赖名称来自同一 NDK 对应 ABI/minSdk 的公开 sysroot stub 集合。AGP沿公开 sdkComponents.ndkDirectory；JVM producer 的 native 输入使用 androidPlugin.ndkVersion（默认30.0.16248370）。无JNI输入不取得NDK。生成事实随最终bundle分发，未加入手工实例注册表或ELF解析器。

原 AndroidModuleClassLoaderFactory 接 AndroidNativeLibraryScope：按每个代码owner的固定依赖范围解析native闭包；从投影条目和实际文件并集保留候选，缺失/摘要错误仍保留SONAME身份。目录先canonical，避免Android /data/user/0和/data/data别名导致事实错配。递归closure同时保存plugin文件与platform SONAME claim，按最终owner namespace统一检查；跨嵌套依赖的platform/plugin同名也不丢失。重复来源、plugin/platform冲突及不属于已知平台的未解析needed保存为相关native入口错误，真实findLibrary时具名失败；普通Operation准备不因这些native语义错误整体失败。未登记的loadLibrary名称和显式System.load保持原公开行为。没有精确link-provider证据的同名歧义不采用目录首项。

每个owner的native搜索目录仅含已解析文件的符号链接，链接和原文件均处在同一捕获材料retention中；不复制native正文、不引入全局库缓存、不在管理close时释放材料。初次尝试hardlink在API31 app目录中报AccessDeniedException，最终改用symlink；不改变原始文件权限或系统策略。Files.walk清理不跟随符号链接。metadata首次匹配失败与hardlink失败分别保留于cross-bundle-native-fixed.log和native-closure-diagnose.log，不记作通过。

symlink首次接线native-closure-symlink-diagnose.log SUCCESS7s且configuration cache reused；修复独立审查发现的跨嵌套platform/plugin冲突后，最终native-closure-reviewed-diagnose.log SUCCESS42s、ARM64 API31 AVD XML2026-12-27T05:35:56，原独立contribution聚合与原具体类双版本冻结两例，2/0。前者在禁用/撤出/删发行归档/close之后首次执行provider JNI并通过DT_NEEDED读取独立Diagnose bundle的state；后者保留两版JNI依赖状态和共享JNA路径/递增断言。此次不宣称JVM producer独立native运行、vendor扩展平台库、歧义故障注入、共享JNA跨bundle DT_NEEDED、private JNA、最终GC/unload或物理真机已通过；精确link-edge消歧和完整V6仍保留。非作者optional_operation_code_review已按原关闭条件关闭缺失候选身份、未解析needed来源、JVM producer事实缺口和跨嵌套platform/plugin冲突；代码审查不充当故障注入或物理真机证据。

**共享/私有 JNA 路由接线（2026-12-27，`ff811235`）。** 原 Android loader 不再无条件把com.sun.jna.*交给Host：固定classSources内有该类时沿原精确owner，无来源时仍使用已有Host共享路径。真实diagnose-plan-provider以标准Gradle Sync取JNA 5.19.1 AAR的classes.jar与目标ABI的jnidispatch，用公开AGP sources接口分别接Java resources/libs/jna.jar与jniLibs；原Bundle-ClassPath、DEX和native projection负责最终产物，无新SDK入口、运行时容器或JNA分发器。

实际contribution在撤出/删归档/close后首次使用private JNA；先核Native及NativeLibrary的定义loader与provider一致，再用捕获的state绝对路径调用真实导出函数。未把private JNA对象交给Host共享JNA，仅返回普通计数/诊断文本；不假定其计数初值与共享JNA namespace一致。最终jar确认含libs/jna.jar、两ABI的provider/jnidispatch；code-space声明包含私有Native/NativeLibrary，native事实包含dispatch及libc/dl/m依赖。

必要排障：sourceSets不接受Provider，裸DirectoryProperty又丢失任务输出依赖，前两次只到配置失败；按本机AGP SourceDirectoriesImpl公开接线，将DirectoryProperty绑定到Sync task输出并注册generated source。实际运行随后暴露AGP不会把Java resources里的.so作为JNI打包，改用jniLibs入口；未关闭校验或通过手工预加载绕过。最终private-jna-native-source-diagnose.log SUCCESS8s，ARM64 API31 AVD XML2026-12-27T05:45:25，原独立contribution私有JNA与原具体类双版本共享JNA用例2/0。此前private-jna-task-output-diagnose.log为1失败/1通过，不算本批通过。非作者optional_operation_code_review对Host路由、类身份/native调用与最终jniLibs/task-output接线定点复核无具名问题。当前证据不外推最终GC/native unload、不同版本JNA ABI组合、物理真机或完整V6。

**多代码根具体类投影（2026-12-27，`b5f663ea`）。** 原 AndroidDexBundleTask 的单一根前置条件会让携带嵌套 JAR 的插件跳过 Operation/API 投影。本批在同一转换入口汇集已声明代码根的逻辑 class，拒绝重复 class；OperationClassProjection 返回实现 class 的原始来源，再按原 root 回写，嵌套 JAR 保留其资源，目录根只替换所属 class。API 继续由同一个投影结果生成，不新增 loader 或调用分发层。

真实 Diagnose 既有 v2 发行产物携带嵌套 JNA 及其 JNI，v1 维持 Host 共享 JNA；原双版本用例在撤出、删除归档及 close 后核两种 JNA 的实际 defining loader，并执行具体类/object/函数与 native 调用。两版最终 API 摘要相同（1c39e337583699f920bd998e651c838a86cdc2761219af519734e4fcc6bd6141，37 classes），均含版本私有 DiagnoseVersionOperation__Implementation；只有 v2 含私有 NativeLibrary 及嵌套 DEX。共享/私有 JNA 不承诺相同计数初值，因此断言各自为正并各自递增 1，保留版本标签、精确文件及类型来源断言，不把 namespace 初值相等当业务要求。

本轮 multiple-code-roots-diagnose.log SUCCESS45s；ARM64 API31 AVD XML2026-12-27T05:55:44，原双版本及独立贡献用例2 tests / 0 failures / 0 errors / 0 skipped。非作者 optional_operation_code_review 定点复核四个代码文件，未发现具名问题；审查未运行构建。该证据覆盖外层 Operation 与嵌套私有库的实际组合；嵌套根内声明 Operation、任意继承/外部公开类型闭包、不同 JNA 版本 ABI、物理真机及最终卸载/GC 未由此证明。

**具体类 Self 参数与公开交互（2026-12-27，`f6672f3e`）。** 原整体 ClassRemapper 会把 `peerIdentity(other: Self)` 改成仅接收本版本 implementation 的方法，原 Diagnose 双版本真实调用因此出现 AbstractMethodError（operation-self-parameter-diagnose.log，API31 AVD06:02:13，1/1）。原投影现将共同值类型与实现 owner 分开：普通 Self 参数、返回值、泛型签名、字段值、数组、类型判断及公开 virtual 调用保持 canonical；构造、INSTANCE、private/static 实现和方法句柄指向对应物理 owner。default stub 仅隐藏 receiver 使用 implementation，普通 Self 参数仍保留共同类型。旧的自类型协变 return 补桥随之删除，不引入新 dispatcher 或 DI 规则。

访问版本私有字段/方法时才按物理 owner 转型，参数通过局部槽保序暂存与重装；公开 peer 参数不强转本版本。Kotlin inline 别名、协程恢复及 synthetic accessor 仍能访问绑定实例的私有状态。早期修复曾因 this 别名/private accessor 的 verifier 错误失败；额外 ASM 数据流 helper 和分析依赖已撤掉，没有作为第二套长期机制保留。随后原 callback 暴露 invokedynamic 句柄仍指向 canonical 的 NoSuchMethodError，现与普通 static/private/构造句柄一起按实际职责处理，公开 virtual 句柄保持共同 owner。私有 nested helper 的匹配比较转换后 descriptor，不拿原 descriptor 与改名后签名直接比较。

真实 Diagnose 的 A/B 原具体类用例在撤出/删归档/close 后双向传入对方版本，普通方法返回对方 identity；同版本 default-this 调用保持正确。路径包括 private Self 字段保存、private helper、private nested Peer 参数、分支与 Self 数组；原默认参数、callback、suspend/object/JNA/native 断言继续执行。operation-self-method-handles.log SUCCESS45s，API31 ARM64 AVD06:11:40，1/0；新增 nested helper 实际消费及定点匹配修正后，operation-self-nested-helper.log SUCCESS42s，XML2026-12-27T06:12:41，1 test / 0 failures / 0 errors / 0 skipped。前述失败日志不计作通过，未重复无关用例。

非作者 optional_operation_code_review 按最终源码定点复核，未发现本批已覆盖形态的具名阻断；已删除的数据流 helper 与上一批 2/0 证据不计入本轮审查依据。

本批不承诺跨版本直接读取对方私有字段或调用对方私有算法：两个 implementation 仅共享公开合同，私有布局/算法没有由 shape 建立兼容协议。这是仍待澄清的 Self 语义边界，不新增禁止 Self 的规则，也不把普通公开交互通过外推为完整 Kotlin、公开 nested 类型闭包、任意继承、物理真机或最终 GC/unload 已完成。

**公开 nested DTO 的共同身份（2026-12-27，`c42880b4`）。** 原 shared 闭包已经能从公开签名找到 Operation 内部 DTO，但随后按 `Operation$*` 前缀生成 renamed，且私有输出分支优先于 shared，仍会把公开 DTO 搬到私有实现。原 OperationClassProjection 现让已属于 shared 的非 Operation 类型退出私有改名集合；真实 Operation 本身继续投影。canonical 的 InnerClasses 元数据保留共同公开类型，使普通 Java declaredClasses 能发现对应 nested DTO。没有把 private helper 一并共享，也没有第二份类型注册表。

真实 Diagnose 增加 static nested `PublicValue<T>`，沿原 A/B 双版本、撤出/删归档/close 后路径实际返回并双向传参，检查两份 DTO 的实际 Class 相同且等于调用者静态引用；普通/default 参数返回对方 identity，declaredClasses 含该类型。原 private nested Peer 场景继续执行。最终两版 API 摘要同为6b3b5eedfefa412dd5aba0fb213815dfb835bc25b240e8352d22b6da47711e26，API 含 DiagnoseVersionOperation$PublicValue，私有集合保留 DiagnoseVersionOperation__Implementation$Peer，无私有 PublicValue。operation-public-nested-value.log SUCCESS48s，API31 ARM64 AVD XML2026-12-27T06:20:23，1 test / 0 failures / 0 errors / 0 skipped。非作者 optional_operation_code_review 对当前四文件差异定点复核，无确认阻断；审查未运行构建。未据此证明捕获 outer 的 inner 类、带版本私有行为的任意 DTO、公开 nested Operation 或物理真机；未重跑无关用例。

**无消费者的旧 Operation 描述层退出（2026-12-27，`5e28dd8a`）。** 核对真实 KernelSnitch 后确认其已采用 object 中两个标注方法、辅助逻辑归 object、DTO 在 dto 子包，无需再迁移一遍。全仓源码/生成器/真实 bundled 核对发现 OperationDescriptor、OperationSurfaceDescriptor、OperationCall 只剩 SDK 定义和未使用 import；本批删除三个类型及对应 API baseline，OperationRuntime.kt 不再保留空壳。仍被物理运行链使用的 OperationCallResult 原样移至 OperationOutcomes.kt，OperationRef/Value/Outcome/Fact 及旧 metadata 的实际消费者不在本批删除范围。GeneratedOperationRoute 仍被未迁移的旧 JVM 测试引用，未用删除 mock 冒充完成测试迁移。

必要验证仅为 `:plugin-devel:api:generatePluginApiDump :shared:compileAndroidMain`，retired-operation-descriptors.log SUCCESS11s；移除三类后实际 dump 额外暴露既有 baseline 漏记已批准 Operations.resolveOrNull 的两行，已按当前真实 dump 定点补齐，无生产 API 新增。最终 baseline 与实际 dump 字节相同，diff 检查通过；没有运行设备用例或无关测试。非作者 optional_operation_code_review 定点复核删除边界、alias 及 baseline 补记，无具名阻断。

**普通对象释放后的材料回收：初始失败与引用来源（2026-12-27，后续修复见下）。** 新增真实 Diagnose ordinaryCallerKeepsMaterialUntilItsReferencesAreReleased 用例，经原 Host 安装、全局启用、域选择和 prepare 创建普通 diagnose.version；撤出/close 后仅由测试 AtomicReference 持有业务对象，材料仍存在且 identity 可调用。准备在独立普通 helper 内完成，返回值只含业务对象 holder、实现 loader 的 WeakReference/ReferenceQueue 和路径；不执行 native，不把准备 runtime 或 Class 带回测试外层。释放 holder 后请求 GC，15 秒内未观察到 loader 入队，ordinary-caller-reclamation-enabled.log FAILED19s，API31 ARM64 AVD XML2026-12-27T06:32:29，1/1。此前两次失败分别是新增用例错误的方法名和漏全局启用，均未进入回收验证，不归因为生命周期缺陷。

对实际失败进程增加只读诊断后，ordinary-caller-reflection-cache-diagnostic.log 的 API31 AVD XML2026-12-27T06:35:06（1/1）明确报告 kotlin.reflect.jvm.internal.CachesKt 的 CACHE_FOR_BASE_CLASSIFIERS 和 K_CLASS_CACHE 均以 DiagnosePrivateDocument 的实际 Class 为强 key，且其 loader 正是待回收实现 loader。该诊断没有清理或改写缓存；临时读取私有 cache 字段的代码已移除，回归用例保持真实未通过状态、未作为完成实现提交。

所用 kotlin-reflect 2.5.0 本地源码 CacheByClass.kt 的 ConcurrentHashMapCache 在 ClassValue 不可用时使用强 key/value ConcurrentHashMap；Android 官方 ClassValue 自 API34提供（https://developer.android.com/reference/java/lang/ClassValue），本次设备实际API31。生成的 DiagnosePrivateReader.resourceReaderTypes 在 prepare 无条件 typeOf<DiagnosePrivateDocument>，构成已确认的全局保活根，不是仅凭 GC 超时猜测。尚未证明它是唯一保活根。此前 mapper/TypeFactory 局部化仅约束自有缓存，不能代表 kotlin-reflect 的全局缓存也局部化。

设计咨询 operation_binding_design_review 只读确认：现有 ResourceDataSchema 可用于避免准备期不必要的 KType 创建，但 read/snapshot 的 typeOf、ResourceDataMapping 的成员/构造反射及 Jackson KotlinModule 仍会触发该缓存，故只延迟元数据不能关闭真实 Resource 后回收。最小完整候选为保留当前映射并治理所选 kotlin-reflect fallback cache；全面生成 accessor/constructor 与替代 KType 则是更大的设计差异。候选尚未批准/实施，不提高 minSdk，不全局清空缓存、不把弱 key 加强 value 当修复，也不将本次失败改记为通过。后续须分别验证未使用 Resource 和实际 Resource/Jackson 使用后的释放，原业务对象继续可用合同不变。

**反射缓存局部兼容修复（2026-12-27，937995e6）。** 保持现有 Resource KType、Jackson KotlinModule、Operation 作者与调用者接口；不以准备期延迟 typeOf 代替修复。候选在现有 plugin-devel/sdk-gradle-plugin 构建逻辑中，通过 Gradle artifact transform 为 Host Android 运行依赖产生唯一 kotlin-reflect 工件，仅替换 API34 以下实际使用的 ConcurrentHashMapCache 实现；不添加 SDK 插件 ID、工程模块或运行时缓存管理 API，不更改编译器/Gradle 自身的 kotlin-reflect。应用、worker 所在 APK 与 shared 的设备测试必须消费同一变换规则，未覆盖的消费者不能算完成。公开 AGP/Gradle 接入和最终依赖选择仍须实施时核实，不以登记 transform 当作实际生效。

缓存以弱 Class key、弱 value 保存计算结果，避免 value→Class→loader 反向保活。map 读写使用同一锁；compute 在锁外执行，随后重新取得锁，返回并发已发布的活 value 或安装本次结果。compute 抛错时不写缓存；get 返回的对象在调用期间由普通强引用保持。clear 只清当前缓存，不承担插件退休或材料删除；不得加入运行时反射清全局缓存、人工 enqueue 或以 session close 触发失效。类型仍由实际 Class 判定，不改用 FQN；泛型缓存的外层 value 也必须弱持有，其内含 KType 的 map 不能再被全局强根持有。允许缓存结果重算，不能将弱缓存导致的重算误当作业务实例重建；Kotlin 现有 ClassValue 分支本就允许缓存值回收后重算，具体 public 语义仍需定点核对。

补丁只针对选定 kotlin-reflect 2.5.0 的目标 class；当前 javap ABI 为包私有 final ConcurrentHashMapCache extends CacheByClass，构造 Function1、get(Class):Object、clear():void。构建应核对输入版本、目标 class 内容身份及 ABI，不匹配时具名失败，不能静默使用未修复分支；保留上游其他条目及许可，不增加同名 class 覆盖顺序。实现优先把逻辑放入被替换 class，避免增加 SDK runtime helper 的二进制依赖。维护代价是 kotlin-reflect 升级时复核这一内部类与变换规则；上游修复后删除变换，不保留平行缓存实现。独立 operation_binding_design_review 对本节定点审查无阻断，确认不改变已批准合同、owner、物理边界或验收原则，按既有修复授权实施，不新增请批。尚无修复后运行证据，不宣称已消除所有保活根。

验收沿既有 Diagnose 真实 Host 路径分别覆盖普通 Operation 和实际 Resource/Jackson 使用后的持有/释放：持有期间撤出并关闭准备 handle，原对象与固定内容继续可用；释放所有真实 owner 后，观察 loader 的 ReferenceQueue 和实际材料删除。测试不得持有准备图、Class 或反射结果作为隐藏根，不能通过主动清缓存取得通过；超时作为待调查失败，不推导 JVM 必须在固定时限 GC。需要核验运行 APK 实际含变换后的类，不能以 JVM 单测或构建成功代替 Android 行为。API31 ARM64 AVD 结果与物理真机证据继续分列。

**局部修复实施证据（2026-12-27）。** 原 SDK 构建逻辑新增 AndroidReflectionCacheCompatibility，使用 AGP 公开 Component.runtimeConfiguration 请求 Gradle 工件变换；非 kotlin-reflect JAR 原样透传，目标仅替换已固定摘要的 ConcurrentHashMapCache。最初把属性放到组件 metadata 导致变换前 variant 不匹配，构建7秒失败，未运行测试；改为 artifactTypes 属性后，ordinary-caller-weak-reflection-artifact.log SUCCESS40s，API31 ARM64 AVD XML06:49:44，1/0，实际持有期间调用成功、释放后 loader 入队且材料删除。

补充真实 Resource/Jackson 路径时，首次 source List 与请求 Iterable 的静态覆盖被拒（XML06:50:32），这项容器可赋值兼容当时未处理，后续定点修复见下，未通过放宽所有集合匹配掩盖。为了明确触达泛型缓存，真实 DiagnosePrivateReader 改返回 DiagnosePrivateGroup<DiagnosePrivateDocument>，rows 与既有请求均为 Iterable；生成 typeOf 的实际类型参数已核实。第二次失败（XML06:51:10）定位为生成目录把未标注问号的 T 按可空上界替换成 DTO?，并非缓存回收失败。停批 debug 后，ResourceReaderFacts 两处类型参数替换改用 isMarkedNullable，只把显式 T? 加为可空，保持实际入参自身可空性；不给作者 T 加 Any 上界。resource-caller-generic-nullability-fix.log SUCCESS8s，API31 ARM64 AVD XML06:52:47，1/0，真实读取返回 [1.0.0]、未触发 unrequested getter，随后 loader 入队、材料删除。

正式 :androidApp:assembleDebug SUCCESS27s，日志 build/androidApp/reflection-cache-integration.log；apkanalyzer 分别核查设备测试 APK 与正式 LSPrivilege-v2.0.12(1842)-arm64-v8a-debug.apk，实际 DEX 的 fallback 含 WeakHashMap、WeakReference 值、同步 cached/publish/clear 与锁外 compute 路径。此证据证明正式 APK 纳入补丁，不代表已执行 worker/物理真机或所有平台回收。运行中没有清 Kotlin 全局缓存、人工 enqueue 或引入会话关闭失效；API34+ 分支未改。非作者 optional_operation_code_review 对本批缓存、Gradle接线、KSP可空替换与真实Diagnose用例差异复核，无确认阻断；实现提交937995e6，仅纳入构建脚本本批接线hunk，保留其他工作树改动。此处关闭已定位API31缓存强根，不代表整体路线图或完整V6已完成。

**Resource 集合覆盖定点修复（2026-12-27）。** 沿既有字段子集投影合同，ResourceDataMapping 的 classifier 比较现在允许标准 List/Set 向 Collection/Iterable、Collection 向 Iterable 扩宽；其他 classifier 仍按原规则，元素字段、可空性、泛型数量与投影检查不变。不将所有集合归为同类，不加载任意插件Class来猜继承。实际捕获仍按源元素/请求元素类型逐项投影，Jackson构造请求侧集合，不直接cast来源集合。DiagnosePrivateGroup.rows恢复为List，原privateResourceValues先请求Set并断言NotCovered、reader尚未构造，再请求Iterable并返回实际元素。原resourceCallerReleasesPrivateGenericTypesAndMaterial用例继续覆盖读取后loader入队及材料删除。resource-collection-widening.log SUCCESS20s，API31 ARM64 AVD XML2026-12-27T06:59:20，1/0；本批未运行其他测试，不据此扩展到任意自定义集合继承或物理真机。非作者 optional_operation_code_review 定点复核无确认阻断；本批已按范围提交。

### 2. 唯一选择权威、打包与合同Class身份

<a id="unified-plugin-model"></a>

**2026-12-28统一模型修订：方向及设计更新已获用户同意，本轮仅设计，未授权生产实施。** 原位取代默认MF＋Feature＋Repository及独立code-space主线。以旧集中模型为职责基线，不恢复旧versionCode范围求解、Operation有限类型树、dispatcher、升级迁移或会话关闭失效；§7定义删除，§10定义顺序。

| 信息 | 输入与最终唯一权威 | 退出的重复描述 |
| --- | --- | --- |
| 发布、模块、目标及Host API | Gradle坐标／variant／AGP minSdk及SDK合同 → 每独立发布单元的plugin.conf | MF与code-space重复身份／平台 |
| Operation、扩展点、贡献、factory及类型事实 | 原注解／KSP同源事实 → 同一plugin.conf | Feature复制declarations及两份相等校验；不恢复手填注册表 |
| 精确依赖 | 各生产者Gradle ResolutionResult／已选工件 → 最终模块身份、variant、摘要及边 | 扫描带declarations的JAR，用sourceSha256猜依赖 |
| 代码根、共享API归属 | 实际编译／投影产物及DSL → 有序模块根和必要投影关系 | Bundle-ClassPath默认产品权威及code-space.json；不重复实际类清单 |
| 文件、Resource、native、i18n用途 | 原DSL及实际产物 → 同一模块的用途与引用 | content/native独立公开协议及Feature副本 |
| 实际类和ELF事实 | 最终DEX/JAR/native bytes，成熟工具读取 | 第二份手填事实；保留完整性核对 |
| 远程候选和下载事实 | 已签名catalog → 精确发布、URL、大小和归档摘要 | XML／Feature／ZIP Resource／LDAP关系转换 |
| 选择、配置、冻结及寿命 | 原Host记录及同次捕获图／材料 | 描述不覆盖live选择，不增实例／生命周期管理器 |

**发布边界。** 每个独立发布单元一个自动生成的plugin.conf；同release多模块用模块表。独立发布单元保留各自坐标、variant、不可变内容身份及描述；组合分发携带或引用它们，不复制完整内部声明。嵌入普通JAR仍是所属模块代码根。data-only可无代码，资源、所有ABI及未知用途原bytes保留。根描述可记录内部工件摘要，最终外层ZIP摘要由catalog／安装身份持有，禁止摘要自引用。

**唯一作者入口（2026-12-29用户批准补正，KMP/native责任按最新决定取代嵌套AGP方案）。** org.lsposed.lsprivilege.plugin-sdk继续为唯一SDK，实现在plugin-devel。作者身份输入以本设计“三层命名、数值版本与合同摘要”为准：authorPackage／groupPackage／id／versionCode，contractHash 自动生成；旧 group/id/version 与 Gradle Project 的同值绑定已被取代。标准 Maven publication、producer marker、plugin.conf 与分发路径沿原生成链接线，不从运输坐标反推新身份。平台目标、source sets、依赖及Android minSdk使用标准 `kotlin { android { ... } }` 配置，SDK不新增targets、工具链或嵌套android DSL，不默认强加普通AGP目标。默认namespace由身份推导，显式标准配置仍有效。Android优先，Desktop actual后补；JVM target不意味着支持所有桌面native平台。实际打包minSdk只读Android目标/variant，不保留SDK第二份覆盖。标准KMP的root/target发布保持其组件映射，插件身份不能覆盖各target的独立Maven坐标；打包描述通过实际组件、variant和producer marker关联，不猜文件名或后缀。作者仍使用正常dependencies、data/content和业务注解，不另写MF、Feature、Repository或运行图。

**native编译与产物边界（用户已批准实施）。** CMake、Cargo/Rust、预编译或其它工具由插件作者选择和维护；SDK不配置编译命令、ABI编译矩阵或工具链。已进入标准AAR的 `jni/<abi>/*.so` 原样接收；自行构建产物通过标准Gradle任务输出Provider和平台的jniLibs输入接入，任务依赖随Provider传递，不扫整个build目录、不要求手动预构建、不另建native清单。真实bundled插件在各自构建脚本中保留已有CMake编译语义并接入标准Android产物，不在SDK增加统一native编译器或平行实现。SDK只从最终打包文件提取路径、摘要、ELF架构、SONAME和NEEDED，结合标准目标配置合成唯一plugin.conf；读取ELF仍复用LLVM工具，取得工具不等于替作者编译。目标归属来自平台产物，ELF用于核对而非推断Android/Linux全部兼容性。运行时dlopen、外部未打包库及动态路径无法完整推导，不宣称覆盖，也不因此限制插件自由。精确模块归属及完整材料保留规则沿用原模型，默认main仅适用于原默认模块；显式子模块归属不得被自动收集吞掉。未知用途bytes保持原行为。高级代码根仍在同一DSL承接原顺序与根语义。

**内置插件Desktop提前接线（用户2026-12-29明确批准）。** 本次只提前SDK/JVM发行物、内置插件共享业务及实际本机native调用，不提前Desktop UI或Container进程后端。标准KMP `jvm()` 提供编译目标和JVM字节码版本，普通JAR直接接同一个原打包任务；Android分支才执行D8，不把AAR作为JVM或native输入前提。不增加targets/native工具链DSL。JVM最终工件仍只有同一plugin.conf，target记录平台jvm及实际minimumJava；每target的release.variant及编译/发行工件映射独立，不以Android编译JAR冒充Desktop发行物。原模块/共享API投影/精确图和native材料责任保持。标准Jar资源/Gradle任务输出可直接提供native库；Desktop采用JNA已有resource prefix标识平台目录，SDK记录实际路径及摘要，不从ELF架构猜全部OS兼容性，不新增ELF/Mach-O/PE解析器或系统库管理层。JVM装载由既有JvmModuleClassLoaderFactory及固定图执行器承接，材料owner复用现有保留实现，不能在runtime.close时强制使调用者普通对象和晚加载失效。

三个内置插件提供可加载的JVM代码：Diagnose/独立Provider共享可移植业务，Android专用Binder/进程诊断留Android source set；本机JNI通过作者CMake构建并纳入真实JAR。KernelSnitch复用已有Linux native代码与请求/结果合同，仅Linux执行；macOS/Windows两项公开Operation在native准备前返回既有Refused类型与明确unsupported-platform code，不用空native桩伪造成功。Linux编译入口不等于已验证内核查找效果，不修改原攻击算法与参数要求。桌面OS/CPU的native工件按作者实际构建平台交付，不把本机成功外推Windows/Linux。必要验证沿真实bundled JVM产物和既有JVM loader/Diagnose调用链，核单份描述、可加载声明、共享依赖、本机JNI及KernelSnitch非Linux拒绝；不建资格工程，不重跑无影响Android矩阵。

**native作者入口收缩（用户本轮“继续”批准推进）。** 作者向唯一lsprivilegePlugin提交产物，不负责SDK包内目录：`nativeLibrary(filesOrTaskProvider, target = KonanTarget.LINUX_X64, module = "main")`接收标准Gradle文件/任务Provider及Kotlin既有目标类型；`nativeLibrary(sharedLibrary, module = "main")`直接读取Kotlin/Native SharedLibrary的target和linkTaskProvider。后者显式选择已有binary，不自动把debug/release所有产物都打包。CMake/Cargo编译继续作者自有；标准Android jniLibs仍自动消费，无需重复登记。外部Android `.so`也可由同一入口按AndroidNative目标交付，SDK不要求作者另造AAR。SDK仅在原bundle任务增加带任务依赖的native文件输入，将选中平台产物合入最终entries并生成既有plugin.conf；不新增staging工程、native描述文件、运行时注册表或工具链管理。JVM编译JAR仍是原sourceArtifactSha256对应工件，额外native输入由最终bundle摘要和native摘要覆盖，不冒充编译JAR内容。内部路径继续兼容既有loader，作者不再拼JNA prefix；不同文件占用同一包内路径、缺产物、未知模块/相互矛盾归属在打包时明确失败。模块默认main，显式module沿已有module模型。标准目标和实际工件只声明/验证有证据的信息：Android保持ELF检查，Desktop不再用文件名伪造SONAME或用空数组表示已解析的NEEDED。本批迁移三个bundled的桌面产物交付，删除各脚本OS/架构→资源prefix映射与resources接入；Host native选择/固定图/材料寿命保持。只验证变更的真实产物及Diagnose native链，不添加编译器资格工程；Kotlin/Native薄适配接线不等于已验证所有目标工具链。

**Desktop提前项当前证据（2026-12-29，b30b7c9a）。** 三个真实bundled插件的JVM发行物已构建；原安装器/PluginManager/固定图/生成factory实际调用通过。`./gradlew :shared:jvmTest --tests '*DiagnoseDesktopRuntimeTest' --console=plain` 最终1/0/0/0，原始日志`/tmp/ghostlock-desktop-runtime-final.log`，核独立Provider→Extractor普通注入调用、具体类API投影、管理close/卸载后的首次JNI/JNA、两个捕获图各自native状态和KernelSnitch非LinuxRefused。本机macOS ARM64，JVM21；不是Windows/Linux运行结论。macOS的同名依赖由作者CMake改为@loader_path，避免@rpath复用另一捕获图的库。独立代码审查发现的多配置输出子目录已用CMake配置专用目录原位修正，真实Diagnose Ninja Multi-Config输出已核（`/tmp/ghostlock-desktop-multiconfig.log`）；最终distribution重打包通过，未重复业务测试。审查阻断0，gl-c84.10关闭；完整Desktop UI/Container和Linux内核效果仍不由此关闭。

native作者入口补正已提交`2e506411`：原打包任务直接消费带依赖的native文件输入，三个bundled删掉平台prefix/resources接线，Desktop不再生成伪SONAME/NEEDED；未修改Host加载与材料owner。三个JVM发行物通过，原DiagnoseDesktopRuntimeTest保持原断言，2026-12-29 04:08:20为1/0/0/0（`/tmp/ghostlock-native-input-runtime.log`）；最后缺失输入检查只编译SDK验证（`/tmp/ghostlock-native-input-sdk-final.log`），未重复业务测试。独立代码审查6文件阻断0；SharedLibrary薄适配编译成立，不等于已运行所有Kotlin/Native目标或自动生成JNI桥。

**工具和中间物。** 保留Gradle解析／发布／Jar/Zip、标准KMP/AGP产物、D8、KSP／必要编译适配与ASM、llvm-readelf、Typesafe Config／现有JSON、JDK ZIP。KSP和native分析可生成构建中间片段，最终描述合成一次，Host不再读两份比较。bnd class内部名读取由现有ASM接替，不自研完整语法／字节码／ELF解析器。编译JVM工件与最终Android工件由同一组件的明确variant/工件映射关联，GAV或文件名不能替代实际内容身份；Maven编译元数据保留，手机不执行Gradle。

**精确图和类型保持。** 每生产者导出自己的解析结果；禁止组合阶段用全局runtimeClasspath把私有v1/v2调解成一版。Host在同次捕获eligible精确单元中核图、应用caller/domain、SINGLE及完整贡献集合规则。构建图不替代业务绑定。可选Operation缺失不影响其他功能，损坏实现不伪装缺失；class/object/函数、完整本地Kotlin签名及现有构造能力保持，不扩自动DI。

同ID同shape不等于同Class或同业务语义。共享API投影、唯一实际Class来源、递归签名闭包与isAssignableFrom仍由现有投影／固定图承担；必要事实并入统一模块描述，不能借删除code-space删掉投影算法，不能强制作者拆接口或同名合并私有类。动态访问需要的完整材料、caller持有普通对象、GC可达性、晚class/resource/native、Container冻结服务、原返回／异常／取消合同不变。缺失／冲突／必需事实不可解释时具名失败，不回读live或取第一候选。

**身份与存储。** 本段原 OSGi／variant／精确归档及同坐标不同内容的身份表述已被上文“三层命名、数值版本与合同摘要”取代：运行插件采用五项完整身份，模块再加声明 id，材料差异只沿原替换与冻结链处理。稳定插件／模块family仍用于同域Settings／Storage跨版本共享，版本／摘要不重入data路径，Resource规则不变。描述变更不授权数据清空；在原持久管理记录适配身份，不建立双运行时。

历史Feature发布、具体类及冻结资格保留原范围，不算统一描述通过。只用原真实bundled、Diagnose、外部SDK与Host／worker入口完成补正，不新建安装器、loader或资格工程。

### 3. runtime owner与冻结

持久domain保留精确入口安装及Host domain标识；候选同时满足全局和domain启用，按caller/domain/contract绑定。准备冻结后，更新/禁用/逻辑撤出只影响新准备。domain、执行会话、加载图及物理进程是不同概念；同一图可含同bundle的多个caller及私有实现版本，不为绕过类型问题拆caller bundle。执行会话组织工作而非普通对象寿命上限。管理页只读目录，无需启动插件或Koin。固定图按实际引用保留，不先引入图池或永久domain容器。Host静态状态与native全局状态不会因loader分离自动隔离。

**步骤4精确Feature管理状态的历史实施切口（目标身份改由§2统一模型承接，管理语义保持）。** 精确安装Feature以归档内容摘要与标准Feature ID组成身份，保留ID的version/type/classifier；同归档多Feature、同ID不同内容分别记录，不转换旧versionCode。沿用PluginManager、PluginSelectionStore、存储事务锁与atomicWrite，在保留文件`selections/feature-state.json`保存schemaVersion 1的显式启用集合E与逻辑撤出集合W，满足E与W不相交，旧selection枚举识别该保留文件而不另建通用store。安装不自动改该集合；启用核验精确已安装且未撤出的Feature，禁用允许移除已缺失安装的残留key。管理快照区分Missing、Valid与Corrupt：Missing表示尚无显式启用，Corrupt不冒称全部禁用且普通修改不得静默覆盖。原子替换后父目录force失败仍沿用已有错误语义，调用者须重读，不承诺必然回滚。此批仅提供后续候选的管理输入，不启动SCR、不等同Ready、不改变已交付普通对象；domain绑定、冻结、卸载工件保留及显式损坏修复仍由对应后继接通。

**真实bundled产物接线。** Diagnose及独立plan-provider使用现有标准producer；APK assets staging消费真实bundled项目正常发行物，标准Host启动入口从该实际来源进入同一Manager/store，测试不得另装虚构插件替代该入口。启动导入复用原stager、完整readContent及原子发布，但不调用显式重装的W恢复步骤：同一事务先读有效E/W，验证实际归档SHA及完整非空Feature全集，全集都在W时具名SkippedWithdrawn并只清自己的staging，不重发已回收的同SHA内容；已存在同SHA先验证，跳过不兼作删除。部分Feature在W可发布整份缺失归档但E/W保持，全集含data-only及无业务publication成员；损坏不当空集合。refresh仍只读，实际调用通过既有显式enable/domain，不将旧plugin selection reconcile猜作新Feature默认启用政策。不另建source/catalog/状态库。本段承接用户真实Diagnose要求和既定启动扫描非显式重装规则。

**步骤4更新与请求卸载。** 同一PluginSelectionStore承接FeatureManagementState，不另建store；未投产的enabled-only模型/文件直接替换，不新增旧格式迁移层。requestFeatureUninstall(f)一次提交E去除f、W加入f，已撤出项幂等返回PendingReclamation，不删除bytes。显式重装清除此次恢复的精确Feature撤出记录，不自动启用；扫描、启动协调或发现内容不等于显式重装。replace(from,to)须显式同group/artifact/type/classifier，from精确已安装且未撤出；from等于to时校验后无操作成功，已撤出from具名失败。先复用纯内容验证/安装路径，不能调用有清撤出副作用的重装入口；最终单一状态提交E去除from并仅在from原启用时加入to（保留to原有启用），W加入from并去除精确to，不改同归档其他Feature。caller/domain绑定不自动迁移。内容准备或最终提交前失败不改E/W，但可能留下已验证未启用内容；原子替换后force失败仍须重读，不承诺跨文件回滚。待回收是明确未完成状态，不把逻辑撤出称物理卸载；request本身仍只返回PendingReclamation，不自动删除材料。原安装目录与第5步私有运行副本分别拥有，以下显式回收仅处理前者；legacy路径绑定及本进程计数不能证明标准工件无人使用。

原安装材料的显式reclaim沿用同一Manager、FeatureManagementState及store事务锁，不新增通用lease或来源历史store。只有该归档的全部真实Feature（包括无bundle或无业务publication的data-only Feature）均在W且均不在E，才可退役整个`distributions/<archiveSha256>`；不得只枚举当前可解释的业务声明、caller或有代码的Feature来判全集。同ZIP仍有未撤出Feature则保留整份原安装；损坏E/W、无效内容、不能确认完整Feature成员或读取失败须具名诊断，不把它们当空集合可删。reclaim不清W、不改domain/caller记录或绑定、不启用新内容；撤出但尚未回收与已退出库存应在管理结果中如实区分。

在同一store锁内重读状态与精确归档，核实际SHA/长度、完整标准Feature成员及其内容，再将整个published目录同文件系统原子move到唯一`pending-delete`真实目录；创建/认领失败不授予删除已有非本次目录的权限。Manager与存储的原安装内容读取、完整准备复制继续使用此锁，不能取到Path后提前解锁再复制：复制先获锁则移出等待其完成；移出先完成，则旧capture在取得材料时具名报缺源失败，不重选或恢复实时候选。capture本身无pin，不冒称已取得材料。移出后清理只拥有该次实际pending路径，失败保留该路径和进度并在重开后重试，不按SHA重新推导published路径；即使同SHA已重新安装，也不能删到新安装。待删目录是被移交的原材料，不复制成rollback副本，也不作为第二安装目录；库存不读取它，递归删除不能在published内造成半份有效安装。

完整旧安装退出published namespace后，显式同SHA重装建立新的安装记录，按此次真实来源与时间写origin，即使旧pending材料仍等待删除；不从pending材料复用历史origin。原完整安装仍在published时仍按现有幂等语义处理，origin Missing/Corrupt保留原诊断，不能伪造来源或时间，也不覆盖成新的有效来源。安装/重装仍按原精确恢复规则处理W且不自动启用，reclaim自身不修改这些选择。

第5步已取得并核验的私有archive/bundle副本、原Feature bytes、loader访问图及材料token不再依赖原安装路径，其清理owner保持独立；原安装回收不关闭这些owner，不使已交付普通对象失效。IR反射缓存、图不可达与私有副本最终回收、worker/native/实际物理工作终结仍各自保留具名判据，不能由原目录移出或删除推导通过。本细化对应INSTALL-RECLAIM-PARTIAL-01：完整Feature全集核验、不将损坏状态/内容当空集合可删、W/domain保全及逐实际pending路径重试须同时满足；不是以局部回收关闭整个步骤4/5。

执行准备：读取已验证Feature/工件 → 应用显式选择/允许默认政策 → 固定平台工件并取得保留 → 生成/核验精确依赖与类型来源图 → 创建并统一发布Android loader图 → 精确加载生成定义元数据 → 业务选择/完整集合与Class核验 → caller侧factory定义及Context → 材料transfer → 普通对象交付。缺失或歧义在业务入口前具名失败，不发布半Ready。根与provider的业务绑定身份分别持久化；配置生成只翻译业务边，不复制通用依赖求解。

**步骤5首批只捕获标准管理准备输入。** 标准安装、E/W与Repository已具备可消费输入，但旧PluginActivationStore的domain仍是PluginPackageIdentity，旧SDK PluginIdentity也仍要求Long versionCode。不得把任意Feature版本伪成整数或从旧启动包虚构Feature；先沿现有Manager/ActivationStore补标准准备输入，再接固定工件/provider准备，进入真实Context创建时收口标准ID及其直接消费者的必要编译闭包。公共身份切换不机械等待步骤6，也不以本批管理输入宣称typed scan或运行冻结完成；不新增公开Legacy/Feature双身份体系。

复用PluginManager原事务锁、PluginActivationStore及atomicWrite，在`plugin-activations/standard/`保留子目录存储StandardDomainRecord；旧记录枚举识别该目录，不将其解成旧Attack activation。记录仅含hostDomainId、executionDomain、精确visibleFeatures、可选caller与callerConfiguration，外层保留原生递增revision和expectedRevision比较。caller引用精确installation、bundle ID/摘要、声明kind/ID及componentName，实际type和完整声明来自唯一匹配的现有目录，不另复制业务schema。写入核结构、精确安装及已选caller publication，允许配置尚未全局启用的Feature；domain可无caller，不增加必须Operation root的全局要求。Missing/Valid/Corrupt具名诊断，普通修改不覆盖损坏记录。

内部入口为putStandardDomain、standardDomain与captureStandardPreparation。捕获在同一事务读取domain/revision、E/W及已验证安装/目录，计算visibleFeatures与实际安装及E的交集，再排除W。StandardPreparationInput保留独立的domain/配置副本、请求集合与有效集合/排除原因、精确Feature ID及归档摘要/长度、原Feature JSON身份与受控原字节副本、bundle ID/摘要/长度/路径事实、既有目录诊断及匹配后的caller声明。不得把可变Resource attributes直接作为不可变快照。domain缺失、revision冲突、domain或E/W损坏、CallerNotSelected、caller不在有效集合、caller publication不唯一或不可解释时具名拒绝，不改状态、不换默认caller；无关Feature的排除/目录诊断保留，不伪成空声明也不要求它们全部Ready。管理变化不能改已返回输入。

该输入只固定管理事实，不取得runtime使用保留，也不保证路径永远可读。后续标准runtime准备器只消费该输入，先取得真实工件保留再交materializer；同一固定候选内读取无状态provider.dependencies、核Class/精确路由并补齐路由，不回读live E/W重选。普通scan只需domain允许集合与caller入口，Operation/EP override可为空：唯一候选默认、MULTIPLE完整集合、SINGLE歧义报告，provider使用自身配置，不分析body或逐边手填。当前静态投影不含constructor依赖，不以移动测试硬编码代替通用接线。原PluginDistributionStorageTest管理用例覆盖捕获A后修改E/W或domain得B、A内容不变、revision冲突保全；不提前扩runtime/GC/设备矩阵。实际资源保留、provider准备、真实Context与typed调用仍是后续具名交付。

冻结记录包含精确Feature与工件摘要、实际使用的bundle identities、业务选择、配置值、Resource/Artifact revision及物理执行输入。精确加载图是本次产物与选择的派生冻结结果，不能和实时管理输入并行充当选择权威。worker只消费该记录及交付工件；不能回读实时目录再选。管理更新/禁用/卸载改变新会话可选集合；已有图不更换代码节点或配置。冻结集合的所有可能晚加载资源/native在仍有业务实例引用或实际工作使用期间保留，不仅统计已打开文件。尚未取得的必需依赖创建失败时具名失败，不按ranking替换已选实现；已交付的普通对象不因工厂服务的管理变化自动失效。管理刷新不代表旧业务状态恢复，也不能销毁调用者仍持有的图。

### 4. 开发者接口必要性与进一步简化

完整作者用法见[文本检查插件纵切](examples/plugin-authoring.md)：明确区分已有API、候选语法、生成职责、Host责任及尚未闭合的发布/UI部分。v1 Flow/BackendSpec已废弃，不恢复；本文语言签名处的Flow仅指kotlinx.coroutines库类型，不是产品编排模型，示例不依赖它。

<a id="contribution-authoring"></a>

**最新重评结论：保留业务概念与最简默认作者接口，普通业务实例归调用者持有。** Operation、extension point和contribution不合并成无差别Component。Operation表示供caller直接调用的能力，ExtensionPoint表示供其他插件参与的合同，Contribution把具体实现提供给扩展点合同；Operation直接标记业务实现，不强制拆接口，也不额外加Contribution。普通接口用于内部组织时不因类实现它而自动成为服务。

~~~kotlin
@Operation(id = "diagnose.run.v1", domains = [ExecutionDomain.APP_UID])
class DiagnoseOperation(private val context: PluginContext) {
    suspend fun run(request: DiagnoseRequest): OperationOutcome<DiagnoseReport> = TODO("business result")
}

val operation = context.operations.resolve<DiagnoseOperation>()
val outcome = operation.run(request)
val physicalResult = container.execute { ordinaryFunction(input) }
~~~

**显式发布。** Operation以已标记的具体实现类型发布；Contribution从已声明扩展点中选择发布合同，业务声明元数据必须明确列出该选择；默认定义入口直接给caller侧factory，不把构造描述伪称业务实例。未标Operation或ExtensionPoint的helper接口不会因为被实现而加入列表，包括继承链上附带的内部接口。实现多个已标合同但发布意图不明确时需明确point/合同选择，不能把“所有直接接口”当默认答案；这不是限制类只能实现一个接口。普通Contribution的ID可默认实现FQCN，需跨重命名稳定身份才显式指定；实际精确身份仍包含工件/revision/配置。

该规则是业务发布规则，不是恶意插件隔离。可信插件可以正常使用第三方库及反射，未声明helper不自动进入Operation/扩展目录；默认作者不补Component或手写XML。

<a id="contribution-discovery"></a>

**聚合与注入。** 具名ExtensionPointName及extensions(point)继续明确用途；唯一合同的Contribution不重复point，多个同类型用途必须显式选择。固定Operation/Host能力或集合构造由生成factory按已选工厂与业务声明执行，集合基数来自业务点与consumer需求。原PluginContext查询始终可用，不强迫作者为省生成器而改写全部构造器。无法唯一映射的服务或任意String/Int不按类型猜注入；具名业务配置仍归现有入口。

KSP只读取符号并输出发布/构造事实，不自行创建、缓存或关闭普通组件。生成代码执行具体构造和注入，有限执行器只查找精确factory；Host提供caller/domain精确选择与context事实，调用者接收并持有实例。实际交付路径必须核验，不能另写通用实例容器或用weak/cleaner包装掩盖工厂闭包等反向强引用。需要的Kotlin构造形态适配应以实际字节码与Kotlin语义为据，不把当前处理器只支持无参/context的实现范围升格成需求。

历史DS资格9ecac523只保留原范围，不证明本链Android执行、精确Context或完整集合；新链须从固定目录逐项认领全部已选贡献，任何成员缺失或构造失败不得静默跳过。

**普通Operation对象所有权（用户已裁定）。** `resolve<T>()`返回供调用者持有的普通业务对象；框架只负责必要代理、依赖注入和实例化，不作为其默认生命周期owner。已有对象不会因管理禁用、卸载、更新或一次执行结束而被强行失效；仍持有它的调用者继续使用原配置和依赖。只有整个对象图不再被任何强引用可达后才满足GC条件，不承诺立即回收；正在执行的协程、其它调用者和显式共享实例仍属于实际引用。调用者的缓存是正常持有，不是必须拦截的错误路径。

**框架持有边界。** 目录、选择记录及工厂描述可由框架保留，不能借此默认长期强持有已交付的普通业务实例。注入完成后，实例及其依赖图由调用者的引用关系维持；不同caller的配置仍在创建/注入时固定，不在调用时改绑身份。不预设每次resolve都新建，也不预设全局singleton；共享只按具名业务声明，且不得形成无人使用却由框架永久保活的默认缓存。现有SCR实例使用计数、注册表、线程及context的反向引用须查实际来源；不能把ServiceObjects/unget或ComponentInstance.dispose直接宣称为caller-GC。

**默认直接链。** 真实bundled产物→同次capture/受控副本→生成核验精确图→完整目录与shape/选择→实际Class来源及可赋值性→精确definitionProvider→精确factory索引与各provider Context→材料删除权transfer→调用者持有对象→普通resolve/extensions。生成入口只承接构造事实，不是第二DI容器；factory查找不按全局类型覆盖替代完整具名集合。删除默认DS XML、extender、ServiceTracker/ServiceReference借还、component.id关联及SCR/CM staging。高级DS也不进入本目标必需通道；其历史资格与旧输入保留沿革，不宣称新固定图运行平台承接DS生命周期。


**构造选型：直接生成factory，本差异已获批准。** 仅替换已批准固定图内的构造执行桥，不重开加载架构。主树及更近的`unify-sdk-entry`树均显示CallerDefinitionGraph只注册`factory<Any>(StringQualifier(exactKey))`，CallerDefinition.create为`Scope.() -> Any`；DefinitionProviderRenderer已生成普通constructor、object/显式factory调用，Context直接取input.pluginContext，普通依赖与贡献列表按Host提供的精确key查找。检查默认SDK/Host桥与真实bundled未发现Koin module、single/scoped、自动扫描内部DI、Lazy注入或循环解开消费者；这是检查范围结论，不代表可信插件不得自用Koin。普通内部helper可由构造器/factory正常创建，不因换桥强制发布或新增注解。

| 同一构造需求 | 保留Koin私有factory | 直接生成factory（推荐） |
| --- | --- | --- |
| 已选依赖及贡献列表 | exactKey转StringQualifier，Scope.get递归执行已有生成表达式 | 不可变exactKey→生成factory索引，查找并执行同样表达式；构造体不改作者语义 |
| Context与配置 | 定义捕获provider固定输入 | 同样捕获该provider输入；不能继承根caller或读live管理状态 |
| 重复/缺失key | 现预检重复、allowOverride(false)、Koin缺定义异常 | 保留重复预检，缺key报具名错误，不覆盖、不回退；新增精确索引校验 |
| 递归/并发/失败 | 框架执行递归与错误传播，Host仍核选择及资源owner | 新增每次顶层create独立的构造路径状态、循环路径诊断及finally清栈；并发请求互不共用可变构造栈 |
| 普通实例复用 | 当前全factory，不提供single/scoped业务缓存 | 同样每次请求执行factory，无缓存/并发去重；同key重复构造含义保持，object/显式factory可按原业务语义返回共享对象 |
| 耦合与测试 | 保留容器/DSL注册、Scope和qualifier ABI、平台导出、Any桥及库版本兼容资格 | 删除这些耦合；增加查找、循环、并发隔离和失败重试断言，保留构造/Context/完整列表的真实Diagnose调用 |

保留Koin可省小型递归执行逻辑，但目前通用DI能力没有具名默认消费者，精确选择和构造表达式早已由Host/生成器完成；推荐直接执行这些事实而不维护Scope/qualifier桥。新增的是有限factory执行责任，不能扩成通用DI框架、自动扫描/类型猜选、任意scope或循环代理。净减量未实现未测量，不报行数或维护百分比。KSP、Host绑定/SINGLE、Class身份、固定图、材料owner两方案共同保留，不算移除Koin收益。

**执行与失败。** A→Bv2→C沿同次冻结的精确key执行，生成体取得其参数后正常调用原构造器或factory；ALL按已选有序key逐项创建，任一必需成员失败不跳过或缩短。递归重新进入当前构造路径同key时报告包含publication路径的ConstructionCycle；不承诺自动解开循环，动态查询在构造返回后才发生时按正常新请求执行，不能误判为全图永久循环。构造路径由当前同步创建调用区间拥有，生成依赖lookup和构造器/factory经PluginContext.operations.resolve/extensions同步重入同图时均传播当前路径，不能在每次graph.get入口清空路径。独立并发顶层创建有不同路径；返回/抛错后当前区间退出，路径不得长期捕获进Context、业务对象或后续普通调用。具体传播工具留给实现，不预建通用DI；并发顶层请求分别创建，合法业务singleton仍由object/factory自身定义。未交付根对象不缓存失败，finally清路径后可再次请求，不共享失败状态；生成构造返回只证明同步构造完成，不证明业务Ready。C先取得FD/native或启动工作、B随后失败，仍由真实资源/任务owner收尾，不扫描任意AutoCloseable、不假定回滚副作用，也不自动换provider。

**引用与切换。** caller侧定义索引和创建闭包可持该图固定Context及loader/token，不能捕获已创建结果或进入应用级永久map。产物由普通引用持有，准备关闭/图执行器局部清理不使旧对象失效；没有Koin close也不代表材料已可删。Class、Context、闭包与材料可达性及实际工作终结仍沿原合同分别核验。直接桥作为现有CallerDefinitionGraph唯一内部实现的替换，CallerDefinition.create以项目最小精确查找入口替代Koin Scope，生成的get改同一lookup；迁走实际生成消费者和函数形态入口后同步删除旧注册、Scope/qualifier及仅服务这条桥的依赖/导出，不保留双执行器/新作者注册表。默认参数IR/特殊factory适配与作者体验不变。

**适用验证。** 不新增资格工程或全矩阵：真实Diagnose及独立贡献继续检验Context、嵌套依赖、完整列表和普通调用；已有所属逻辑测试补少量重复/缺key、A→B→A及经Context同步重入循环、并发两次创建及失败后可重试的行为断言。显式object身份及无框架产物缓存分别观察。尚未运行新桥，不以Koin历史资格或Map demo宣称通过；若发现实际single/scope/lazy消费者，先核其真实合同及最小实现成本再重评，不从库功能反推需求。

**可删与必留。** 删除为普通方法关闭拦截而增加的OperationCallGate/Carrier、OperationAdmission、生成子类、all-open、Byte Buddy Advice/rebase、suspend恢复重写、构造前gate注入和CM gate target；未合入的同类适配停止整合。声明扫描、明确发布选择、必要实例化/注入适配及特殊factory能力保留；不恢复旧统一holder、第二实例容器或method-key/OperationValue dispatcher。`resolve<T>().method()`保持原样，不改成`call { ... }`，也不要求作者加open、接口或关闭包装。删除前确认该代码仅承担已撤销职责，不能删除Container、线程、进程或native资源的真实owner。

**object/factory能力保留。** 作者显式声明的object、companion或已有factory仍可使用；构造适配取得该对象并交给调用者，不把返回的业务实例再次注册为DS服务。默认工厂不是DS服务。作者显式共享singleton的身份按其声明保留，不因框架看到AutoCloseable就关闭借来的对象，也不把所有普通class提升为singleton。顶层函数维持普通静态调用/必要语言入口，不引入通用method-key分发。工厂的创建/注入接线与对象身份需实际资格，不能把生成入口加载或高级DS注册当作caller-owned实例交付成功。

**默认参数factory的精确调用（此前实现，已批准由下述IR方案替代）。** 不同重载的声明身份必须对应其实际调用；例如`make()`与`make(options: Options = Options())`不能在省略参数后都生成无类型约束的`make()`。对于含可选参数的factory，生成完整参数类型约束的真实Kotlin callable reference，在创建闭包内通过公开`KFunction.callBy`提供已注入参数并省略可选项，让原编译实现执行默认表达式。不使用实验性lambda反射、不复制源码默认表达式、不手写`$default`掩码ABI。普通无默认参数factory继续直接调用。bound object/companion引用也在实际create内首次建立，不提前初始化业务对象；参数map、Context及产物不存入DS provider或全局缓存。[Kotlin callBy](https://kotlinlang.org/api/latest/jvm/stdlib/kotlin.reflect/-k-callable/call-by.html)。

该限定适配采用与当前Kotlin工具链一致的正式kotlin-reflect，需验证真实bnd/D8及Android调用。固定2.4.20源码的`CacheByClass`在无`ClassValue`时回退库级强`Class`缓存；Android的ClassValue从API34提供，因此API31–33会额外保留插件声明Class/ClassLoader。该事实不等于保存一次factory调用的Context或业务产物，但也不能把业务图GC证据当作模块可退役证明。此成本属于尚未完成的模块退役接线：步骤5必须核对反射元数据root与冻结工件/资源释放，必要时换有限构建期适配；不以缓存仍在为由永久占用工件lease、提高minSdk或宣称卸载完成。不得调用kotlin-reflect内部清缓存API作为隐含支持合同。[固定反射源码](https://repo.maven.apache.org/maven2/org/jetbrains/kotlin/kotlin-reflect/2.4.20/kotlin-reflect-2.4.20-sources.jar)、[Android ClassValue](https://developer.android.com/reference/java/lang/ClassValue)。

**已批准替换：有限IR默认factory适配。** 以限定于框架生成default factory wrapper的Kotlin IR适配替换上述callBy入口，消除这条框架入口引入的Host全局反射Class缓存。完整typed callable reference仍由编译器选定精确symbol，适配生成省略默认实参的精确IR调用；默认参数bridge、mask和原默认表达式执行由Kotlin lowering负责。不手写`$default`规则、不复制默认表达式，不采用ASM备选；普通无默认参数factory路径不扩改。作者不增加annotation、不填写默认值，原重载身份、注入实参求值次数及顺序、object/companion在实际create时才初始化的语义保持。异常保留原业务异常及其cause供现有创建层报告，不承诺复制callBy特有的反射包装层；直接调用与反射调用的包装差异属于本次生产替换提案的明确变化。

有限IR候选已通过`CallerFactoryInjectionQualificationTest`正常SDK→bnd→DEX/发行物及JVM组件创建资格，并通过原Android scan两例的API31 ART默认factory调用及停止框架后资源/业务访问资格。当前实证覆盖零参/全默认重载、混合注入与默认实参、顶层factory、带默认参数的object/companion、原有静态factory路径、初始化/default/body顺序及默认表达式异常原对象与cause；最终生成入口没有callBy或未转换marker调用。继承default、value-class/mangled及其他未覆盖形态仍未资格，不据此预设作者签名禁令；factory body异常与更广泛异常形态也不由默认表达式异常结果代证。证据及调试失败沿革归原Beads记录，本段不覆盖或改判先前失败。移除该框架入口不等于第三方任意反射缓存消失，更不等于完整loader/材料GC退役已证明。

SDK在一处Gradle集成，所有使用该SDK构建插件的工程都会加载匹配工具链的编译器插件，即使仅默认factory wrapper被转换。当前资格固定Kotlin 2.4.20；编译器插件/IR API并非跨版本稳定ABI，版本配套、编译顺序、增量构建及发布/D8兼容维护由项目承担，升级不能直接沿用本次证据。本提案不扩为任意lambda或Container路线；未覆盖形态或后继资格失败回本段设计处理，不静默reflect fallback、不新增签名禁令。替换差异已完成独立审查，用户现已明确批准生产整合；由现有`org.lsposed.lsprivilege.plugin-sdk`自动接入，不要求作者另行配置编译器插件。批准不等于生产整合或完整GC资格已完成；接续验证使用真实Diagnose工厂及调用链，不恢复已删除的scan工程。

**Operation调用与冻结保留。** `@Operation class ScanOperations`以及`resolve<ScanOperations>().scan(...)`继续是默认接口，方法签名按普通Kotlin能力表达。普通调用没有额外逐方法准入/在途计数；final、继承、inline和suspend不再因关闭拦截而需要专门变换。此前桥资格仅保留历史证据，不再作为当前交付门，也不能以旧测试要求恢复该机制。对象仍可调用时，所依赖的冻结代码、配置、资源和可能晚加载native输入必须保留；管理变化只改变后续选择，不能提前破坏现有对象。对象/ClassLoader的引用、模块注册及工件保留的具体承接仍须实证，单看一个WeakReference或一次System.gc()不能证明整个图可回收。

GC不等于确定的进程/线程/native终结。Container与显式后台工作的取消、等待和物理退出仍由各自owner管理；需要明确释放的外部资源使用其既有资源合同，不向所有普通业务对象强加close、调用块或统一代理。普通扩展/Contribution实例同样归实际调用者持有；基础服务的实际owner不能冒充caller-owned业务对象。

resolve仍按当前caller/domain已冻结的binding返回对象；provider内部使用自己的PluginContext身份，不继承外部caller或用thread-local改绑同一对象。构造时固定各自配置；动态resolve使用图中已固定的业务路由或诊断，不从body猜依赖、不读live目录，不补建另一套DI或自动换provider。实际调用未就绪目标按该业务合同具名失败。

**扩展点查询与聚合。** ExtensionArea保留为面向开发者的门面，删除其内部反射构造与实例缓存职责。extensions(point)取得本caller/domain完整的固定服务集合并返回普通List<T>，返回集合及成员由调用者持有，caller不用手工get/unget；框架的注册/缓存不能成为业务实例的默认永久root。MULTIPLE保留全部适用项；SINGLE由Host先从业务声明目录检查有效候选：无显式选择且多候选时报歧义，有选择则核验精确贡献，缺失/禁用/不兼容时报绑定失效，必需项无候选时报缺失。不得按DS ranking、加载顺序或可强转的其它服务回退；同shape贡献仍分别计数。Host完成选择后核验实际工厂/声明/配置/revision和结果Class；不能先按Class可赋值性过滤候选，再宣称SINGLE唯一。扩展对象继续普通对象/Compose寿命，不给每个EP对象强加Operation代理；List<T>会取得实例，不把旧接口伪称“只查元数据”。管理目录另读静态声明而不构造对象，按需先显示再使用只在真实管理consumer提供，不强迫所有插件改用条目句柄。

**静态目录与身份。** Operation/EP/Contribution声明是源码权威，构建生成声明与构造/类型来源投影；作者不手填同一注册信息。精确身份包括工件内容、publication及配置，不能靠贡献显示名区分多版本。目录不冒称可运行实例，未知与缺失诊断保留。

**静态目录的当前实施切口。** 在上述已批准Feature方向内，每个编译bundle输出一份`META-INF/lsprivilege/declarations.json`：`schemaVersion: 1`与`declarations`数组。KSP用成熟JSON tree API写出已计算的不可变符号事实，目录与定义共用合同/发布/shape事实；不读取生成XML反推业务，不引SDK的Koin/JNA到构建工具，也不新增共享model模块。独立本地ExtensionPoint、接口Operation同样收集，零贡献点仍可见；外部合同只作引用。跨轮按源声明身份收集，finish聚合一次并使用aggregating依赖，错误不输出半份，增量删除以真实重建验证。

v1记录的`kind`区分operation、extension-point、contribution；保留id、type、displayNameKey、domains、cardinality及必要contract引用。`shape`保留format/status/value/gaps，未知精确shape仍UNAVAILABLE；`publication`仅对真实发布项记录sourceKind/source、declaredProductType、definitionProvider、publicationId（复用现componentName稳定值，删除DS专属componentResource），纯合同为null，factory不伪称已知实际concrete Class。函数合同聚合保留各callable的name/signature/displayNameKey/domains，signature只是静态声明描述，不是新dispatcher句柄；不把方法domains取union变成合同权限。现有注解的有效默认/覆盖语义沿用，不另创权限政策。

Feature task从实际最终DEX bundle读取完整投影tree，使用已解析的标准FeatureBundle ID包装，不从文件名猜归属；扩展为`lsprivilege.declarations`、JSON、OPTIONAL，其外层`schemaVersion: 1`与`bundles`数组每项为`id`及`projection`（缺失为null）。构建端使用已有Jackson搬运tree和FeatureService标准codec，不复制Host业务验证器。shared拥有业务schema解码与目录诊断。Manager目录按Feature/bundle关联已验证内容身份，返回Available、MissingProjection、UnsupportedVersion或MalformedProjection；未知/缺失不是已确认的零声明，也不是可运行对象。对可解释的v1，Feature副本必须与实际已验证bundle内投影按成熟JSON tree结构核对，或直接以bundle投影为声明权威；不符只归目录Malformed，不把正确bundle摘要当作另一份metadata一致的证明。此类目录状态不改既有标准安装失败语义，仍保留原Feature/Repository模型，不启动Class、SCR或provider，不承担后续选择/冻结。资格复用正常SDK产物、原storage主机用例与API31安装聚合单例，覆盖字段保真、零贡献点、外部合同归属、多bundle、删除重建及未知/不符状态。

**静态承载候选的实践取舍。** 曾比较直接使用标准`@Capability`/`@Attribute`→bnd `Provide-Capability`→Repository来省去声明JSON与Feature聚合。固定bnd 7.5.0的正常Bundle/D8/Index资格实际读回4条而非3条：首项同时含宏样文本原值和展开值。源码核对表明AnnotationHeaders首次header seed在后续getProperty再展开，与raw条目合并造成重复；空header初值虽可避开此第二轮，第一轮宏处理仍能改变合法自由文本中的builtin宏样内容，因此不能用此配置宣称任意字段保真。日志formatter对引号的展示不是字段丢失证据，未据此新增失败结论。该annotation-only候选撤回，不限制作者合法字符串、不删断言造PASS、不实施生产投影。

公开`ManifestPlugin.mainSet`结合成熟Attrs/Parameters可以另设最终header投影，但仍需项目新增钩子、输入与资格，现阶段不比既有FeatureService和小型业务schema更少维护。因此继续原已批准Feature具名扩展方案；标准Feature/Repository codec仍交成熟库，项目只维护业务字段及同一符号事实的投影。仅有Repository正确content hash也不证明其附加声明属性等于Bundle Manifest；已撤回候选的目录来源反例及失败实证归gl-luo.6，不将其称为生产目录或Android验证通过。后续若工具提供无需额外投影钩子的保真公开通路，再据新证据重访，不维护并行实现。

**冻结与完整集合。** 同次准备固定全部适用贡献及配置，核精确图和Class来源，factory创建后交付caller。B/C都被选中时，C尚未就绪或创建失败不能以B可用为由漏C；最终调用实际消费完整集合或收到具名失败。延迟失败不缩短集合，更新/禁用/撤出不改旧图，不自动换provider。

**生命周期与失败。** OPEN→CLOSING→CLOSED仅描述显式任务及其资源owner，不控制普通Operation/贡献的可调用性。任务结束后调用者仍持有对象，其代码/依赖及所有可能晚加载工件继续有效。模块/材料退役须同时尊重对象引用和实际工作；清理失败单独报告，不覆盖已交付业务结果。

**通用Container：用户最新明确的主入口。** Container不是Operation执行器；不得要求作者为了迁移执行位置创建ScanRun、Request/Report、OperationCalls、手写方法引用或Serializable标记。公开候选合同是：

~~~kotlin
interface Container {
    suspend fun <R> execute(block: suspend () -> R): R
}

val result = container.execute {
    val normalized = input.trim()       // 普通代码
    ordinaryLibraryMethod(normalized)   // 不要求Operation注解
}
~~~

这是编译支持的普通Kotlin lambda，不是只允许一条Operation调用的DSL。body可调用普通/泛型/suspend方法，使用局部变量、分支、循环和多次调用；以lambda最后表达式返回原R，包括Unit/nullable。非inline边界遵循Kotlin return规则，允许return@execute，不承诺跳回另一进程的调用栈。只有显式execute跨进程；body里resolve后的Operation调用仍是worker本地调用。实现目标也包括已存函数值/方法引用，不能只完成字面量就宣称“任意lambda”通过；未使用工具构建的第三方函数值是明确待资格项，不缩成永久仅Operation白名单。

**代码生成与代码交付。** KSP不能读取/修改函数体，不能完成捕获分析和body转换。限定的Kotlin backend IR编译插件是第8步待资格的候选：识别Container.execute，生成可寻址的远端入口、捕获布局、返回映射与内部类型化引用；作者不看这些类型。入口与源代码一起编译到各平台工件，内部ID限定在不可变工件身份内，不靠匿名类编号或全局类名猜代码。worker先装载冻结的同版本代码与依赖，再创建全新协程执行入口；不传输已运行中的Continuation/Job/线程栈。不用直接Java SerializedLambda，也不假定Android支持序列化编译后lambda对象；若选用IR，不fork Kotlin编译器，使用官方插件扩展，但编译器API版本维护仍由项目承担；反射、打包字节码处理与IR的最终选择仍按路线图第8步核验，不作为所有插件的既定构建前提。

字面量、局部保存函数值、参数传入函数值、方法引用及嵌套closure必须分别验证。生成协议可用于经工具编译的函数值；第三方JAR/运行时构造函数值若不能定位代码与捕获，须报告具体来源与缺口，不能本地回退冒充远端，也不能在验收中略过。直接序列化lambda的便捷性不构成采用它作为Android通用底座的证据。

**步骤8当前收口清单（2026-12-28；状态核对，不改变原合同或门槛）。** 以下优先于本节各历史增量中“仍未完成”的当时描述。已重新读取归档XML并对照当前执行入口；复用这些范围内的证据，不因推进下一项而重跑。

| 要求 | 当前证据及边界 |
| --- | --- |
| 原载体通用化、无Operation根、原R | PluginRunCoordinator→FrozenContainerInvocation→原AppUid/RunHost→prepareAndroidContainerExecution；plain-function、Host-only与ordinary-callables真机结果，未另建执行器 |
| 普通/suspend函数值、绑定方法、泛型/null、alias/cycle、捕获副本 | 普通/方法引用/独立provider/同图双版本等已有明确XML；当前Kotlin→D8形态已证，不能外推所有预编译产物 |
| 冻结Context/Settings/Storage/Resource | 当前合同固定域与稳定路径，同域新旧版本共享 Settings/Storage，不冻结其可变内容；Resource 删除后的原快照与 captured ref 保持。`author-services-first` 的共享域用例和 `author-independent` 的独立域图已在 API36 Debug 通过；压缩版对应变更见 `author-release-services-result` 两例通过 |
| 大图、Artifact/Exporter输入与返回内容 | large-graphs、frozen-payloads、runtime-artifacts、export-sources；内容返回后可跨worker退出晚打开；既有视图fixture相同bytes的限制仍保留 |
| 业务/基础设施/取消、源失败与中途死亡 | body-failure、result-failure-boundaries、cancelled-start、termination-cancellation-death、artifact-source-failures、artifact-terminal-cleanup、partial-upload-cancellation/death；每项仅证明其实际时点，不补造无限故障矩阵 |
| 混淆 | 原 release-host-types-services 的未变 Host-only／多版本证据复用；新共享路径及直接报告返回由 author-release-services-result 两例补证。这是带测试入口的 minified Host 与原 D8 插件，不冒称所有第三方混淆产物 |
| **已接通：来自独立准备图的捕获组合** | graphId贯穿原类型/KType、描述符与storage，服务自身保留来源；真实Diagnose两次同版本prepare的原Class、不同隔离域服务及仅SDK服务捕获均已验证，见下文独立准备图证据；代码8ce2c7a1；非作者定点审查无新增阻断 |
| **已补证：非SDK预编译函数值** | Commons Lang3 3.18.0 原始 JAR 的 FailableFunction.andThen/identity 在真实 Diagnose 私有依赖中经正常 D8 执行并返回，见下文；仅覆盖该上游 invokedynamic→D8 形态，不外推全部第三方或标准 JVM hidden lambda。其他 ABI/native 完整审计仍在原步骤11 |
| **旧载荷与已取消升级协议已退出** | `2e27e2f8` 删除 OperationOutcome/ExternalEffectState、ConfigurationDocument、Resource matcher/hooks、codec 重复 getter，以及 Host 升级迁移协议和专属测试。真实 Diagnose 直接返回报告；KernelSnitch 使用自己的 DTO。旧 AppUid/RunHost、Context、PhysicalRunCarrier、Attack/Provider、Data/Resource 的仍有效合同由原真实链承接；不再继续迁移已取消的账本、数据代切换或 hooks 测试。API/UI API 快照检查通过，未声称历史 JVM 全套通过 |
| **API31／37 平台门已补齐** | 用户批准的 arm64 AVD 上，以原 release Host／D8 插件执行所需15项场景：API31首次11通过，文件API兼容修复后仅重跑4项并通过；API37一次15通过。详见下节原始XML与范围；不替代步骤11硬件native门 |

**步骤8 API平台门与关闭（2026-12-28）。** 用户已批准 AVD 替代对应实体平台要求，独立环境差异审查阻断0。`GhostLock_Plugin_API31` 使用 android-31/google_apis/arm64-v8a，getprop为API31/Android12；`GhostLock_Plugin_API37` 使用android-37.2/google_apis/arm64-v8a，getprop为API37/Android17；两者qemu=1。均走 `:androidApp:connectedReleaseAndroidTest -PandroidTestBuildType=release`，以 `-Pandroid.injected.device.serial` 和 `ANDROID_SERIAL` 指定唯一AVD，使用现有 `DiagnoseContainerDeviceTest` 逐方法过滤，不新建工程或替代执行链。

本组覆盖：普通捕获图与原R、Host-only、suspend绑定方法、第三方预编译函数、独立编译/同FQN多版本、独立准备图/SDK服务、普通函数泛型/null及capture不回写、在途取消、worker死亡后重用、返回编码失败与副作用、业务异常精确类型及回退、同域共享路径/Resource快照、冻结payload返回后晚读取、运行时Artifact、超Binder大小对象图与Resource。具体方法名保留在以下原始JUnit XML；均含实际跨PID断言，普通nullable/alias/cycle/多态由原场景承接。

- API31首轮：`api31-avd-release-first/junit.xml`，2026-12-28T19:54:26，15项/4失败/0错误/0跳过，10.916s；4项均由Diagnose使用API31没有的Files.writeString/readString引起（其中两项表现为更早NoSuchMethodError改变预期异常）。原位改为UTF-8字节读写，CREATE/APPEND和原断言保持；仅重跑4项：`api31-avd-release-file-api/junit.xml`，19:56:23，4/0/0/0，2.703s。其余11项复用首轮成功结果。
- API37：`api37-avd-release/junit.xml`，2026-12-28T19:57:29，15/0/0/0，10.466s。以上XML根均为 `build/androidApp/outputs/container-qualification/`；命令日志分别为 `shared/build/diagnose-container-api31-avd-release.log`、`diagnose-container-api31-avd-file-api.log`、`diagnose-container-api37-avd-release.log`。修复后的两次Gradle退出0，首轮失败保留。
- 代码 `287e7373` 仅改Diagnose文件API；作者自检与非作者代码审查无阻断。该补证不改Host运行机制、native算法或测试判据，不重复已通过的API35/36用例。临时两个AVD已关闭，iCloud已恢复。

本节结合上表已有实际证据关闭步骤8 `gl-luo.5`，解除步骤9前置；不等于整个插件路线图、所有未来第三方函数形态、Desktop或后续native硬件门完成。此前“API31/37缺实体设备”“步骤8未关闭”的段落均为当时历史，不再构成当前阻塞。

**作者职责收缩后的压缩链收口（2026-12-28）。** 实现 `2e27e2f8` 后仅验证受影响的 `capturedServicesKeepSharedDomainAndResourceSnapshot` 与 `attackProfileChangesPreserveSessionAndRespectExecutionAdmission`，沿原 `:androidApp:connectedReleaseAndroidTest -PandroidTestBuildType=release` 和两个 class/method 过滤运行；无生产或测试源码修改。物理 Mondrian/API36，XML 2026-12-28T09:54:37，2/0/0/0，4.994s；原始结果 `build/androidApp/outputs/container-qualification/author-release-services-result/junit.xml`，日志 `shared/build/diagnose-author-release-services-result.log`，Gradle退出0。mapping核验 Host callable→o71、PluginSettingsOwner→vm4，未通过关闭混淆获得成功；受测Host包含既有测试入口，插件仍为原D8发行物。复用未受影响证据，不重跑Host-only、双版本或失败矩阵；iCloud已finally恢复。当前adb/getprop仍只有实体API35/36，API31/37原门保持未通过，步骤8不关闭、不越过步骤9的依赖。

本次同时删除已无消费者的旧OperationValue matcher：OperationRegistryImpl.kt基线已无Registry类，只剩internal operationValueMatches及递归helper，精确源码检索无外部调用；原ContainerGraphCodec承担普通对象图传递，不新增替代层。旧AttackRuntimeHostTest引用的是早已不存在的Registry类，此次没有把它当作matcher调用者，也没有删该旧测试或宣称其编译通过。代码提交c7f6c854删除62行残留及current inventory对应一行；inventory单权威file_action_rows计算确认不再生成该路径，未修改校验规则/批量重生成。仅运行:shared:compileAndroidMain，日志shared/build/diagnose-container-retired-value-checker-compile.log，SUCCESS2s；无设备重测，iCloud finally恢复。作者自检完成，非作者runtime_artifact_review（gpt-6-luna/xhigh，只读）删除审查无阻断。

**真实 Container 结果与 session close 失败（2026-12-28）。** 代码0c4efa60：DiagnoseSession以默认null异常和Int计数提供可控AutoCloseable.close；新增DiagnoseContainerDeviceTest.attackSessionCloseFailureKeepsDeliveredContainerResult。真实bundled安装/精确caller准备/Data/Provider→AttackRuntimeHost.execute→原AppUidPluginRunLauncher/Container得到Completed后，先核session report持有真实结果，再注入session close原异常，核PluginFailure为CLOSE、subject为session、cause仍是原异常；已交付outcome/report保持同一对象，重复handle.close不重复调用session。没有mock terminal或Host/Container生命周期改动。删除旧AttackRuntimeHostTest对应session close失败方法，其余组合/选择旧fixture继续待迁。

仅运行该新增device方法，Mondrian b4541958/API36，XML2026-12-28T06:07:06，1/0/0/0，用例4.570s，Gradle SUCCESS19s；原始XML/logcat在build/androidApp/outputs/container-qualification/attack-session-close-result，日志shared/build/diagnose-attack-close-result-inventory.log。首次新增测试误用不存在的scanInstalledDistributions，5s编译失败未进入设备，修正为原distributionInventory后成功；初次日志diagnose-attack-close-result.log保留。作者自检及非作者runtime_artifact_review定点复核无确定问题，审查未运行测试。没有重跑其他成功用例，iCloud在finally恢复；本批仅证明真实结果交付后的该清理异常边界，步骤8未关单。

**Attack/Provider open 失败与重试（2026-12-28）。** 真实Diagnose新增attackAndProviderOpenKeepOriginalFailuresAndAllowRetry：正常安装/准备后给实际AttackDefinition与独立ProviderDefinition设一次性原异常，核Host open/prepare传播同一异常，失败后重开Attack和再次prepare均成功，旧失败Provider未触发Resource选择，后续实际发布Resource。诊断控制为默认null、getAndSet(null)消费的AtomicReference，不修改Host open/rollback实现，不给普通对象增加close机制。删除旧AttackRuntimeHostTest的Attack/Provider open rollback两方法及仅其使用的withFixtureAttackHost/setFixtureFlag/findCloseFailure helper。旧poisonContextClose依赖移动temporaryRoot父目录并建立symlink，现行Context.close不再执行该临时目录删除；不恢复旧机制制造cleanup失败。仍有效的session close失败归因方法继续保留待迁，不宣称本例覆盖清理失败suppressed矩阵。

仅运行上述新增device方法，Mondrian b4541958/API36，XML2026-12-28T06:01:15，1/0/0/0，用例1.579s，Gradle SUCCESS19s；原始XML/logcat位于shared/build/outputs/android-runtime-qualification/host-open-failure-retry，日志shared/build/diagnose-host-open-failure-retry.log。没有重跑旧成功场景，同步在finally恢复。代码430b77c7，净减53行。作者自检完成；非作者runtime_artifact_review按真实definition控制、原异常传播、重试与helper消费者定点复核，未见确定问题，未另跑门禁。本批不关闭完整Host测试或步骤8。

**失效构造回滚断言清退（2026-12-28）。** 删除旧AttackRuntimeHostTest的Extension constructor rollback preserves primary and attributes context close与Operation constructor rollback preserves primary and attributes context close。两条测试要求普通contribution/Operation构造失败后由框架关闭Context并附加construct-context失败，与已批准的caller-owned/JVM可达性、材料转移后不得主动销毁可能逸出依赖的规则冲突；旧OperationRegistryImpl调用也已无实现。现行StandardBindingPlan.definitions接SDK CallerDefinitionGraph，原构造异常直接传播，finally只清同步构造路径，不引入产品实例缓存或构造失败自动close。SDK现有CallerDefinitionGraphTest保留失败后路径清空与重试等断言，源码未改，本批未重跑、不补报新PASS。

Attack open rollback、Provider open rollback及Attack close failure等显式Host owner的旧测试继续保留待迁；普通对象生命周期不抹除这些业务owner职责。本批没有生产代码或行为变更，不新增兼容registry/关闭代理或独立测试工程；仅核对删除差异、现行调用链及shared/SDK中旧construct-context/OperationRegistryImpl源码引用为零，不重复产品构建或真机用例，也未暂停同步。代码cfcc4f46，净删51行；作者自检与非作者runtime_artifact_review按现行owner边界定点复核，未见有效Host终结断言被误删，审查未运行门禁。步骤8及其余旧fixture仍未关单。

**Provider 资源提交期间关闭（2026-12-28）。** 新增DiagnoseCallerRuntimeDeviceTest.closingAttackWaitsForRealProviderEncodingAndPreventsLateCallback。直接取所选真实ProviderDefinition的ResourceType.codec，开启DiagnosePlanCodec默认关闭的一次性编码暂停；原Host createFromHost确实进入codec后再并发close，按原lifecycleLock确认handle已关闭且close尚未结束，再释放编码。准备以取消结束，旧session没有Resource选择回调，新的handle仍可正常prepare/发布。删除旧AttackRuntimeHostTest中closingAttackWaitsForProviderCommitAndPreventsLateSessionCallback及随之无消费者的三个import；不修改Host生命周期或Resource发布实现，也不把取消等同于底层绝对未写入。

仅运行该新增device方法：Mondrian b4541958/API36，XML2026-12-28T05:51:59，1/0/0/0，用例1.768s，Gradle SUCCESS20s；原始XML/logcat归shared/build/outputs/android-runtime-qualification/provider-commit-close，日志shared/build/diagnose-provider-commit-close.log。初次构建前cleanup被AGP生成的设备名目录23013RK75C - 16阻断，未启动Gradle；保全原日志/覆盖率并规范为mondrian-api36目录名后继续，不算产品测试失败或修复系统同步。同步在finally恢复；未重跑先前成功场景。代码544668f7。非作者runtime_artifact_review发现初版单次isCompleted采样可能受调度影响，已改为保持codec阻塞、withTimeoutOrNull(250)等待closeTask并要求未完成后才放行，按原条件定点关闭。只重跑修改后的同一方法，最终1/0/0/0（XML05:54:15，用例2.127s，Gradle12s），原始XML/logcat在provider-commit-close-wait，日志diagnose-provider-commit-close-wait.log；初版证据保留，其他成功场景未重跑。作者自检与非作者审查无本批剩余确定问题。本证据只覆盖所控制的同步codec阶段，不外推所有事务提交时点、失败归因或完整Host测试，步骤8继续in_progress。

**真实 Provider 关闭生命周期（2026-12-28）。** DiagnoseCallerRuntimeDeviceTest新增closingAttackCancelsRealProviderAndNextHandleReusesItsOwnInstance，沿正常SDK产物安装、原AndroidPluginHostBootstrap、精确caller准备、Data与AttackRuntimeHost调用独立bundled plan-provider。Provider默认行为不变，诊断控制只在用例开启时挂起prepare，记录构造/prepare/close与取消信号。检查打开Attack不提前构造Provider，关闭handle取消已挂起prepare且无Resource选择回调，Provider关闭一次、关闭后prepare拒绝；同Host的新handle正常准备两次，复用自己的Provider实例，提交Resource后新session有选择而旧session仍为空。删除旧AttackRuntimeHostTest中已被替代的closingAttackCancelsProviderThatWouldOtherwiseRemainSuspended方法；commit期间关闭、失败归因等其他旧断言暂留，未用此结果关掉全部Host测试。

仅运行上述新增device方法，Mondrian b4541958/API36，XML2026-12-28T05:46:23，1/0/0/0，用例1.791s，Gradle SUCCESS36s；原始XML/logcat在shared/build/outputs/android-runtime-qualification/provider-close-lifecycle，日志shared/build/diagnose-provider-close-lifecycle.log。没有修改Host生命周期实现或新建资格工程，无旧通过用例重测，iCloud在finally恢复。代码99141d96。作者自检完成；非作者runtime_artifact_review按实际安装/准备/关闭/下一handle路径定点复核，未见本批确定缺陷，未另跑测试。此用例验证Host进程中的Provider取消/发布/实例复用，不宣称跨worker运行、任意提交中断时机或完整步骤8。

**物理载荷测试迁移（2026-12-28）。** 原PhysicalRunCarrierTest从jvmTest移入已有androidHostTest，原位改用格式7冻结图和ContainerObjectGraph，不恢复旧OperationRef/Value、manifest/module或Artifact位置编号协议。保留locale失败/取消先于快照、输入集合/长度/digest、snapshot单次转移、owner关闭一次与关闭后拒绝打开输入、精确caller→provider版本选择及管理revision、缺失/重复输入拒绝；原空插件图禁止已被Host lambda支持取代，现明确验证Host-only图可materialize并释放owner。增加invocation与descriptor返回副本不可反向改写的断言。旧Resource contract字段不再属于physical descriptor，其运行合同沿已有Diagnose frozen-services/frozen-payloads证据保留，本单测不替代它。

仅运行 :shared:testAndroidHostTest --tests org.lsposed.lsprivilege.plugin.host.PhysicalRunCarrierTest，SUCCESS5s，7/0/0/0；原始XML shared/build/container-qualification/physical-carrier-current/junit.xml（2026-12-28T05:38:33.601Z），日志 shared/build/diagnose-container-physical-carrier-tests.log。代码e34b76f7，净减157行。非作者runtime_artifact_review指出初版只读payload而未实际物化archive/bundle输入；按原关闭条件补回真实临时源、实际size/SHA、encode/decode后非空图materialize、逐字节/目标路径/owner断言，定点复核关闭，未见其他确定问题。仅重跑修改方法carrierReconstructsExactCallerSelectionAndFrozenManagementState，SUCCESS2s，1/0/0/0（shared/build/container-qualification/physical-carrier-materialized-inputs/junit.xml，05:41:33.625Z；日志diagnose-container-physical-carrier-materialization.log）；其余6例复用首次结果。没有生产代码/构建配置变动，无新真机运行，无旧已通过用例重测；iCloud在finally恢复。剩余AttackRuntimeHost/Data/Resource旧fixture未在本批迁移，不宣称旧JVM suite通过或步骤8完成。

**旧 SDK 载荷与分发接口退役（2026-12-28）。** 代码19e24681删除GeneratedOperationRoute、OperationRef、OperationValue及生成API快照中的对应类型；保留KernelSnitch实际使用的OperationOutcome，普通业务可自行选择该返回类型，Container不强制它。生产与生成器无被删类型的消费者；旧PhysicalRunCarrierTest/AttackRuntimeHostTest及未跟踪Data/Resource fixture仍有旧引用，保留其内容并如实留未迁项。未跟踪两个文件无Git历史，不能证明由同步恢复，也没有擅自删除。

原AppUidPluginRunLauncherTest的两个用例改为当前对象图/原结果，保留PFD输入/FD关闭、取消、日志drain、transport关闭及destroy/unbind顺序。最初Robolectric无法加载应用类，定位到Test实际classpath缺app Kotlin/AIDL输出；临时诊断只检查既有产物，确认原bundleClassesToCompileJar中的AppUidPluginRunHandle/IRunHost.Stub与编译输出字节相同。初次Test.configureEach补充被AGP覆盖，最终通过公开HostTest.configureTestTask回调接入原TaskProvider，诊断确认最终classpath含app classes.jar；无复制、正式APK或生产执行逻辑改动。测试明确普通Application作为注入fake RunHost的环境，不代表应用启动资格。Android shared编译+API快照生成SUCCESS2s，独立checkPluginApiDump退出0；两项launcher测试最终2/0/0/0（build/androidApp/outputs/container-qualification/appuid-unit-generic-success/junit.xml，2026-12-28T05:31:44.667Z，日志shared/build/diagnose-container-appuid-test-callback.log，4s）。初次application/classpath/覆盖失败证据保留同级appuid-unit-application-failure、appuid-unit-classpath-failure、appuid-unit-overwritten-classpath；连续失败后先debug定位，不重跑已有设备通过例。非作者runtime_artifact_review定点代码与最终callback审查无阻断，API快照与生产编译过门；同步已恢复。目标图同步移除旧rootRef bootstrap及强制OperationOutcome传输描述，按既定lambda/原R合同表达，不新增设计合同。

**旧 Settings 自动迁移支路退役（2026-12-28）。** 代码4c2aa83a原位删除 PluginSettingsOwner.scoped/store/open/close 与专属 SettingsAuthorityCoordinator、ScopedPreferencesDataStore、旧 failure/FrozenSettings/迁移链 helper；生产文件净减491行，没有新建运行实现。生产 Host 唯一构造接点 PluginRuntimeSet 仅使用 standardBinding/AtCapturedPath；按隔离域/数据代选择与捕获路径恢复、共享 SettingsAuthority 编解码、SettingsDataMigrationRecoveryAuthority、显式迁移提交/恢复均保留。被删自动 schema 升级/USE_DEFAULTS 链只有旧测试消费者，不把这些旧策略或普通 Context close 后失效规则恢复为需求。

原 PluginContextServicesHostTest 迁入现有 androidHostTest，以202行替换758行旧 fixture：保留域内跨版本 DataStore 共享、跨域隔离/captured path身份、损坏authority与缺失数据代不改写、factory失败取消其scope、Storage根替换/内容缓存身份、owned scope注册与close并发、文件/locale/target行为。普通服务用closeWithOwner=false；旧的强制关闭普通对象测试及已不存在ContextFactory的关闭归责测试随其模型退役。真实显式迁移与进程恢复复用本文 A301SO/API35 两项证据（2026-12-27T08:12:13，2/0），Container冻结数据代复用已有原链证据，不重复真机测试。受改Host测试首次7项/1失败（shared/build/container-qualification/context-services-first/junit.xml，2026-12-28T05:21:05.462Z），失败是断言误计合法plugin-store.lock；修正为authority原bytes保持且无新preferences_pb，仅重跑该方法1/0（context-services-authority-fixed/junit.xml，05:21:29.181Z），其余6项复用首次结果。命令均为 :shared:testAndroidHostTest --tests 的本类/失败方法，日志 diagnose-context-retired-settings.log（11s，含失败）与 diagnose-context-retired-settings-authority.log（2s，退出0）。这是Android Host单测，不是真机运行。作者自检和非作者runtime_artifact_review定点审查无阻断，同步进程恢复。本批净删1047行；其余两个Data/Resource旧fixture仍引用GeneratedOperationRoute，不能据此声称SDK旧接口已全清退或步骤8已关闭。

**原 RunHost 测试迁移（2026-12-28）。** 代码cd28bae3把原 RunHostKrpcTest 与 RunHostLoggingHostTest 从旧 OperationCaller/Ref/Value/Fact wire 迁到现行 runId 请求和通用 ContainerResultWire。保留 endpoint attach 前拒绝、一次调用、重复 stop 与并发 close 一次的断言；原 KRPC 测试仍检查执行取消不关闭日志，并增加取消终态之后实际日志及 barrier 送达。平台中性的原 KRPC 用例移动到现有 androidHostTest 同包，无副本、独立工程或构建配置变更，不代表 Desktop actual 已补齐。仅分别执行 :shared:testAndroidHostTest 的这两个受影响用例：endpoint 1/0/0，24s（shared/build/container-qualification/runhost-endpoint/junit.xml，2026-12-28T05:15:27.124Z）；KRPC 1/0/0，2s（同级runhost-krpc/junit.xml，2026-12-28T05:16:04.696Z）。日志分别为 shared/build/diagnose-container-runhost-test-migration.log、diagnose-container-runhost-krpc-migration.log，均退出0。非作者runtime_artifact_review定点代码审查未见问题，作者自检完成；无生产改动、无设备重测，同步进程已恢复。Context/Data 的旧测试还依赖已删除的整套 activation/runtime fixture，不能仅机械移除空 route 参数；GeneratedOperationRoute 等剩余引用仍待处理，不声称本批已清退这些类型。

**旧 Operation wire 残留清退（2026-12-28）。** 代码29cda0ea删除不再有生产消费者的 OperationTerminal/OperationInvocationId/OperationFact/OperationCallResult，以及 metadata 中无调用者的 OperationRefModel/private operationRef parser。旧 RunExecutionWireCodecTest 专门约束已废弃的 OperationValue wire 数字规范化、重复对象 key 与 fact/effect 组合，随被替代的协议删除；不把这些限制搬入普通 Kotlin 对象图。其泛化的值返回、失败来源与精确身份要求仍由真实 Diagnose ordinary-callables、body-failure、result-failure-boundaries、同名多版本/独立准备图场景承担，不声称逐个旧 wire 字段有新同名替代。仅运行 :shared:compileAndroidMain，shared/build/diagnose-container-retired-wire-compile.log，SUCCESS12s、退出0；无设备重测。非作者 runtime_artifact_review 发现 API dump 未同步，已用原 updatePluginApiDump 生成；差异只有本批三个公开类删除及此前已实现 RemoteExecutionException 的快照补录。初次同命令 update/check 无顺序依赖导致 check 先执行失败，日志保留为 shared/build/diagnose-container-retired-wire-api-check.log；更新完成后单独 checkPluginApiDump 通过、退出0，日志 diagnose-container-retired-wire-api-final.log。Lead 按原关闭条件核对生成与跟踪快照字节相同，审查阻断关闭；同步进程均恢复。旧 GeneratedOperationRoute、OperationRef/OperationValue/OperationOutcome 及 RunHostKrpcTest 等剩余旧测试消费者尚未全部清退，本次不关闭步骤8或宣称 JVM 测试全过。

**非 SDK 预编译函数值证据（2026-12-28）。** 代码 c2ec0d76：真实 diagnose-plan-provider 私有携带 Commons Lang3 3.18.0，原 Maven JAR 与 bundle 内 libs/commons-lang3.jar 字节相同（702952 bytes，SHA256 4eeeae8d20c078abb64b015ec158add383ac581571cddc45c68f0c9ae0230720）。上游 FailableFunction.identity/andThen 的 invokedynamic 经原 D8 生成实际 ExternalSyntheticLambda；设备捕获图中 Lambda2/3 来自精确 provider 工件，非 Host 类型。原 Container 调用返回执行结果和函数，worker 退出后 Host 再调用返回函数；非 Serializable 状态、原 Class 身份、返回副本计数2与原对象计数1均有断言，不新增执行器或资格工程。

首次真机失败于 PlainState 恢复构造；保留原私有默认构造形态，在既有 FieldSerializer.create 使用已有 Objenesis 分配并恢复字段，避免重放业务初始化；Kryo 集合/map 的专用 serializer 策略不变。构造计数分别核 worker 为0、Host 保持原基线。失败 XML 留在 build/androidApp/outputs/container-qualification/precompiled-library-construction-failure/junit.xml；仅重跑该失败项，成功 XML 为同级 precompiled-library-success/junit.xml（2026-12-28T05:03:27，1/0/0/0，Mondrian API36，Host15651/worker15684），日志 shared/build/diagnose-container-precompiled-library-allocation.log，BUILD SUCCESSFUL 29s。作者自检完成，非作者 runtime_artifact_review 定点代码审查未见新增阻断；静态审查与设备证据分别记录。iCloud 三个暂停进程已 finally 恢复并确认不在停止态。这里不宣称所有第三方函数形态或步骤8整体验收。

**独立准备图捕获组合（CDA EVOLUTION，2026-12-28；内部接线细化，独立审查阻断0）。** 细化本节既定的“捕获原provider/配置/材料身份、多个来源不得静默改绑”及普通对象可达期合同，调用者仍直接execute(lambda)，不新增公开引用、注解或入口。本段为设计细化，不单独代表实现/真机PASS。设计时基线VERIFIED：ContainerGraphCodec、coordinator descriptor/sources及CapturedServiceOwner均只有一个runtime；相同工件在两次prepare中的ClassLoader仍不同，现有service contextId也各自从1开始。因此单纯并集bundle摘要或按contextId分发会错误合并真实身份。

**来源与持有。** 直接由现有PluginRuntimeSet充当原准备图owner，不另建runtime容器或全局强索引。每个受Host创建的固定图loader关联其原runtime；普通插件对象由真实defining loader找到来源，核其sourceOf返回的精确来源，不能按FQN、文件名、class shape或包摘要猜来源。loader→runtime→modules的环不增加全局根，随普通对象/Class/服务的实际可达性按原JVM/ART规则回收。图内不缓存普通业务实例，prepare仍不提前执行业务factory。runtime管理close不抹去已有对象所需的不可变图/材料，不恢复“会话关闭使普通对象失效”。

单独捕获的Host实现SDK服务不能靠其Host classloader辨别来源。让ScopedPluginContext及它交付的服务携带内部origin（原runtime）和现有FrozenContextServiceIdentity；自研实现就地带上来源，对成熟库的DataStore/Logger等以接口委托保留来源。委托只关联来源与原对象，不增加逐业务方法关闭拦截/调用dispatcher；已有公开接口、同一Context稳定属性和实际数据store不变。不加全局弱key→强runtime表（runtime可能回持服务而形成全局泄漏），也不只存弱runtime使普通存活对象丢失冻结信息。新来源随返回的服务持有，服务不可达后不另有静态根；业务Operation对象仍按普通对象图传值，其SDK成员按此适配，不把任意业务对象误当服务重建。resourceAuthority继续使用原底层authority，必要的委托解包在现有resourceStorageAuthority接点处理。

**一份调用图、多个独立类空间。** 原ContainerGraphCodec持有调用内的origin集合，以runtime对象身份分配graphId；起始Container的runtime为一个来源，编码普通类型/SDK服务时可发现并加入其他既有来源。Host自身类型仍标Host，不伪造插件图。Type身份改为(graphId, source, name)，KType同样携带graphId；服务身份改为(graphId, contextId, exactKey)，引用去重仍按对象身份。相同原runtime多次出现只加入一次；相同工件/同一exactKey但独立prepare的两个runtime不得合并。 Context身份改为随Context生成并持有的不可变随机UUID（内部字段），不沿用各runtime从1开始的计数权威；这也避免worker创建新Context与Host并发创建的新Context在返回后撞号。服务同一Context共享该身份，跨消息返回仍保留；每条消息校验同一身份对应的exactKey/路径一致。graphId在整个run内稳定复用到返回值和后续storage消息，不按每次encode的遍历顺序重新编号。图集合在capture完成后固定，worker不读live Manager重选，不靠运行期查找当前安装版来补缺失来源；缺少可交付代码的外部类型仍给具体诊断，此规则不是第三方函数值的永久拒绝策略。

原PhysicalRunDescriptor原位改为运行级executionDomain/locale、graphId→完整原Physical图事实、以及既有payload事实；删除单图的并行权威。每个图保留自己的domain/revision、配置、caller/selection、eligible/excluded及材料事实。执行域由所选Container/carrier决定，来源图不能切换worker UID或借机提升权限；图的原domain选择事实也不能改写成根图选择。本步按原排期交付App UID中的多个逻辑隔离域/数据代，不把不同UID平台能力写成已通过。物理内容可按原完整inputId/size/SHA去重并校验冲突，ClassLoader和绑定图不能因此合并；执行私有协议更新格式，不建立未投产旧格式兼容运行链。

**复用加载与原运输。** worker对每个已核图调用同一个prepareAndroidCaller，各自创建固定类空间与context factory，不创建第二loader/Resolver或Manager选择入口；同内容的图可读同一已校验输入，但各自材料复制/late类资源native的保留沿原owner。一次Kryo消息覆盖所有来源，因而跨来源的共享对象/alias仍在同一对象图内；返回值按原graphId解析回Host原Class，不能由根图Class替换。恢复服务时使用对应图的exactKey及原Settings/Storage/Resource路径；storage request在原WorkerEvent上携带graphId/contextId，单个CapturedServiceOwner按此定位原authority，分片/订阅/upload/返回内容交接仍使用原通道与原owner。

准备任一图失败时关闭此前已建图、codec和本次材料，错误仍属基础设施失败；正常/取消/死亡沿原PluginRunRuntime releaseExecution关闭本次worker图集合，逐项清理并保留清理错误，不遗漏后续图。Host捕获owner仅保留本次来源及服务到实际执行终结；已返回的冻结payload沿原独立retention继续，不能随运行owner释放。普通Host原对象不因这次execute终结被关闭。

**原位切换与删除。** 在原ContainerObjectGraph/ServiceBindings、PhysicalRunCarrier、AndroidCallerPreparation、PluginRunSnapshot及原storage wire接入graphId；替换单runtime字段与map键，不并排保留一个multi-runtime后端。服务改为自身持有origin后，删除ContainerServiceIdentityIndex的弱对象扫描及onContainerServicePublished注册链，保留其真实冻结路径/authority职责。采用现成Kotlin接口委托与现有loader事实，不引入新库、编译器插件、全局业务对象表或额外RPC。

**最小真实判据。** Diagnose使用原两次prepare，在同一个已安装版本上得到不同ClassLoader、相同publication/exactKey但不同原数据代的两个来源。捕获后发生迁移/逻辑撤出并关闭管理handle，两个普通函数及单独提取的Storage/Settings/Resource仍使用各自原身份，worker保持同FQN不同Class，返回值还原为Host各自原Class。另一个Host声明lambda仅捕获第二图的SDK服务而不捕获该图插件类，验证来源不会依赖碰巧先遇到插件对象。失败/返回/取消/worker死亡原owner机制不重建；只对新增多图路径补必要验证，旧单图成功不重复跑。若实作不能保留独立服务寿命、原Class身份或原绑定，本细化即未完成，不以“来源不可用”作为支持成功。

非作者container_payload_design_review于2026-12-28T04:24:48Z仅审本细化，阻断0，确认未改变公开合同或已批准生命周期，不需新增用户批准；实施核对graphId跨消息稳定、委托解包和逐图失败清理。该结论不代表实现或真机通过。

**独立准备图组合已接通（2026-12-28；本批证据，不代表步骤8全部完成）。** 代码提交8ce2c7a1。作者自检沿普通对象、SDK服务、Resource source及逐图失败路径完成；非作者runtime_artifact_review定点核对graph/Class/KType/Context与原storage链，后补核实LocalRunMaterializer/PreparedPluginRun的transfer/close未改变且多图失败进入原清理，撤回该未定疑点；loader marker及Resource管理/导出委托无新增阻断。不将定点代码复核写成完整步骤8 PASS。 原PhysicalRunDescriptor格式7承接graph集合并保留所选Container的executionDomain；各来源图domain仅用于各自原绑定。ContainerGraphCodec在同run稳定使用graphId，将type/KType、Context UUID、ResourceReaderCandidate和storage路由定位回原图；返回恢复Host原Class。loader和交付服务直接保持原runtime，删除ContainerServiceIdentityIndex弱扫描、局部Context计数及onContainerServicePublished注册链。FileResourceLibrary的源引用保持真实Context；接口委托保留HostManagedResourceLibrary和HostResourceExportSnapshots接点。worker仍逐图调用原prepareAndroidCaller，部分失败和正常终结逐项清理并聚合错误，不另建加载器/后端。

真实bundled Diagnose、原Host→AppUid worker、Mondrian API36 Debug：independentlyPreparedGraphsKeepClassesAndFrozenServices在2026-12-28T04:34:26通过，Host13943/multi worker13977/services-only worker14011；同一版本两次prepare得到相同exactKey但不同Class/数据代，迁移后撤出且关闭管理handle仍读旧/新数据、原Resource快照和捕获后删除的ref，worker返回分别还原Host原Class；独立Host lambda仅捕获第二图Settings/Storage/Resource及SDK ref时无插件类型表，仍发现来源并读取捕获后删除的内容。原日志shared/build/diagnose-container-independent-origins.log；原始混合结果build/androidApp/outputs/container-qualification/independent-origins-first-attempt/junit.xml保留2tests/1failure，其中另一hostCallableDiscoversCapturedPluginKType因KClass.createType解析SDK投影嵌套类声明失败，不能把该首轮写成全PASS。

KType运输已保存精确Class、投影参数和nullable；恢复改用当前Kotlin2.5.0编译器生成typeOf同源的Reflection.typeOf/nullableTypeOf入口，避免额外声明枚举，不自造KType实现。查本机2.5.0 kotlin-reflect源码确认其getOrCreateKType→createTypeImpl路径；此修复只覆盖传输重建，不宣称修复投影类所有KClass成员反射。只重跑该失败项，2026-12-28T04:38:56为1/0/0/0，Host14364/worker14392，日志diagnose-container-origin-ktype-fileprovider.log（SUCCESS27s），原始结果independent-origin-ktype-success/junit.xml。末次构建同时编译最终Context跨消息身份一致性与所选执行域保留修改；未重复已通过多图用例及历史单图用例。

环境阻塞单列：中间重跑diagnose-container-origin-ktype.log未进入设备，Gradle线程停在FileInputStream.readBytes，lsof定位shared/build/kotlin/compileAndroidMain/cacheable/last-build 8.bin，ls -lO显示compressed,dataless、18bytes；此前只暂停bird/CloudDocs插件未涵盖fileproviderd。停止该次构建并立即恢复同步后，按用户临时授权同时暂停本机三进程、运行既有数字后缀清理脚本，后续构建完成且finally恢复三者；最终ps状态R/R/Ss。保留中断日志，不当产品失败或测试通过，不改变iCloud账号/设置。

**worker晚native消费者已补证（2026-12-28，代码c41ad7b4）。** 原DiagnoseVersionCallable增加captureNative，复用既有两版本diagnose_counter→DT_NEEDED diagnose_state及共享/私有JNA产物；Host请求撤出后关闭runtime，再由原Container执行两版本已捕获函数。worker每版本首次调用前用各自loader资源的canonical路径核/proc/self/maps尚未映射，实际JNI/System.loadLibrary和JNA后核两条精确路径均映射；两轮交错调用，首次JNI值1、各版后续增量连续且互不推进，JNA共享或独立namespace对应本次测得的增量1/3均可，不把一种链接器选择当产品要求。另核one/two版本、不同物理路径、JNA实际ClassLoader共享/私有归属及不同Host/worker PID。仅fixture和Instrumentation改动，无生产加载器/native/Gradle改动。

Mondrian API36 Debug，workerFirstLoadsBothNativeVersionsAfterWithdrawalAndClose：2026-12-28T04:53:24为1/0/0/0，Host14895/worker14926；shared/build/diagnose-container-worker-late-native.log SUCCESS23s，原始XML build/androidApp/outputs/container-qualification/worker-late-native-success/junit.xml。只跑该新增项，未重复旧Host native或Container门；finally恢复bird/fileproviderd/CloudDocs。作者已沿原准备/撤出/关闭/首次执行自检；非作者runtime_artifact_review定点审查三文件无新增阻断。此证据限本次设备ABI及既有两版本布局，不替代其他ABI、显式System.load、同版本独立准备图native、原native回收/真实终结完整审计；非SDK预编译函数值仍是独立缺口。

**第8步原位接线细化（2026-12-27，独立审查无阻断，按原依赖顺序实施）。** 本节细化既定通用Container合同，不改变作者入口。当前实查：PluginRunCoordinator.attackContainer.execute直接抛未接通；RunExecutionSessionService.openSession默认prepareExecution为空，仅测试可注入；FrozenRunSnapshot/PreparedPluginRun/RunExecuteRequest仍要求OperationRef＋OperationValue；PhysicalRunCarrier从旧plugin.conf重建ModuleModel。已有普通caller链已经使用StandardPreparationInput、标准工件复制、固定图loader及PluginRuntimeSet.prepareCaller。故不能把旧OperationRef字段简单改成bytes就宣称通用执行已接通，也不能删除真实AppUid载体/日志/死亡清理职责。

原位替换顺序为：①先使原FrozenRunSnapshot→PreparedPluginRun→PhysicalRunDescriptor/LocalRunMaterializer承接当前冻结域选择、精确Feature/bundle输入及已复制工件，不再把标准身份倒造为旧plugin.conf；域revision、配置、caller选择和材料来源都来自同次capture，传输后不读worker管理目录重选。②RunHostSession准备完成后，由原RunExecutionSessionService复用同一个标准加载/绑定/factory实现建立目标图；当前AndroidPluginHostBootstrap.prepareCaptured中的平台准备应提取为同一可复用函数，Host与worker共用，不复制第二套loader或Manager。提取后的目标准备仅消费已交付且已核验的不可变输入和本地材料位置，worker不为调用共享函数重做Manager capture/copy或读取当前安装状态。③在原RunExecuteRequest/WorkerEvent/PluginRunTerminal协议中承接内部执行入口及对象图payload/类型表，删除强制OperationRef/OperationValue根要求；普通R和body异常、基础设施失败、取消分开，原OperationOutcome只有body主动返回时才作为普通R编码。④PluginRunCoordinator的Container将execute接到原AppUidPluginRunLauncher/RunHostLoggingClientOwner和PFD输入交付，沿原执行owner完成终态与资源释放；原prepared graph和实际在途工作保持材料，不借管理close释放普通对象。

执行身份与代码身份分开：已有Attack路径仍携带实际activation/caller/domain身份，但内部请求不能要求某个Operation作为根；不依赖插件服务的Host lambda使用Host代码来源，不伪造PluginIdentity或空Operation。对象图动态类型表必须由精确Class来源导出并在目标图解析，不把当前仅FQN的反射查找复制进transport。服务重绑定应使用已有provider/publication选择；不能从任意普通对象的类名反推服务身份，也不能新增全局业务实例缓存来识别句柄。当前能否从已交付具体实例取得其冻结provider身份仍是接线必须解决的具名问题，不能隐式序列化整个PluginContext/factory图。已持有PluginContext/Operation引用的重绑定采用原冻结provider、配置及材料身份，不由execute时当前domain选择替换；多个捕获来源的组合能力未解决时保留具名缺口，不静默改绑。

本批先在真实Diagnose的原Host→AppUid worker链取得普通闭包/返回值的不同PID证据，同时验证捕获的无注解data class、共享引用及环；再沿同一链补上函数值/方法引用/第三方预编译来源、插件服务重绑定和取消/异常。不是另建资格工程，也不能把第一段通过标成第8步完成。反射重建已存在DEX callable、打包变换、IR三条候选的最终选择仍未锁；优先核实无需新IR的已存在代码路径能覆盖哪些真实来源，缺口必须回到具体捕获/代码形态，不把第三方函数值改成永久拒绝。Kryo仅处理对象图，其ClosureSerializer不作为Android callable支持依据；不因最新搜索结果而擅自升级已选5.7.1候选。

删除条件随迁移核对：原GeneratedOperationRoute只剩旧JVM测试mock，迁移其有效服务/数据断言后删除API；OperationRef、OperationValueWire、FrozenOperationInvocation及强制OperationCallResult目前仍被真实载体消费，须等上述双方切换后删除或按剩余真实业务职责缩减，不能只改测试或保留一个永远throw的旧后端来宣称退出。无关旧测试的广泛修复与Desktop actual不成为Android闭包接线前置，但不能删掉仍有效的owner/死亡/并发断言。成功判据仍是原第8步完整合同，单个闭包、模拟器或仅构建都不能代替完整资格。非作者operation_binding_design_review对本次五段定点审查无阻断；原身份与目标准备输入两句按其指定条件补明，属于既有授权细化，不新增架构请批。执行入口gl-luo.5仍受gl-c84.6数据批次约束；此次仅先提取已有Host标准准备的共用实现，不修改worker协议、不把Container任务改为已解锁。后续按原数据批次完成证据判断前置，不能仅据本段审查启动受阻生产接线。

**标准准备共用接点已提取（2026-12-27）。** AndroidPluginHostBootstrap.prepareCaptured保留Manager复制及目录retention职责，原模块打开/native materialize/content/PluginRuntimeSet.prepareCaller代码移入唯一prepareAndroidCaller，Host实际改调该函数；原body删除，没有并排的第二实现。函数只收已捕获输入、副本、retention、dex目录、ABI、环境与兼容性，不收Manager、不重新capture或查live状态。正常支持平台失败时helper先关闭modules，Host外层再关闭retention；有意保留调用参数求值带来的unsupported ABI提前拒绝，避免在确定不支持平台上先打开模块，外层仍释放已复制目录。此前“所有失败时序完全不变”的表述不适用于此分支，不为保持无效加载步骤增加supplier。仅运行 :shared:compileAndroidMain，android-caller-preparation-extraction.log SUCCESS2s；没有重跑回收/native/迁移设备用例。非作者optional_operation_code_review指出上述ABI求值时序差异，Lead按其“明确记录有意提前失败”的指定关闭条件处理；其余提取未发现具名owner/copy/live-selection差异。此处尚未把worker改接标准输入，不能据提取或编译通过宣布Container可执行。

**步骤8第一段实现与证据（2026-12-27）。** 原 FrozenRunSnapshot/PreparedPluginRun/PhysicalRunCarrier/LocalRunMaterializer 已替换 Operation 专用物理模型和旧 plugin.conf 重建；描述携带同次捕获的标准 Feature/bundle、域 revision/配置/选择与精确材料事实，worker 不读管理目录重选。Host 保留原 StandardPreparationInput 对象身份，另记录其已复制材料的实际来源；worker 复制和加载共用 copyCapturedPreparationInputs/prepareAndroidCaller。原 RunExecuteRequest、PluginRunTerminal 和 Android RunHostSession 接入 callable 对象图、原R及独立 body-exception envelope，原AppUID进程/PFD/KRPC/终结owner保留。元数据采用GZIP，原Binder parcel限制未放宽。Container对象图使用Kryo5.7.1引用跟踪、Objenesis及公开class registration扩展点，类型表含精确code-space来源；FieldSerializer显式保留Kotlin synthetic捕获字段，不用Java SerializedLambda，不要求插件Serializable或新增Container IR。

Mondrian API36 Debug，真实bundled Diagnose、原Host→AppUid worker链：capturedFunctionAndObjectGraphExecuteInOriginalAppUidWorker于20:58:14通过1/0/0/0，Host/worker PID为26127/26155；覆盖已存suspend函数值、无注解Node/Reply、共享引用/环、返回独立原类型及逻辑撤出后旧图。新增bodyFailureKeepsTypeAndRemoteStack于20:59:54通过1/0/0/0，覆盖具体插件异常、字段/消息和远端堆栈；未重跑前例。原始结果位于build/androidApp/outputs/container-qualification/{plain-function-success,body-failure-success}；日志分别为shared/build/diagnose-container-clean-generated.log与diagnose-container-body-failure.log。前序失败与生成物污染均保留原日志，不改写PASS。

本段不关闭gl-luo.5。仅按service key再次contextFor会读当前Settings/Storage authority，不能证明原数据代冻结，故未交付该不完整实现；SDK Container/Context/operations/extensions/files/localization/storage/settings/logger/ResourceLibrary/ArtifactStore的跨进程重绑定仍给具名能力缺口，不递归复制Host服务图。普通本地引用及方法不受影响，也不把拒绝算任意lambda支持。后续沿同一链解决已交付服务的精确身份、实际数据代/Resource与Artifact保留、方法引用/第三方预编译函数来源、同图多版本、取消和返回编码失败、minified/API31/37门。Host-only无插件身份入口与大规模元数据超Binder限制的PFD化仍待实际覆盖；不伪造Operation根、不另起执行器。旧JVM载体fixture中仍绑定已删除旧模型的断言需要按实际owner语义迁入当前链；本批没有运行或宣称这些历史fixture通过。

**步骤8冻结服务接线（2026-12-28，取代上一段的对应未实现状态）。** 原 ContainerGraphCodec 用弱身份索引识别实际交付的 SDK 服务，消息携带同次捕获的 Context identity、精确 publication key 与实际 Settings 文件、Storage data/cache/temp 根；worker 按这些事实恢复，不读取当前数据代 authority。绑定表属于消息，Context 缓存属于本次解码，捕获 owner 强持有原服务与材料，弱索引不持有业务对象。原 PreparedPluginRun 区分物理输入复制与执行服务保留；复制完成只释放物理输入，原服务保留到 worker 实际死亡，未确认退出则随原 quarantine 保留并由 Binder death 释放。普通对象不因逻辑撤出而强制失效。

Resource 原位拆分现有 FileResourceLibrary 的业务处理与存储原语，没有第二套 CRUD：worker 继续同一实现的类型构造、reader 选择/执行及 codec/hooks；Host 仅通过原 RunHost 双向执行流处理原 authority 的 Room、内容与 revision 操作。StorageRequest/StorageReply 使用本次执行相关 ID，取消与断流结束等待，不自动重试。remote 模式不打开 worker 自己的数据库。已物化 ResourceSnapshot 携带 logical 内容与精确 KType；可见的直接捕获 ResourceRef 在 capture 时固定 record、正文和 bytes，之后 explicit read/freeze 不回读当前 revision；缺失 ref 仍可作为普通值，不因仅被捕获而拒绝。未指定 ref 的普通新查询仍遵循原冻结来源视图的正常 Resource 规则，不把整个用户资源库静态复制。

capture 会初始化**实际捕获 Context 的原 ResourceLibrary 视图**，以便后续 Host 存储请求不触发业务准备。这可能将包内 Resource canonical decode 从首次访问提前到 execute 捕获，并在 body 未用 Resource 时也暴露该准备失败；它不是纯元数据扫描。不提前运行 reader、matcher、导入 hooks 或 body codec。独立设计审查 container_service_design_review 的 CONTAINER-RESOURCE-EXECUTION-01（整体 Host 代理导致业务错进程）已按此拆分关闭；上述源视图准备细化无新增阻断，未另增公开 API 或降低验收。

新增真实 Diagnose 用例 capturedServicesKeepOriginalGenerationsAndResourceSnapshot：先实际迁移 Settings/Storage 到新代，再捕获旧实例；实际启动前删除捕获 ref 的原记录，并逻辑撤出插件。worker 读写旧代，新 Context 的新代保持 migrated:old；已物化快照及直接 ref 的正文/bytes 仍可读，Resource 新建/更新/删除正常，codec 与 contribution reader 核验 worker PID。普通文档无 Serializable。Mondrian b4541958/API36 Debug，2026-12-28T01:33:51 XML：1 test/0 failures/0 errors/0 skipped，Host/worker 31036/31067。命令仅选择上述方法，日志 shared/build/diagnose-container-frozen-services-reference-fixed.log；原始 XML/logcat 位于 build/androidApp/outputs/container-qualification/frozen-services-success。此前两个成功用例未重跑。排障中单独暴露嵌套在 Operation 实现内的 Resource DTO 投影/反射元数据缺口，新用例采用独立普通 DTO，不声称该 SDK 缺口已解决；失败原日志保留。

独立代码审查另定位 launcher close 与 start 的预启动竞态：父 Job 已取消时协程 body 可能根本不进入，原 execute 清理不会运行。现有 handle 的 job completion 在无 terminal 时释放 PreparedPluginRun 并交付基础设施失败，正常路径仍按原 worker 退出顺序结束。新增 Diagnose cancelledBeforeWorkerStartTerminatesCapturedServices 经真实插件 Context 捕获、原物理准备和真实 AppUidPluginRunHandle，核对取消前准备已到达、未调用 worker binding、prepared 输入已关闭且等待结束。Mondrian API36 Debug，2026-12-28T01:45:09，1/0/0/0，构建9s；shared/build/diagnose-container-cancelled-start-ownership.log 与 build/androidApp/outputs/container-qualification/cancelled-start-success 保留原始证据。首版仅接受基础设施失败的断言过宽，已修正后只重跑该新增失败分支；冻结服务成功例及两个旧例未重跑。这不是在途取消或死亡矩阵的完整证明。

作者自检已修正准备失败释放、服务绑定表防御复制及测试清理。非作者 frozen_service_code_review（gpt-6-luna/xhigh）按实际 diff 审查，预启动取消与断言漏口修复后无剩余阻断；包内 Resource 疑点按实际 remote 分支核对撤回。

本批仍不关闭 gl-luo.5：Artifact 与流式导出适配、第三方预编译 lambda/方法引用、同图同名多版本、取消/异常终结矩阵及 minified/API31/37 等剩余门保持待实现或待验证。只证明实际捕获服务的旧数据代和本用例 Resource 保留，不能外推所有未来新构造服务、任意外部资源或全部 Container 合同已经通过。

**步骤8后续内部接线：有界内容传输与 Artifact（待实现，2026-12-28）。** 现有 StorageReply 仍直接携带完整 ContainerObjectGraph，Resource.freeze 的 ByteArray 会整块进入 Binder；已有小内容真机结果不证明原 Resource 内容范围。这是现存接线缺口，应先修复，不能缩小原资源上限或扩大 Binder parcel 限制过门。Artifact 的 frozen Context 工厂也尚未替换，仍会访问 worker 自己的数据 runtime；其完成条件是回到原 Host authority，不能通过打开第二份库补齐。

采用原 RunHost 双向执行通道承接有界内容及 run 内部引用；复用 KRPC 的流、原请求相关 ID、停止和进程终结入口，不新增执行器/业务 RPC 系统。普通图元数据与不可变内容的身份分开，框架冻结 payload 以精确内容事实运输，不把文件、reader、Host数据库或整个服务对象当普通 Kryo 字段递归复制。原格式的 Resource.freeze 最终仍返回 ByteArray；运输中可以分块，但不能把它改成新的公开返回类型。原 RunExecuteRequest/Terminal 的大图同样纳入实际 parcel 约束，不能只修 StorageReply 就声称任意大小捕获/返回已支持。

内容传输只新增运输所需的内容 ID、长度/digest、顺序与完成/失败事实；不新增catalog、revision或磁盘恢复账本。KRPC Flow承接已有消息传送，接收完成/有界在途确认只约束内容 producer，不能依赖当前无限Channel替代背压，也不再造RPC消息排序或重试层。块大小须以当前编码后实际parcel及既有上限校验，不能把任意固定64KiB视为天然安全；一次只保留有界数据块/窗口，不把整个流先装进ByteArray。EOF、长度和digest核验后才交付可用内容；错误、取消、断链使未完成传输失败，不自动重试可能已提交的ingest。

不可变内容沿原 DataDatabase/HostObjectStore 的 prepareDataContent、retainDataContent、DataContentRetention及collectDataContents管理。内容接收、密封、引用保留与回收原位复用，不新增第二object store，不为运输创建用户可见Artifact记录。已有Host精确内容只转移独立retention，不再次复制相同bytes；仅Host尚未持有的目标端冻结内容需要在Terminal成功之前完成流式接管。实际结果snapshot/source由独立owner持有，离开run workspace整体删除范围；worker退出后仍可首次open，多次open具有独立游标，关闭snapshot不终止已打开reader。既有DataContentRetention对reader独立保留须继续有效；明确close的原source不作为另一独立引用的生命周期权威。

ArtifactStore在原PluginDataRuntime.ArtifactManagerImpl执行observe/ingest/snapshot/open/delete/pin及事务；ContainerCapturedServiceOwner保持捕获Context对应的原store，PluginRuntimeSet frozen工厂接此authority。observe转发原Flow的首次及后续变化，取消订阅/断链/worker死亡取消Host collector，不能用一次查询代替。ingest由worker保留并执行插件payload的open/read/close，Host原ingest消费有界运输reader，业务代码不转到Host。阻塞read不占唯一回复分发循环；复用已有IO调度和异步pending，不能新增执行线程系统或承诺强制打断任意同步native/read。snapshot/open导出原Host冻结内容，不重新根据当前ref选择数据；delete/pin仍由原authority提交，保留已有快照与在途reader。

捕获已持有的ArtifactSnapshot、框架冻结ReadablePayload及FrozenExportSource时，从其实际保留内容及原metadata交付，不能按ref重新snapshot，因为原记录可能已删除。普通插件自定义ReadablePayload仍按普通业务图捕获，不因实现接口就一律在Host提前执行open。返回SDK冻结source若引用Host已持有内容，直接把独立retention交给结果；若确需从worker导入内容，Host完成接管前不发布成功Terminal。没有完成接管不能交付依赖死亡worker的远程reader。其余普通R不因此被强制持久化；只对具备冻结内容语义的资源应用该规则。

现有PFD仅prepareExecution输入；没有现成结果PFD接口。启动时不可变内容是否加入PhysicalRunDescriptor/PreparedPluginRunInput作为后续性能优化，须有实际需要再做；若做则同步扩展inputFacts与完整集合核验。当前不同时建设第二条动态结果PFD通路，不把预交付覆盖不了的运行期ingest/observe/返回遗漏掉。

独立设计审查container_payload_design_review（gpt-6.1-sol/medium，基线09c8ec0a，2026-12-28T01:55:23Z）阻断0，确认本段为原授权内部接线，无需重复用户批准。实施核对：初始大图在同一execute通道中完整接收后才openSession，结果图/必要内容接管完成后才公开Terminal；package Artifact沿原packageArtifactSource的Path+材料owner转交，不能强转objectKey或人为入用户库；正常Terminal也结束run内部observe和pending请求，不能让collector反过来阻止正常结束。发送取消不是同步read真正结束的证明。以上均未取得新增运行证据。

实施次序：先在原运输链修现有Resource大内容与完成/取消边界，再用同一机制接Host Artifact authority/observe及worker ingest，最后贯通captured snapshot和返回对象的独立owner；各段可提交，但不能单独关闭gl-luo.5。必要Diagnose证据：超过实际Binder parcel的Resource；worker自定义payload读取得到worker PID；observe变化及取消；原记录删除后捕获旧snapshot、多次open及关闭snapshot后旧reader继续；返回source在worker确认退出后才首次打开；传输中失败/取消的未完成内容和存储发布结果。只运行新增或因修复受到影响的场景，已有成功例不机械重跑。当前均未实现/未验证，不回填PASS。

**有界图传输第一段实现与证据（2026-12-28）。** 原RunExecuteRequest缩到启动身份，初始图经原Host命令流分片；原StorageRequest/Reply与Terminal也不再内嵌完整图。ContainerGraphTransfer在同一RunHost执行通道内传JSON类型/服务描述与原Kryo bytes，每graph单片确认后继续，序号/长度/结束完整核验；Host原无限outbound Channel改为rendezvous。当前每片1024bytes，为JSON数字数组及UTF-16 envelope留余量，原Android endpoint/transport仍测量并限制实际parcel，不改变Binder上限。接收端仍组装普通对象图所需的ByteArray，这一机制不是8GiB Artifact流式文件实现；真正文件内容的原数据层接管/retention与Artifact工厂仍待接通。

初始图完成后才openSession，结果图完成后才公开Terminal。非作者container_graph_transfer_review（gpt-6-luna/xhigh）发现初始图取消后最后一片可能再次complete已取消deferred、导致取消通道；现先discard初始图，取消后忽略该图后续片且不ack，主流程发布唯一CANCELLED，Host终结时取消上传任务。定点静态复核无剩余确定代码缺陷；该修复尚无设备取消矩阵证据，不把成功用例当取消/断链通过。

真实Diagnose新增graphsAndResourcePayloadCrossBinderParcelLimit，用4倍实际IBinder建议parcel大小的ByteArray作为捕获及返回值，worker同时并发两条大Resource create/freeze/delete；核对每字节、正文与实际PID。Mondrian b4541958/API36 Debug，XML2026-12-28T02:11:34，1/0/0/0，Host/worker32117/32147，用例26.162s，构建41s。原始结果build/androidApp/outputs/container-qualification/large-graphs-success；命令日志shared/build/diagnose-container-large-graphs-cloud-paused.log。仅此新增设备用例执行，旧已通过用例未重跑。它证明所测大小与并发相关ID，不外推最大尺寸性能、全取消/断链、Artifact内容流或完整步骤8。

前序构建被再次生成的数字后缀.kt/.class/.dex阻断，未进入设备：shared/build/diagnose-container-large-graphs.log、diagnose-container-large-graphs-clean.log、diagnose-container-large-graphs-materialized.log保留原失败/取消事实。jcmd与lsof定位Gradle读取重复dex；brctl status直接显示CloudDocs Needs Apply Changes正在回灌本工程.gradle/build产物。用户明确批准短暂暂停本机iCloud Drive后清理并验证，监督进程finally恢复原bird与CloudDocs进程，验证结束ps状态S/Ss；未修改账号或云同步配置，不把同步进程常驻暂停当修复。本轮未解决同步队列持续污染的长期原因。

**已持有冻结内容的捕获与返回增量（2026-12-28）。** 本段先落实上文允许的启动输入扩展：SDK snapshot/source 的 open/read 是同步接口，启动前已有不可变内容可经原 PFD 完整交付，使图解码后直接取得本地可读材料，不在同步解码中等待网络。PhysicalRunDescriptor 格式升为5，payload 的 ID、长度、digest 进入原 inputFacts 精确全集验证；PreparedPluginRun/LocalRunMaterializer 复用原流式复制、密封和校验，不建立新对象仓库或动态结果 PFD。此实施次序只完成预先持有内容，不替代运行期 Artifact authority/observe/ingest。

ContainerGraphCodec 只适配 SDK 的冻结 payload、RuntimeArtifactSnapshot 及三类既有 FrozenExportSource；插件自定义 ReadablePayload 仍按普通业务图处理，不在 Host 提前 open。捕获直接 fork 原 DataContentRetention 或包材料 owner，不按已可能删除的 ArtifactRef 再查询。物理输入副本随原准备 owner 关闭/转移；codec 另持结果解码副本，返回对象再取得独立保留后 codec 关闭。既有 reader 保持独立游标与保留。worker 返回已交付内容时仅返回原内容身份，Host 无需复制第二份 bytes，返回对象不依赖 worker/workspace 存活。已关闭的 worker payload 不允许借身份编码重新获得可用对象。

真实 Diagnose 新增 frozenPayloadsSurviveSourceCloseAndWorkerExit：原 Artifact 删除后捕获旧 snapshot，图捕获完成但 PFD 准备前关闭源对象；worker 验证 source 别名、两次 open 独立游标、关闭 snapshot 后旧 reader 读完128KiB；同时携带包内 Artifact。Container 返回后先确认 worker PID 已不存在，再首次打开返回的用户及包内 snapshot。Mondrian b4541958/API36 Debug 首次 XML2026-12-28T02:27:01，1/0/0/0，Host/worker32654/32685；审查提出输入 retention 显式释放边界后修正，针对受影响的同一场景验证 XML2026-12-28T02:34:22，1/0/0/0，Host/worker1186/1246，构建23s。原始结果分别为 build/androidApp/outputs/container-qualification/frozen-payloads-success 与 frozen-payloads-ownership-success；日志 shared/build/diagnose-container-frozen-payloads.log 与 diagnose-container-frozen-payloads-ownership.log。验证临时暂停同步均由 finally 恢复，末次 ps 为S/Ss；未重跑旧成功用例。

作者自检沿已删除记录→捕获→源关闭→输入复制→worker关闭snapshot但reader继续→worker死亡→Host晚读取核对原链。非作者 container_frozen_payload_review（gpt-6-luna/xhigh，只读）定点确认 FCP-1 输入 retention 显式释放遗漏已关闭，无本批剩余阻断；没有另跑测试。

此证据不覆盖 worker 新产生内容的回传、运行期 ArtifactStore 工厂/observe/ingest、全部 FrozenExportSource 导出消费、失败/取消矩阵；这些仍按上文原目标接线，gl-luo.5 保持 in_progress。首轮 compileAndroidMain 的递归类型推断错误已以明确 payload 类型修正，原失败日志 container-frozen-payload-input-compile.log 保留，不改写为通过。

**运行期 Artifact 原链增量（2026-12-28）。** frozen Context 的 artifactStoreFactory 已替换为 ContainerArtifactStore 薄适配，捕获的 Context/ArtifactStore 在 Host 的 ContainerCapturedServiceOwner 保留原 authority；不在 worker 开第二份 Data runtime。原 RunHost storage 请求承接 observe/next/unsubscribe、ingest/chunk/finish、snapshot/open/read/close、delete/pin，仍复用原图分片、相关ID及实际parcel校验。observe保持原Flow collector，rendezvous Channel按消费者next交付变化；取消订阅、正常Terminal和传输结束关闭工作。后台订阅/上传先以LAZY job登记，再检查终结事实，避免Terminal清理遍历后又注册工作而阻止channelFlow结束。

ingest的插件payload由worker执行open/read/close，至多按DEFAULT_BUFFER_SIZE块发送；Host原ArtifactManagerImpl.ingest通过有界Channel reader消费，原prepareDataContent、事务、提交状态与恢复逻辑不变。reader在既有IO调度运行，不堵唯一回复分发循环。worker关闭原payload成功后才发finish成功；读取/关闭失败使Host原ingest失败，不先提交再报告本地close失败。失败清理若无法获知Host结果则报告基础设施失败，不重试发布或假称未提交。普通图仍可完整组装，文件内容没有整份ByteArray暂存。

snapshot由Host原store取精确内容与metadata，独立retain到服务owner和execute codec；worker通过按块请求将内容放入原MaterializedRunWorkspace，核对长度/digest后密封，取得本地可独立open的payload。包内内容同样从原材料owner读取，不强制入用户库。返回snapshot沿既有SDK adapter只回传内容身份，Host codec的独立副本跨越worker死亡与服务owner关闭；结果再retain后codec关闭，不重读ref或复制第二份Host内容。这覆盖经Host原ingest产生的运行期内容；任意其他尚未接入的worker冻结source仍不能据此宣称已支持。

真实Diagnose新增三例，均在Mondrian b4541958/API36 Debug实际安装与AppUID调用链各执行成功一次，旧成功例未重跑：runtimeArtifactsUseCapturedHostStoreAndOutliveWorker（XML2026-12-28T02:43:38，1/0/0/0，Host/worker1953/2020，29s）验证worker自定义payload的PID与多次read、连续observe的ingest/pin/unpin/delete、动态用户与包snapshot在worker死亡后首次读取；artifactSourceReadAndCloseFailuresDoNotPublish（02:45:33，1/0/0/0，2903/3051，26s）验证read与close抛错后两端均无发布；normalTerminalStopsOutstandingArtifactObservation（02:47:40，1/0/0/0，3831/3955，24s）故意留下订阅，确认正常返回及worker死亡。原始结果在build/androidApp/outputs/container-qualification/{runtime-artifacts-success,artifact-source-failures-success,artifact-terminal-cleanup-success}；日志shared/build/diagnose-container-{runtime-artifacts-key-fixed,artifact-source-failures,artifact-terminal-cleanup}.log。首次编译仅ConcurrentHashMap隐式contains歧义，已改containsKey；失败日志runtime-artifacts.log保留。每次验证后均finally恢复iCloud进程，最后ps为S/Ss。

作者自检按源失败不发布、正常Terminal遗留订阅及返回内容跨服务owner终结三条反例修正原实现。非作者 runtime_artifact_review（gpt-6-luna/xhigh，只读）发现StorageCancel的trySend在通道满时可能丢通知，现改为NonCancellable下send等待容量，实际通道关闭时才容许发送失败并由transport teardown接管。定点复核关闭此finding及后台登记/终结竞态，无剩余已确认阻断。末次仅对此机械修复运行:shared:compileAndroidMain，SUCCESS9s，日志shared/build/container-artifact-cancellation-compile.log；未重跑三例，也不将它们当作饱和取消矩阵。

仍未以本批证明全部断链/进程死亡时机、任意其他worker新冻结source回传、全部Exporter消费或完整步骤8；gl-luo.5继续in_progress。

**三类冻结导出来源的真实消费者证据（2026-12-28）。** 公开ResourceLibrary只提供freeze；流式freezeForExport由Host内部HostResourceExportSnapshots/ExportCoordinator创建，再交给Exporter。因此本批没有将内部方法扩成新的SDK入口，也没有因为其worker分支尚未接线而制造新的调用链。原SDK frozen source adapters已能支撑这个现有消费者，本批只补真实Diagnose验证，不改生产。

新增exporterContributionConsumesFrozenSourcesAcrossContainer：Host原ExportCoordinator依次产生Resource CURRENT_CONTENT/ORIGINAL_SOURCE、Artifact、RunResult来源；测试导出调度adapter显式调用Diagnose Operation的Container方法，worker通过真实ExtensionArea解析DiagnoseTextExporter contribution，再将实际导出bytes交给Host原CountingExportSink并形成ExportFact。各原source在对象图捕获后/PFD准备前关闭；worker核对来源metadata并执行真实Exporter，返回source后先确认worker PID不存在，再首次open核对内容与metadata。目标PluginDataIo及worker sink采用内存实现，只隔离目标选择与外部文件写入，不代表SAF资格。导出期间原存储记录保留；本例不冒称删除记录矩阵，也不新增自动跨进程Exporter或Operation语义。

Mondrian b4541958/API36 Debug，XML2026-12-28T02:56:44，1/0/0/0，build22s；Host4624，Resource两视图worker4673/4728、Artifact4771、RunResult4820。原始结果build/androidApp/outputs/container-qualification/export-sources-success；命令日志shared/build/diagnose-container-export-sources.log。仅此新增方法一次运行，先前成功用例未重跑；iCloud验证结束finally恢复，ps为R/Ss。本证据关闭已有三类source的捕获/消费/返回适配未验证项，不外推任意worker自行创建的冻结源、全部导出失败/取消、Host-only callable或完整步骤8。Resource fixture的current/original内容相同，本例只验证既有source内容与view等metadata的round-trip；不能据此证明底层view选择错误可被检出，不重复未修改的导入/归一化/视图选择矩阵。

非作者runtime_artifact_review（gpt-6-luna/xhigh，只读）复核此两处测试diff及原导出/source/Container链，无已确认阻断或本批源码缺陷；确认上述视图fixture边界，不追加未改底层的重复资格。作者自检核对真实贡献解析、源关闭先后及worker死亡后的首次读取，保持Operation本地、显式Container转发的既有边界。

**无插件身份的Host callable入口（2026-12-28）。** 原PluginRunCoordinator增加内部hostContainer(locale)，与带图入口共用同一个container/execute实现；公开Container接口不变。PhysicalRunDescriptor格式6将executionDomain与可空的插件domain分开；Host-only没有callerDeclaration、Feature、eligible/配置选择或伪造Operation，managementRevision为0，仍可携带已有冻结payload的精确内容事实。inputFacts验证Host-only的插件事实必须全空；插件路径仍从原StandardPreparationInput捕获并完整重建。原LocalRunMaterializer处理空输入，仍核验输入全集；Host-only不构造虚假的StandardPreparationInput。

原ContainerGraphCodec允许无PluginRuntimeSet，普通对象和KType统一classSource：已有模块给精确来源，否则只有hostLoader解析到同一Class才标记host，缺失插件图不能靠FQN替代。已知插件服务/reader解析仍需其实际冻结图，不新增全局实例表。worker在同一prepareAndroidContainerExecution中仅按domain是否存在决定是否准备插件runtime，后续对象图解码、协程、结果/异常与原终结owner共用，没有第二runner。Host-only的无服务图无需构造ContainerCapturedServiceOwner，原静态payload保留仍由codec与物理准备owner承担。

测试代码仍在bundled-plugins/diagnose：新增src/hostDebug/kotlin只被androidApp debug源集编入Host APK，确保待执行callable确为Host代码且worker可解析，不把插件DEX冒充Host；release不引入该测试代码，没有新模块或独立资格工程。真实Diagnose Operation接收该函数值并调用Host-only Container，launcher处断言domain/caller为空、Feature/输入全集为空、所有类型来源为host；worker验证Host自定义对象alias/cycle、不同PID，返回后确认worker已退出。同批另用直接传入的BoundWork实例suspend方法引用验证受载体格式改动影响的插件分支，不重跑旧例。

Mondrian b4541958/API36 Debug，hostCallableExecutesWithoutPluginIdentityOrInputs及boundSuspendMethodReferenceUsesFrozenPluginGraph，XML2026-12-28T03:05:10，2/0/0/0，34s；Host5597，Host-only worker5725、插件方法引用worker5672。原始结果build/androidApp/outputs/container-qualification/host-only-method-reference-success，日志shared/build/diagnose-container-host-only-method-reference.log。审查定位KType曾绕过Host Class身份核验，现与对象类型统一classSource；仅新增hostOnlyRejectsPluginKTypeBeforeLaunchingWorker验证真实插件BoundWork KType在Host-only捕获阶段给出具名错误且launcher未调用，XML03:07:02，1/0/0/0，20s；原始结果host-only-type-identity-success，日志diagnose-container-host-only-type-identity.log。成功两例未重跑，每次验证finally恢复iCloud，末次R/Ss。

作者自检沿无插件事实→空输入materialize→Host类解码→同一执行owner→worker死亡回传推演原链，并保留带图分支。非作者runtime_artifact_review（gpt-6-luna/xhigh，只读）确认KType finding已修复，无其他已确认阻断；仅审androidApp本批debug源集指针，未纳入其他构建WIP。

此处实现原步骤8的无插件身份入口，未承诺未提供材料的任意ClassLoader类型自动可达；第三方预编译函数来源、同图同名多版本以及完整取消/死亡/minified等剩余资格仍按原任务继续，gl-luo.5不关单。

**同图多版本与独立编译函数值（2026-12-28）。** 真实 Diagnose 的两个既有版本各自从精确 publication 创建 DiagnoseVersionCallable，导出已编译的 suspend 函数值；独立 diagnose-plan-provider 产物的普通 Operation 再导出第三个函数值。原 Host factory 创建实例后把三个值交给同一个 Container.execute，不新增 Container 编译插件、Serializable 要求、包装分发器或全局 Class 查找。新增测试只使用现有两个 bundled 项目；v2 archive 通过 AndroidTest 专用 assets 与现有打包任务交付，不进入产品默认安装清单。

新增实际链暴露冻结 PhysicalRunDescriptor 压缩后仍超 Binder parcel 的问题：原 AIDL byte[] descriptor 已原位替换为现成 RunExecutionInputParcel，只读 PFD 携带长度及摘要；Host 原 staging 写入并关闭，worker 原 endpoint 复制能力、核验 regular/read-only、长度、EOF、SHA-256，然后把核验后的字节交原 RunHostSession/PhysicalRunCarrierCodec。描述符和其他输入由同一 finally owner 关闭；只有实际进入 session.prepareExecution 才结束其借用计数。保留原 Binder 限制及材料输入全集核验，没有另建传输或加载链。既有 AIDL fixtures 机械适配字段类型，未把旧物理格式 fixture 标为重新通过。

Mondrian b4541958/API36 Debug，independentlyCompiledCallablesKeepBothVersionsAfterWithdrawal，XML2026-12-28T03:19:56，1/0/0/0；Host7876、worker7917。撤出可见 Feature 后，Host/worker 都确认两个 callable 同类名而不同 Class；图中保留两个精确来源，worker 分别晚读 one/two 资源并核验对应模块版本、不同内容摘要、私有捕获值的 alias/cycle；第三份 callable 来源为独立 provider 产物并在同一 worker 执行。日志 shared/build/diagnose-container-versioned-callables-descriptor-pfd.log（SUCCESS14s），原始结果 build/androidApp/outputs/container-qualification/versioned-independent-callables-success。此前夹具 catalog 错误及真实 descriptor-limit 失败均保留原日志/XML；只修正具名原因后重跑新增场景，未重复旧成功例。每次验证 finally 恢复 iCloud 同步，末次 S/Ss。

代码提交512ff45b。作者自检沿descriptor创建、只读PFD、worker复制核验、session借用及失败finally推演；非作者runtime_artifact_review（gpt-6-luna/xhigh，只读）对基线6838dd8e的限定差异审查，无本批阻断，确认PFD owner及预校验失败的借用关闭边界。

这证明当前 Kotlin/D8 的已存在 callable 类可跨独立编译产物与同图同名双版本执行；两份 Diagnose 版本复用同一编译输出并拥有不同资源/工件身份，不作为任意第三方编译器、混淆或不同字节码形态的普遍证明。Host 本例直接取精确 publication，不代替已有 caller A/B 选择资格。完整在途取消、worker 死亡、其他预编译形态以及 minified/API31/37 等原步骤8剩余门继续保留，gl-luo.5仍 in_progress。

**在途合作取消与实际 worker 死亡（2026-12-28）。** 原生产终结链未改。新增真实 Diagnose inFlightCancellationFinishesWorkerCleanupBeforeReturning：worker 先建立持续 Artifact observe，再发布可观察 PID；Host 对 execute 所在 Job cancelAndJoin，worker 的 finally 在 NonCancellable 中继续经原运输请求 Host ArtifactStore 并写入清理标记。Host 返回前核对标记 PID、任务取消与 worker 已退出，证明已开始 body 的合作取消能等清理完成，不只是预启动取消。

workerDeathReportsInfrastructureFailureAndReleasesRunSlot 在真实 worker 请求 Host 服务、记录 PID 后直接终止自身；Host 收到 RunInfrastructureFailure，死亡路径没有执行 finally 标记，同一个 Container/launcher 随后启动另一 worker 并成功访问原冻结服务。该例没有伪造 Binder death，也没有承诺死亡时执行插件 finally。它只覆盖当前时点的真实进程死亡，不替代传输中/存储提交中死亡的全部故障矩阵。

Mondrian b4541958/API36 Debug，XML2026-12-28T03:27:00，2/0/0/0，Host8469；死亡worker8569、随后成功worker8641、取消worker8686。日志shared/build/diagnose-container-termination-cancellation-death.log（SUCCESS26s），原始结果build/androidApp/outputs/container-qualification/termination-cancellation-death-success。作者及独立审查随后只收紧测试readiness为等待带结束符的完整PID记录，避免空文件或数字前缀竞态，并在自终止前显式核验PID不等于Host；两例成功证据已核验不同PID，仅补:bundled-plugins:diagnose:compileDebugKotlin（termination-complete-readiness-compile.log，SUCCESS1s），未重复已通过设备用例。iCloud均在finally恢复，末次S/Ss。原步骤8其他编译形态、minified/API门与尚未覆盖的终结故障时点继续保留，gl-luo.5不关单。

代码提交ff66bfbc。非作者runtime_artifact_review（gpt-6-luna/xhigh，只读）审相对ba1ce1cf的两文件差异，readiness数字前缀finding按完整记录条件修复后PASS；审查区分修正前设备行为证据和最终夹具编译证据，没有把后者写成重新真机通过。

**Minified Host 与真实 Diagnose（2026-12-28）。** 在原 androidApp AndroidTest 入口增加显式 `-PandroidTestBuildType=release`，Host fixture 从 Diagnose 的 hostDebug 原位改名为 hostTest；默认仍只进入 debug，显式 release 资格时进入受测 Host APK，普通 release 不包含该 fixture。测试引用通过 SDK 自带 TraceReferences 从 AndroidTest ALL 编译产物对 Host ALL 产物生成精确保留入口，允许混淆；原 AndroidTest R8 使用 Host mapping 重写引用。没有新增资格工程或整包 keep，不能把带 fixture／测试入口的受测 APK 等同于无测试入口的生产 APK。独立插件仍是实际 bundled D8 工件；本批验证 Host minified 与这些插件共存，不宣称插件本身经过额外 R8。

实际 release 暴露并修复原反射入口裁剪：Kryo 内建 Serializer 的公共构造函数、两个 KRPC 服务按接口名派生的生成 stub 与 Companion，以及 Log4j property 指定的 BasicContextSelector。生产保留规则放在既有 androidApp/proguard-rules.pro；业务类不因本批新增整包保留。测试 runner 的可选桌面／隐藏 Android API 缺失只在 TraceReferences 中降为 warning；实际 R8 不作 blanket dontwarn，androidTest 的 javac enum 警告精确限于测试规则。

Mondrian b4541958/API36，三个原 Diagnose 用例 hostCallableExecutesWithoutPluginIdentityOrInputs、independentlyCompiledCallablesKeepBothVersionsAfterWithdrawal、capturedServicesKeepOriginalGenerationsAndResourceSnapshot，XML2026-12-28T03:50:58，3/0/0/0。Host10436；三个 worker 分别10493、10464、10522。覆盖 Host 自定义捕获图、同图同名双版本及独立 provider 函数、逻辑撤出后的晚读取，以及原 Settings/Storage 数据代与删除后的 Resource 快照。mapping 中 Host callable→o71、closure→n71、Kryo ObjectArraySerializer→k21，证明不是关闭混淆后通过。日志 shared/build/diagnose-container-release-reflection-roots.log（SUCCESS53s），原始结果 build/androidApp/outputs/container-qualification/release-host-types-services-success；首次实际反射失败及 runner 根缺失结果分别保留于 release-runtime-reflection-failure 和 release-runner-tracing-failure。

代码提交5a774584。作者自检核对生成 keep 仅进入显式 release 测试 variant、普通 release 不包含 fixture，以及跨 APK mapping 与实际业务混淆。非作者 runtime_artifact_review（gpt-6-luna/xhigh，只读）审查构建接线及生产反射规则无阻断；先前对测试 APK 未应用 mapping 的疑问已由实际 configuration 与三例设备执行关闭。

iCloud 在每次验证 finally 恢复，末次 R/Ss；本轮同时确认重复 class 的 dataless 占位会在暂停同步后卡住 Gradle 读取，已终止该次构建并恢复同步后按原脚本清理，未宣称修复系统同步机制。三例通过后不重跑已有 Debug 资格。步骤8的其他编译形态、API31/37及未覆盖故障时点仍未完成，gl-luo.5 保持 in_progress。

**返回映射失败与业务异常来源（2026-12-28）。** 真实 Diagnose 新增两例。resultEncodingFailureKeepsSideEffectsAndReleasesRunSlot 在 worker 写入一次实际 Storage 副作用后返回未捕获动态类的 KType；现有类型来源核验使结果编码失败，Host 收到 RunInfrastructureFailure，副作用仍恰好一份、原 worker 已退出，同一 Container 随后能正常执行。此例不新增类型禁令，也不把未支持的动态类算成通用映射成功。

bodyFailureKeepsOriginAndFallsBackWhenItsFieldsCannotTransfer 先由业务主动抛 RunInfrastructureFailure，核对原消息/类型/远端堆栈；再分别抛含动态 Proxy 与该动态类 KType 的异常，覆盖 Host 无法解码和 worker 无法编码异常对象两条实际路径。首次执行发现原 PluginRunSnapshot.THREW 调用通用结果 decode 包装，导致 Host 解码失败将业务异常错误改判为基础设施失败；现原位改成具体 Throwable 还原失败即使用已有 RemoteExecutionException，保留远端类型、消息与堆栈。RETURNED 解码失败继续是基础设施失败，原执行、传输与 owner 链未另建。Diagnose 只增加 compileOnly Kotlin reflect 使用 Host 既有库。

代码提交f3c84f1e。非作者runtime_artifact_review（gpt-6-luna/xhigh，只读）审查本批四文件无阻断，未另跑测试。作者自检确认业务来源由 worker THREW envelope 保留，RETURNED 失败分类不变；原 handle/codec/service owner 的终结位置未移，不新增运行链或失败重试。

Mondrian b4541958/API36 Debug，XML2026-12-28T03:57:21，2/0/0/0，Host11593；结果编码失败worker11634、后续成功11726；业务同名异常11787、解码回退11816、编码回退11843。日志 shared/build/diagnose-container-result-failure-fallback.log（SUCCESS35s），原始结果 build/androidApp/outputs/container-qualification/result-failure-boundaries-success；初次反例保留 result-failure-boundaries-initial。iCloud 在 finally 恢复，末次R/Ss。本批只运行两个新增用例，不重跑先前 release 或其他 Debug 场景；步骤8其余编译形态/API及终结故障时点继续保留，gl-luo.5不关单。

**普通 Function0 与返回值形态（2026-12-28）。** 代码5ec0fc2b在原 Diagnose 与独立 diagnose-plan-provider 中新增 ordinaryFunctionValuesKeepGenericResultsAndIsolateCaptureMutations。调用者直接将已有普通 `() -> R` 变量传给 `Container.execute`，Kotlin 执行现成 suspend conversion，无手工 dispatcher、Serializable、Container 编译插件或强制 `-Xlambdas=class`。Host 先捕获独立 publication 导出的普通函数，再逻辑撤出两个 Feature，后续仍执行被冻结图中的函数与 Context。

真实返回 `Map<String,List<Any?>>` 验证整数/字符串/null/Node 混合、Node alias 与副本身份；worker 修改捕获 Node 后，返回副本反映修改，Host 原对象仍保持自环。独立 provider 函数检查自己的 artifact/内容摘要与 worker PID；普通 nullable 函数在 worker 内核对不同 PID 后返回 null。`javap -p -c` 对 provider compileReleaseKotlin 的 DiagnoseIndependentCallable.class 显示 captureOrdinary 在25字节处为 invokedynamic；现有 D8 roots/dex-0/classes.dex 包含 DiagnoseIndependentCallable__Implementation$$ExternalSyntheticLambda0。此证据限当前 Android Kotlin→D8 形态，不声称标准 JVM 运行时 hidden lambda、所有第三方编译器或所有预编译外部产物均已支持；Container 生产实现本批未改。

Mondrian b4541958/API36 Debug，XML2026-12-28T04:02:25，1/0/0/0，Host12356；本插件普通函数worker12388、独立provider12422、nullable12470。日志 shared/build/diagnose-container-ordinary-callables.log（SUCCESS24s），原始结果 build/androidApp/outputs/container-qualification/ordinary-callables-success。作者自检核对真实 Function0 传入及撤出时点；非作者runtime_artifact_review（gpt-6-luna/xhigh，只读）读取XML并审三文件差异，无阻断。只运行新增一例，iCloud finally恢复，末次R/Ss。原步骤8其余API/编译形态与故障点继续保留，gl-luo.5不关单。

**Artifact 部分传输中取消（2026-12-28）。** 代码38abb3b5在原 Diagnose 新增 cancellingPartialArtifactUploadClosesSourceWithoutPublishing。worker reader 先返回一块8KiB，原 Host ingest 接收后才进入第二次 read 并发布完整 PID readiness；reader 用当前 worker coroutineContext.ensureActive 合作等待。Host 看见此时点后 cancelAndJoin，核对 source.close 恰好一次、原 ArtifactStore 无对应发布、worker 已退出。同一 Container 后续用 package snapshot 成功 ingest/observe/delete，证明该取消没有占住执行位置或阻塞原存储后续写入。

生产 owner/transport 未改；实际路径是 worker adapter 的 use 关闭源，NonCancellable 请求 Host artifact.finish(false)，原存储结束未完成输入。此例不声称强制中断任意阻塞 native/read，也不等于传输中硬死亡、所有磁盘回收或全部终结矩阵。作者自检沿首块接收→readiness→取消→源关闭/Host终结→下一run核对；非作者runtime_artifact_review（gpt-6-luna/xhigh，只读）读取XML并审两文件，无阻断。

Mondrian b4541958/API36 Debug，XML2026-12-28T04:06:44，1/0/0/0，Host12873；取消worker12906、后续成功12941。日志 shared/build/diagnose-container-partial-upload-cancellation.log（SUCCESS24s），原始结果 build/androidApp/outputs/container-qualification/partial-upload-cancellation-success。只运行新增一例，iCloud finally恢复，末次R/Ss。同期 adb/getprop 确认可连接真机只有 Mondrian API36 与 A301SO API35（A301SO两条mDNS记录为同一设备），不满足原API31/37门；已询问可用设备，未降低门槛或因此跳过步骤8其他工作，gl-luo.5仍in_progress。

**Artifact 部分传输中硬死亡（2026-12-28）。** 原 Diagnose 新增 workerDeathDuringArtifactUploadDoesNotPublishAndReleasesStore。worker reader 返回首块后，第二次 read 在已核 PID 不等于 Host 的前提下记录 PID 并自 SIGKILL，不发送 EOF、不执行 source.close。Host 收到 RunInfrastructureFailure，原 kind 无已发布 Artifact、worker PID 已消失；同一 Container 的新 worker 再从 package snapshot 成功 ingest/observe/delete，证明断链后未完成 Host 输入得到终结且原 store 可继续。

代码提交ffde645c。非作者runtime_artifact_review（gpt-6-luna/xhigh，只读）读取XML并审两文件，无阻断。本批没有生产修改，也没有重跑合作取消。作者自检核对首块 artifact.chunk 返回与第二read的先后、真实死亡而非伪造terminal、后续写入仍使用同一captured store；证明边界是无发布/可继续及具体PID退出，不声称所有临时文件或全部对象已物理回收。

Mondrian b4541958/API36 Debug，XML2026-12-28T04:10:08，1/0/0/0，Host13294；死亡worker13327、后续成功13360。日志 shared/build/diagnose-container-partial-upload-death.log（SUCCESS24s），原始结果 build/androidApp/outputs/container-qualification/partial-upload-death-success。iCloud finally恢复，末次S/Ss。API31/37等尚未具备的门仍保留，gl-luo.5未关单。

**捕获与返回值。** 普通业务值按消息对象图传值，成熟库处理字段/集合/多态/引用关系，不要求作者DTO或无参构造。可变数据在execute接纳并编码时形成快照，调用者负责避免编码期间并发写造成不一致；同一消息内的别名/环应保持，跨进程不自动共享堆，也不自动回写captured var或集合。显式return负责把变化带回来。不能为省捕获而把有副作用的getter从目标端偷偷提前到Host执行。

PluginContext、SDK返回的Operation句柄等具有已知执行身份的对象，使用内建适配转为冻结身份并在worker重绑定；不复制Host容器、DS实例或Compose状态。重绑定得到目标环境实例，原对象私有可变状态不随之迁移；若业务要迁移状态，应按普通数据或具名资源合同显式传递。普通嵌套对象里的这些句柄也要由serializer适配识别，不只检查顶层捕获。Host暴露的其他服务采用已知身份适配；任意第三方对象不能仅因是接口就当可重绑定服务。

ResourceRef/ArtifactRef按现有精确revision冻结/交付，FD/共享内存按平台成熟句柄机制，JNI/JNA裸地址不伪装成另一进程有效指针。普通可复制对象图可免注解，外部资源的身份/所有权仍需对应适配；没有适配时返回具名捕获路径诊断，是能力缺口而非所有lambda的全局禁令。返回值遵循同样规则：普通值重建，服务/资源返回需明确适配，不能让worker退出后留下看似可用的远端对象。没有证明完整映射前不宣称任意对象图已经可用。

**结果、异常与生命周期。** execute直接返回R；若body主动返回OperationOutcome<T>则原样返回，不嵌套或自动制造业务终态/副作用状态。body抛出的可还原异常按其类型交付；不可还原的Throwable用具名RemoteExecutionException保留远端类型/消息/堆栈，区别于启动/代码定位/编码/worker死亡等RunInfrastructureFailure。结果编码失败在body已经执行后仍是基础设施失败，不意味着没有副作用，不自动重试。取消向worker结构化任务发送合作取消，finally在目标执行；不能承诺阻塞native立即退出或进程死亡时finally已执行。接纳、在途工作、清理及保留继续由执行owner负责，代码/数据必须保留至真正终结。

异常envelope保留body failure / infrastructure failure / cancellation来源，不能仅凭重建后的Throwable类分类；body自行抛RunInfrastructureFailure仍属body异常。调用方取消与worker返回竞态由既有执行owner仲裁唯一对外交付，取消不证明body未执行或无副作用；等待方已取消仍须收集worker完成/资源终结事实，不丢清理责任。§9验收包含这两个反例。

**Attack集成也要同步简化。** Container泛化后，AttackDefinition不再强制operation:OperationRef，AttackSession不再强制为传输定义Q/getQ。候选公开形式为AttackDefinition<R>.open(context):AttackSession<R>及AttackSession<R>.execute(container):R、onResult(result:R)。业务preparation字段留在session中，需资源选择时继续保留onResourceSelected等业务入口；UI类型及Host结果交接同批跟进，不保留一个强制root属性迫使作者在别处补ScanRun。Host点击运行才提供Container，仍不放入PluginContext；原业务选择以Attack/session执行身份绑定，不依赖某个Operation作为唯一root。worker普通应用代码也可独立运行，未调用插件服务的lambda不必人为创建Operation或EP。此处是用户指定的新合同，不能声称现有Attack/UI API已经实现。

**无注解对象图序列化选型。** 推荐以Kryo 5.7.1作为首选资格候选，使用成熟FieldSerializer/引用跟踪/Objenesis策略；不自研通用字段codec、对象分配器或对象图协议。代码生成解决closure运输，Kryo只处理生成捕获载体和普通对象数据；其ClosureSerializer不承担Android lambda迁移。具体Android data class、无参缺失、final val及R8行为必须实测，Java支持不等于项目Android门通过。

| 方案 | 当前一手证据与覆盖 | 对本需求的结论 |
| --- | --- | --- |
| Kryo 5.7.1 | 成熟自动对象图，引用/循环，public Class→ID注册及Objenesis实例策略；发布仍活跃 | 首选资格；无注解对象/无参缺失最贴近需求。Android反射路径、final字段、混淆及JDK模块访问需具体验证，不能把库能力当全部目标类型已通过 |
| Apache Fory 1.7.8 | 固定发行文档明确Android API26+，有release-minified仪器测试；Android禁runtime codegen和lambda/SerializedLambda，Kotlin推荐注解KSP schema路径 | 有真实Android支持，不沿用旧Fury不支持结论；其Android对象模型/无注解不可变Kotlin覆盖与native双类空间仍有缺口，暂不取代首选 |
| FST | 自动对象图但维护/现代Android与JDK证据弱于前两者 | 不作为新系统默认；不为省注解引入更多平台补丁 |
| Gson / Jackson / Moshi反射方案 | 普通值对象可免部分注解；语义主要是JSON数据映射 | 可用于普通数据配置，不作为保留循环/别名/运行时具体类型的通用捕获图默认；Kotlin/多态常需适配 |
| Java Serialization / kotlinx.serialization默认路径 | Serializable接口或注解/serializer要求；Java lambda还受Android限制 | 不要求作者采用，不作为任意lambda传输合同 |

序列化实例按执行类空间配置，启用引用跟踪，固定codec版本/选项。两端类型表使用精确工件/revision+类身份关联public register(Class,id)，不能仅按FQN或注册顺序；同对象图中两个不同bundle的同FQN Class必须分配不同ID。动态实际类型在执行消息类型表中与精确工件对齐，类加载仍走同次冻结的精确依赖与类型来源图，不扫描任意邻居。复用成熟registry扩展点，不自研第二模块解析器；若首选库public API无法承接该图，回选型而非静默串类。序列化对象池必须随会话释放，不能把bundle ClassLoader留在全局缓存。

Kryo引用跟踪默认关闭，集成必须显式开启；Objenesis回退分配可绕过构造器/init，不承诺重新运行Kotlin构造逻辑。类型发现通过成熟ClassResolver/registration公开扩展点在图遍历时登记，单次编码缓冲后附精确类型表，worker先装载表内冻结类型再解码；不让作者列出全部动态类型，也不为发现类型自研第二套反射图遍历。返回图同样处理，结果类型所需工件保留至接收端对象所属owner释放。Fory native注册存在名称冲突检查，不能仅分配不同数字ID就声称支持同FQN双Class；public namespace/name注册需另外验证。

Reflection/Objenesis等JVM技巧是可接受的实现手段，不因“hack”一概禁止；它们省去普通类型注解，却不能保存跨进程地址/线程状态。运行时字节码生成在Android不是默认路径。R8保留规则和生成入口、捕获字段、反射业务类型的对应关系由构建适配提供并在release工件验证，不让每个作者维护大段keep规则，也不承诺动态未知第三方类型无需任何保留元数据。

**本地Kotlin签名与Container映射分离（用户最新要求）。** 普通本地Operation尽量保持完整Kotlin方法表达：零/多参数、普通或suspend、Unit/可空/任意可见返回类型、重载、默认参数、vararg、泛型方法及泛型合同、扩展接收者和工具链支持的context parameters。回调、Flow及native对象不要求可序列化，不统一包装Request/OperationOutcome，不经过OperationValue。这里是支持目标而非现已编译通过；泛型擦除、value class装箱、默认参数桥接、继承/重载和suspend ABI须逐项资格。reified inline依赖调用点内联，不能冒称普通虚方法服务支持；Kotlin自身可见性、继承及JVM签名规则仍适用。

跨进程参数/返回值映射、编码、资源交付和解码全部归Container边界；可由构建工具生成边界适配，但不能由本地Operation可编码性决定本地合同是否合法。Container.execute { ... }由工具生成捕获和原R映射，作者无需参数DTO或物理入口类；返回映射不得把进程中断伪造为业务结果。普通本地方法即使无法传输也合法；只有显式Container执行时报告捕获/返回边界能力不足。回调/指针跨进程需要明确协议，不能透明复制。动态脚本引擎的表达限制同样不倒灌到全部本地接口。

生成器逐项重判（源码LSPrivilegeOperationProcessor的当前检查是实现证据，不是需求）：

| 旧检查/机制 | 新判定及保留边界 |
| --- | --- |
| 泛型方法、泛型合同一律拒绝 | 解除产品禁令；保留类型参数/上界/variance，不能把擦除后的同Class误当不同泛型实例选择已解决；类型与绑定身份另验 |
| context parameters一律拒绝 | 按项目Kotlin工具链及生成桥能力支持，显式传递调用上下文，不映射为thread-local caller或隐式DS服务 |
| 合同必须top-level | 允许具名且可访问的嵌套合同；inner类若需外部实例必须有明确来源，不隐式构造outer |
| 每合同恰好一个Contribution/factory | 改为允许多候选；运行按caller/domain精确选择，MULTIPLE保留全部；不能按编译扫描顺序挑一个 |
| 构造/factory仅无参或PluginContext | 扩展到可明确映射的服务依赖；primitive业务值和多点选择不猜；作者factory结果仍由限定发布适配管理 |
| factory返回声明必须与合同名称字符串完全相等 | 以类型可赋值及泛型兼容判定；不能因名称不同拒绝合法子类型，也不跳过真实类型检查 |
| contract identity/shape兼容 | 保留同ID同shape结构兼容、有效统一合同空间同ID不同shape冲突；精确类型来源和实际可赋值性另验Class身份，不相互替代 |
| 单参数+OperationOutcome及可编码类型 | 当前仅toTransportModel的适配条件；不得提升为本地Operation限制，映射职责迁至Container |
| public/唯一身份/实际实例来源 | 保留跨插件可访问性、无歧义身份及实例来源；局部/匿名不可寻址对象不因“完整Kotlin”自动成为发布合同 |

返回对象按普通引用关系和实际使用延续寿命。Flow由调用者的收集scope管理，回调由持有/注册者管理；普通冷Flow的创建、稍后收集不再经过Operation关闭准入。涉及后台任务或native句柄的具名能力仍遵守其外部资源owner合同，不能只用方法返回或对象GC推断物理终结，也不因此禁止这些Kotlin类型或自动包装返回对象。V1检查实际签名与构造交付，V3检查多实现/工厂与完整集合，V4检查引用仍在时继续使用和真实资源终结；不再要求冷Flow因创建时是否被接纳而拒绝收集。V5保留本地调用不编码、Container显式映射。默认参数由Kotlin语义处理，不丢失参数名/默认行为，不发明远端缺省规则。

**维护取舍。** 选择“保持简单SDK + 限定声明/构造适配 + Host固定图与Android加载器”。Host负责从精确工件及业务绑定生成、核验并冻结依赖和类型来源图；Android加载器负责执行类、资源与native路由，生成factory仅执行已确定的构造与注入。普通class不由统一holder持有；无实例缓存的构造适配、必要身份代理及边界metadata保留，删除普通方法关闭准入代理。不保留高级DS运行通道，不把模块连接、共享类型或材料寿命归给Koin。

### 5. Android固定图加载与统一管理描述

原SDK、安装器、声明目录和准备链改读§2统一描述；原Manager、固定图loader、选择／copy／retention、Context和worker承担原职责。OSGi ID、Resource、Filter、FeatureService退出默认运行必需层。普通JAR manifest和AAR AndroidManifest等可作输入或保留bytes，不是第二插件业务权威，不承诺执行未知DS/OSGi动态语义。

**远程分发。** 原签名freshness文档扩成直接catalog：保留schemaVersion、repositoryId、generation、issuedAt、expiresAt，直接携带精确发布身份、URL集合、长度、最终归档摘要及多单元候选的描述身份。成熟JSON编解码替代XML／Feature关系，不自研Maven resolver。沿用keyId/signature及局部JCA provider，对原catalog bytes签验；保留固定key、过期、防回退、同generation异内容拒绝，解析后在原事务重核配置revision及完成时效。缓存原bytes及签名并在重开复验；失败保留前份缓存，stale不授权ticket。原transport、取消／长度／摘要、staging与原子安装不变。多位置保留，ticket固定已验证位置；不新增自动镜像重试、传递下载或全局signer限制。

下载后先核候选发布身份、描述与归档内容，再变更管理状态；P1只恢复精确P1撤出，不恢复同包P2、不自动启用或改caller绑定。replaceFrom保留原from/to原子规则。内容有效但origin缺失／损坏仍保留内容并诊断，不伪造来源；自动更新拒绝，显式安装遵守原权限、降级及来源规则。版本比较用现有ComparableVersion；同坐标/相等版本不合并不同内容。catalog只做发现下载，不复制完整业务声明或作为加载图权威；外层ZIP完成后才生成索引，禁止摘要自引用。

现有显式分发闭包和精确候选安装保持，不借换索引新增自动Maven依赖获取。新增成本是catalog schema／编解码和身份适配；原信任、缓存、下载、安装事务不能算可删收益。无第三方OSGi Repository互操作需求，不预留双轨；以后真实外部来源再评边界适配。

**历史范围。** 被取代的repository.xml＋freshness、Feature Resource→ZIP Resource、Woodstox/Felix StaxParser资格只证明旧路径；API31既有密码库及政策仍复用，新编码链需原仓库消费者验证。以下准备／管理实施记录中的Feature/bundle是当前代码沿革命名，目标输入和身份以§2为准，所有权和失败责任保持。

**步骤5准备工件与provider元数据消费。** StandardPreparationInput之后先接真实输入所有权，不把空close或无删除消费者的计数视作保留。AndroidProviderPreparation构造无文件/loader副作用，caller先取得handle；取得输入和启动provider是两个明确交接阶段。首个私有根及child路径在创建前归该attempt登记，只有实际创建成功的路径才允许清理；部分创建/清理失败仍由caller持有的handle承接，不能因prepare抛异常丢失owner。Manager在原事务中只按捕获eligible集合复制精确归档，核副本长度/摘要、实际Feature ID与原JSON bytes，再从固定副本抽取并核bundle长度/摘要，不回读live E/W重选。runtime仅使用私有根内只读工件；原安装路径以后变化不影响该准备结果。此类副本是实际执行输入，不承担安装回滚或第二工件store。

同物理bundle只有一个materialized child；每项retainedInputs只持有并删除本child的独立source文件/子目录，不删除同摘要共享归档、兄弟项或父根。父attempt先登记整个child子树，再调用现有materializer，覆盖其失败catch中可能只作为suppressed报告的部分清理。父根和共享归档最后由attempt清理，不另加通用lease/refcount层。SCR/ConfigAdmin平台依赖及其APK staging退出本目标。固定实际bytes/摘要与来源，不按文件名推断、不伪造Feature、不在运行时选最新版。

按§2生成并核验固定访问图，不启动AndroidFelixRuntime或AndroidComponentServices。预期publication全集来自同一次capture的已核验声明目录，逐精确Feature安装、代码工件内容身份及publication认领，不按FQN合并或取前N项。沿已有definitionProvider字段从其所属精确代码节点加载生成入口，核生成入口的定义归属、零参构造和PluginDefinitionProvider接口Class同一性；contract/product/dependency Class按实际精确类型来源核验，共享API不要求由实现节点定义。仅构造无业务状态的生成metadata入口并读声明Class/dependencies，不调用definition(input)、factory lookup/create或业务factory，不创建SDK Context。入口缺失、重复、不可加载、类型不符或目录与bytes不一致均具名诊断；未知目录不当已知空集合。不新增registry、全局扫描、Activator或按类名猜入口。元数据实例/反射事实仅归准备handle及其交付图，不进入应用级强缓存。直接生成入口必须为无静态业务状态的零参metadata类型，其初始化/构造不得调用作者factory、object getter或业务构造器；不能用运行factory来确认产品Class。这是新目标，不是既有DS资格已证明。

**步骤5元数据到冻结业务路由的有限接线。** 在上述provider metadata准备之后，从同一个StandardPreparationInput及其已核验的完整metadata生成内部不可变`StandardBindingPlan`；只翻译业务选择，不调用definition/create、不创建Context，不另建模块求解器或递归DI。计划保留捕获domain/revision、精确caller publication、候选/选择来源、每publication的构造依赖与动态Operation/EP路由，以及具名未决诊断。publication身份使用精确Feature安装、bundle ID/摘要、声明kind/id/type及上文publicationId（现存componentName原值）；一个publication作为provider caller时，以它自身身份建立路由，不继承root caller配置。共用物理bundle不抹掉Feature/publication归属；无法唯一归属的候选须报告歧义。当前仅有root callerConfiguration，没有provider独立配置持久字段，计划不复制root配置给其他provider，也不宣称已完成其配置交付。

选择先核静态业务合同，再核实际Class：候选适用性沿捕获executionDomain与原业务声明判断，domains仅为声明适用事实；函数保留逐callable事实，不将并集替代各自声明，也不据此新增普通方法授权、逐方法拦截或关闭代理。从captured eligible目录关联operation声明、contribution的contract引用和extension-point声明，按合同kind/ID及所声明type定位有效合同空间；外部合同引用不凭空补成重复声明，shape取同源已核验投影，不用component/实现版本或FQN替代合同身份。需统一空间内同ID不同精确shape为`ContractShapeConflict`。缺失/UNAVAILABLE shape或不可解释目录保留`ContractMetadataUnavailable`及具体原因，仅表示相应兼容路径尚未获证；public property、泛型、context、extension、value-class等因当前ContractShapeFacts投影缺口而未获精确shape，不表示其合同/签名非法，也不据此关闭整个准备。确需跨实现兼容证明的消费链须局部保留未完成并修正投影；不能用Class可赋值、静默放行或跳过该项代替shape证明，未涉及该兼容路径的本地目标不因此新增禁令。相同shape的不同publication仍是不同候选。构造metadata中的contract Class须通过其owner图中实际Class关联上述合同事实；无法确定对应合同为具名依赖诊断，不猜一个同名类型。业务候选集确定后才按允许的默认政策作选择，再核requester图中Class与选定serviceType可赋值及精确类型路由；Class不兼容为`ClassSpaceMismatch`，不能先按当前wire/Class过滤到只剩一项而偷偷代替业务选择。

无override时，Operation唯一适用候选记录默认选择，多候选为`AmbiguousOperation`，缺失为`MissingOperation`；EP MULTIPLE固定完整适用贡献集合（已知零贡献为合法空集合），SINGLE多候选为`AmbiguousExtensionSelection`、缺失为`MissingExtensionSelection`。集合顺序只用于可重现记录，不按ranking、发现先后或first缩减成员；任一选中成员不兼容就保留整项失败，不静默丢弃。同合同/shape的v1/v2无override仍有两个候选并报告歧义，即使当前类路由只可赋值其中一版。StandardDomainRecord尚无逐caller override字段，本批不新增或伪称已有显式多版本选择；后继提供精确选择后仍须独立核Class，同bundle多caller的具体类canonical身份缺口不由本计划解决。

必需构造参数按provider.dependencies的parameter生成精确dependencyKey；带point的集合参数按同一EP政策生成collectionKeys，并核point与成员合同。计划保留各publication的构造可用状态；选中根及实际请求创建的provider，其必需构造边缺失、歧义或不兼容必须在该对象构造前具名拒绝，不交付半实例、不换候选。动态resolve/extensions不能从body可靠推断使用情况，故为每个provider caller投影可见业务路由全集及未决查询诊断；未使用动态查询的缺失/歧义不升级为整个准备失败，实际查询该项时按已冻结诊断拒绝，不读live registry重选。未选候选自身的构造诊断也不阻断无关根。计划不提前创建依赖或执行factory，不把这些路由投影扩成第二个DI graph solver。

历史DS资格（仅沿革，新链不复用其PASS）：原AndroidScanAggregationDeviceTest曾按以下方式接线：正常安装/capture/provider metadata后计算plan，用其精确provider关联、dependencyKeys/collectionKeys及每provider的operations/extensions生成既有OsgiDefinitionBinding，删除原手填边和重复来源的路由表，再执行已有typed caller与两次过滤业务断言。这样计算错误会实际改变创建/调用结果，不能仅在另一份硬编码路由旁断言plan相等。可暂保留该资格已有且明确标识的旧SDK测试Context身份，不将其映射成标准Feature、不宣称产品Context/公共身份已接通。少量直接算法场景仅验证业务歧义不得被wire掩盖、shape冲突与MULTIPLE不得丢成员这三类真实风险，不重复Android scan或无改动矩阵。本批不改变caller-owned普通对象、metadata handle close或真实工件owner合同；标准Context身份/旧bootstrap编译闭包、实例交付前owner转移仍是后继条件。

**固定图执行与材料转移。** 旧Connect在framework STOPPED后首次资源读取失败的API31实验只证明原live wiring不能当作持久对象路径。新图完全由capture及精确投影生成，交付后不持Bundle/Wiring/Connector或回读实时registry；所有节点统一发布，缺节点/来源冲突不得放出半图。循环依赖先建齐节点再发布，不能递归创建同一内容的两份loader。class、resource、native查找都只用图及其受控材料。

普通对象交付前，材料删除权由准备handle单向转移给实际loader/调用者图可保持可达的token；transfer与close互斥，close先开始则不得交付，转移成功后旧handle不能删材料。无Context对象也由loader图保留token。清理状态只持owned路径与失败进度，不反向持loader、factory索引、Context或业务对象；否则对象已释放仍可能永久保活。准备失败由原handle重试清理，不能丢owner；实际worker/native/线程等仍按真实终结合同保持材料，不能由GC或准备结束推断物理停止。

**步骤5真实标准Context与普通对象交付。** 公共PluginIdentity收口为`feature: org.osgi.service.feature.ID`与`archiveSha256`，ModuleIdentity为`plugin`、`artifact: ID`与`contentSha256`；ExactExtensionRef及PluginResourceRef以ModuleIdentity作为唯一来源，再附点/贡献ID或resourceId，不重复保存可分歧的plugin/module身份。Feature、归档、bundle及内容事实直接取同一capture/plan，Host核成员关系；不伪造Long、不公开Legacy/Feature双身份。SDK只公开依赖Feature API，Host通过共享API节点提供同一Class；旧stable/shortcut及toPackageIdentity回转不从标准ID猜旧包，保留独立数据合同坐标的用途，不把它重新当安装身份。

**新增公开配置读取细化。** PluginContext增加`configuration: JsonObject`，提升SDK已有JSON依赖为正式公开依赖；Context内部保存规范输入的受控副本，读取不暴露可改写原快照的嵌套容器。原StandardDomainRecord的root-only callerConfiguration替换为单一精确publication→配置map，root与其他provider使用同一权威，不并存两份根配置；同一ActivationStore记录、revision/CAS和capture事务承接，不新建配置store。配置只能按该publication的精确Feature/bundle/component身份取得，缺项取自己的空配置，不能继承root值。它是本次绑定的不可变输入；settings仍是可变DataStore用户状态，不能把构造时读取的实时preferences伪称冻结配置，也不在管理更新后改写旧图的configuration或路由。

生产Context factory复用OsgiPluginContext及caller-private factory：operations/extensions取每provider的plan；storage复用已有路径校验和实际文件实现，标准Feature/bundle family组织持久数据，精确内容组织cache/临时材料，不把旧manifest目录冒充标准身份；resourceLibrary复用FileResourceLibrary的原bytes/revision合同；settings复用Android MultiProcessDataStoreFactory/Preferences serializer，以实际标准作用域路径复用基础设施实例，其缓存不得持Context/factory图/业务产物。标准新目录的普通preferences真实读写与已声明schema/default/migration分开，已有schema数据不得在缺少解释时当普通新文件覆盖，后继迁移不冒称已完成。localization复用真实locale source与标准内容catalog，files从实际Feature文件用途/目标事实打开固定内容；明确无声明按原Missing结果返回，未知事实保留诊断，不能用匿名stub或假空目录代替。logger复用Log4j上下文封装，记录标准身份/内容/domain；普通Context不沿旧PluginContextScope、ScopedPreferencesDataStore或run-close日志门使对象失效。数据基础服务可长寿命持自己的路径/store/scope，不能因此反向保存普通业务图。

**files/localization的标准内容来源细化。** 当前ResourceModel(id/path/mediaType)、I18nBundleModel(namespace/locale/path/default)及PluginFilesImpl/PluginLocalizationImpl均由LoadedPluginModule旧manifest提供，正常AndroidPluginFeatureTask目前只输出lsprivilege.declarations，scan现只有各bundle的about.txt；不能据此假称已有标准资源用途schema。本批新增小型`lsprivilege.content` OPTIONAL JSON Feature扩展，仅承载文件/语言bundle用途，不重复Operation/EP/Contribution注册或嵌入整个旧Data系统。每bundle的唯一可重建投影为`META-INF/lsprivilege/content.json`，v1字段为`schemaVersion`、`files: [{id,kind,path,mediaType?}]`与`localization: [{namespace,locale,path,default}]`；kind由file/directory用途声明产生并核对最终entry/prefix，entry长度/摘要取最终受验证内容，不由用途记录取代Repository工件身份。path为该bundle内规范相对entry/prefix，目录child规则、mediaType、locale canonicalization/fallback沿已有服务语义；Host只按实际owning bundle读取，不能被同名import资源替换。

作者源头是正常androidPlugin下新增可选content Gradle声明，例如file(id="about",path="example/scan/owner/about.txt",mediaType="text/plain")及localization(namespace="example.scan.owner",locale="en",path="example/scan/owner/i18n/en.properties",default=true)，无需手写两个JSON。该语义不能从任意文件名可靠猜出，故明确是新增的可选用途声明负担，替代旧resources/i18n用途输入；普通只发布代码的作者不必填写，也不限制公开ClassLoader/文件访问。producer从这一个输入生成bundle投影，经正常bnd/D8保留；FeatureTask从最终DEX JAR读投影，按真实bundle ID包装`{schemaVersion:1,bundles:[{id,projection}]}`，由FeatureService写标准扩展。所有SDK producer即使无用途也生成明确空投影；外部bundle缺投影为不可确认，不能当已知零用途。Host只维护一份content schema解码，仿现有declarations的JSON tree同源核对Feature副本与已验证bundle投影；已知v1空列表/不存在ID才返回MissingResource/MissingNamespace，缺失、未知版本及副本不符分别保留目录诊断，实际查询为带原因LoadFailure，不改标准安装有效性或让未使用服务阻断Context。scan-owner复用现有about.txt，另加正常en.properties（scan.title=Scan Owner）；同一生产owner Context须正向open("about")得到真实metadata/bytes，openBundle("example.scan.owner","en")读取真实语言内容，并保留fallback与未知/无声明区别，不能以全部Missing或测试自行直读ZIP代替调用生产Context服务。

AndroidStandardPluginHost成为AppContainer的真实组合入口，复用同一PluginManager与标准安装/管理状态，提供`prepareCaller(domainId, expectedRevision)`返回调用者先持有的准备handle，再由其`createCaller()`返回普通对象；不把业务对象存进应用级state。实际链为capture→copies→生成核验精确图→metadata/plan→生产Context/definitions→必要metadata结束与材料删除权转移→factory创建/普通caller交付。AppContainer.refreshPlugins现有previous.close→旧bootstrap.open替换为同一Manager的refreshManagement快照读取，管理state不持已交付图，refresh不得close、stop或重建旧对象所需图；AppContainer不再自动调用旧AndroidPluginHostBootstrap的.glplugin/installBundled/buildRuntime链；其旧PluginRuntimeSet/PluginRunRuntime→PluginRuntimeContextFactory/ScopedPluginContext→toApiIdentity实例化和旧SDK引用制造必须随新入口接通退役，不能伪ID、source排除、throw/TODO或测试fixture维持假生产入口。只做组合根与旧运行入口必要退役，不重做UI；UiCompositionOwner/RunPage现有PluginRunPanel调用点消费真实管理状态，标准Run/Attack面板适配尚未接入时明确呈现该能力未接入，而不因标准内容已安装或普通caller可创建就返回fakeReady、伪造旧Attack runtime或触发旧bootstrap。prepareCaller/createCaller仍是AppContainer可实际调用的非UI产品入口，面板缺口不取消该入口。管理refresh不启用Feature或创建执行loader。Data/Attack/worker中身份值/序列化的必要编译适配与旧创建源退役须列明，不等于新Data迁移、Attack/Container或worker执行已实现，保留独立的业务和真实物理终结职责。

材料以一个共享token承接，不逐实例建缓存/计数容器。冻结loader图（覆盖无Context对象）、Context/factory图、实际材料accessor和真实物理工作owner持token。transfer与close在同一owner状态下互斥：所有实际loader已attach同一token、phantom清理record已成功登记且必要metadata清理成功后，才允许完成删除权转移/返回对象；任一前置失败仍由原准备handle拥有材料并可重试，不存在双方都已放弃所有权的间隙，也不使已登记但尚未转移的record提前删除。成功交付前必须单向认领删除权；close先开始则不得交付，成功转移后的旧handle不得删材料。未转移失败沿原可重试清理；转移后构造失败也不擅自销毁可能已逸出的依赖或资源。API31采用公开PhantomReference/ReferenceQueue：应用级reclaimer强持phantom record及材料清理状态，不持referent/token，get不能用于取得referent；清理状态只存实际owned路径、顺序、已完成项和技术失败事实，不通过callback/异常附带对象/framework反向持loader、图、Context或产物。队列到达且所需前置基础设施/物理工作已安全结束后，实际按child/source/共享归档/父根顺序删除，失败保留记录与诊断可重试，不标已删除；不能拿人工enqueue或一次System.gc当不可达证明。该机制不是仅记释放计数，也不承诺GC时间。Android Cleaner从API33提供，不用它抬高minSdk或依赖隐藏API。[PhantomReference](https://developer.android.com/reference/java/lang/ref/PhantomReference)、[ReferenceQueue](https://developer.android.com/reference/java/lang/ref/ReferenceQueue)、[Cleaner](https://developer.android.com/reference/java/lang/ref/Cleaner)。

生成definition-provider及caller侧factory索引不缓存已交付业务实例；metadata准备结束可释放临时反射事实，交付图仍保留loader/Context所需定义。任何实际长期服务/后台工作由其真实owner保持，不把这种持有误判为泄漏，也不为它恢复全局普通实例缓存。

新默认验收使用真实bundled Diagnose及独立Provider，通过生产AndroidStandardPluginHost/Context factory创建，不使用旧SDK测试身份或匿名服务替身；核真实Feature/module身份、provider各自configuration与真实settings读写、locale/files/resources来源，保留原typed调用及两次过滤。管理启停/更新和后续capture只影响新图，已交付对象仍能使用其原配置/选择/材料。材料回收仅验证不反向持有referent的清理机制、实际删除和失败重试，以及URL/stream/物理owner持有时不提前删；不新增GC矩阵，不以这组机制资格宣称真实Diagnose新链整图已入队或完整退休。默认factory使用已批准并集成的有限IR适配；真实调用链另由 AndroidReflectionCacheCompatibility 修复 Android 旧版反射缓存 root（937995e6），普通调用者及读取私有泛型 Resource 的调用者已实际观察到 loader 入队与材料目录删除。原 API31 AVD 成功分别见 ordinary-caller-weak-reflection-artifact.log 与 resource-caller-generic-nullability-fix.log，失败探索保留原结果。2026-12-27 补齐 Mondrian API36 R8 物理门：原 Diagnose 的普通调用者回收、私有泛型读取后回收、两版本撤出/禁用后实际 Context 与首次 JNI/JNA 调用三例全部通过（3/0/0/0，20:26:42；日志 diagnose-context-freeze-physical.log，原始结果 outputs/android-runtime-qualification/context-freeze-mondrian）。这些证据关闭步骤5/6的对应框架引用与冻结服务缺口，不把有限引用图观测扩写为任意第三方/native 后台工作已终结；Container、双域 worker 和完整 native 审计仍按步骤8/10/11执行。

### 6. native、数据与其他业务边界

native仍按精确内容、目标ABI和加载owner准备不可变搜索目录及DT_NEEDED依赖；JNI/System.load/loadLibrary/JNA自由保留。Host不绑定业务symbols，JVM共享JNA与插件私有JNA对象不可混用。framework/类加载器隔离不保证链接器namespace、JNA缓存或同名依赖隔离；Framework STOPPED不证明native unload。必须测试同版本跨会话、不同内容同SONAME/传递依赖、私有/共享JNA及晚加载。

**Android native接线细化。** 固定图准备器按实际进程ABI、平台版本、精确内容及同次捕获的平台事实选择native目录与DT_NEEDED闭包，明确来源、路径顺序与失败诊断，不依赖Framework capability/启动探测。成熟header/版本工具只在读取已支持的旧声明事实时复用；新正常构建产物优先输出同源native用途/ABI事实，不另造通用模块求解。选中却缺失的库保持该选择，到实际加载时具名失败，不能落到后项或系统同名库。必要时由公开findLibrary承接精确映射；未声明名保留原公开行为，不新增System.load/JNA禁令。选择发生在loader统一发布前并冻结，不由后续环境变化改搜索事实。实际同SONAME、传递依赖、私有/共享JNA和晚加载需Android证据；过去Bundle-NativeCode与Felix优先序资格只作历史，不把其全部语义自动升为新产品要求。

**Context材料的实际逃逸边界。** SDK返回的材料URL由实例级URLStreamHandler保持token，实际URLConnection和FilterInputStream/包source继续承接，成功关闭stream后才释放其持有；实际材料I/O在完成前保持token强可达，必要处使用API28已提供的公开Reference.reachabilityFence，不增加普通业务方法gate。不能只让Context持token而漏掉独立保留的URL/connection/source。此适配保证实际提供的URL/通用URLConnection/source访问合同，不假称所有JarURLConnection子类型或转字符串/裸Path后仍透明保留；若真实consumer依赖具体connection子类，须针对该用法保持合同并资格，不能只改其强转或忽略异常过门。Host已知native/Container/物理工作owner在真实终结前持同token；GC入队、framework STOPPED或Java资源关闭都不代替native/后台终结。任意裸Path/JNI/第三方缓存无法由queue自动识别，具体使用须保留真实owner条件与诊断，但不得把这些潜在任意逃逸升级为普通Context构造、公开插件API、反射或native自由的全局禁令；不宣称本批已完成它们的自动追踪和物理回收。[Reference.reachabilityFence](https://developer.android.com/reference/java/lang/ref/Reference#reachabilityFence(java.lang.Object))。

若现有支持组合不能在同进程正确并存，记录真实平台限制并回设计：不可静默错误复用，也不可用透明RPC或拒绝加载冒充“多版本通过”。只有用户/插件显式选择的Container/forwarding可以提供物理隔离。native资源保留到已证明的句柄释放或进程退出；原Shizuku PID absence门不被替代。

ResourceLibrary/ArtifactStore/安装store/数据迁移保留产品责任：原始bytes、stable data contract、revision、事务、copy-on-edit、引用保留、冲突与失败语义。codec/provider/editor/matcher/converter是通过声明/工厂交付的caller-owned业务对象，不再有独立EP实例容器；包版本不能推断数据格式。格式转换需明确步骤，不因已有Resolver就猜数据转换链。用户资源与包代码寿命分开；破坏性schema迁移在仍有旧版本写者时不能就地覆盖，需等待、并存新数据空间或明确兼容迁移，选择属于具名迁移计划。

UI继续Compose共享实际runtime，业务准备state不随UI profile切换重建；Provider成功产值后由Host保存再更新选择。日志继续成熟Log4j2及native桥，语言资源/typed settings/storage作为可注入服务，不强制一个巨大Context。Custom可使用所选引擎的成熟JVM互操作访问已选运行内服务，不恢复一刀切反射禁令，也不承诺任意引擎自动懂suspend；尚无首个引擎消费者时不建通用OperationValue协议。脚本到suspend/生命周期的薄适配由实际引擎资格验证决定，不能暗中跨进程。

### 7. 删除、保留与新增映射

本轮只更新正式设计。以下按同一入口原位替换，先承接行为再删重复层；不按文件名清空WIP，不新建Unified*/V2运行链、双读双写或独立资格工程。

| 原层／消费者 | 原位承接 | 删除及完成条件 |
| --- | --- | --- |
| AndroidPluginFeatureTask／FeatureService扩展 | 原SDK组装每发布单元plugin.conf，模块/组合成员保持 | 删除Feature及declarations/content复制、默认osgifeature发布；真实bundled及外部作者产物不再要求Feature |
| AndroidDexBundleTask code-space／sourceSha256扫描 | 从Gradle每生产者结果记录最终模块边；实际DEX枚举类；API归属进入统一模型 | 删除独立code-space写读/schema和输入JAR摘要猜边；保留OperationClassProjection及必要共享类型事实 |
| declarations/content/native独立运行投影 | 原KSP/工具产中间事实，最终统一描述承接用途/类型/路径 | 删除Feature两份相等检查及独立公开协议分支；不能只合并文件却继续双读 |
| AndroidBundleRequirements、bnd Builder/Index默认语义 | AGP属性、ASM内部名、D8、统一有序根；原Jar/Zip | 删除默认Bundle header/capability生成及BCP产品权威；目录/嵌入根、资源与缺失根行为保持 |
| PluginRepositoryResources、freshness→XML、Feature→ZIP关系 | 原catalog协调器直接解码签名候选；下载、来源及更新政策原位复用 | 删除XML/LDAP/Resource中转和Feature关联；最后消费者切走才移除仅服务它们的OSGi/Feature/Felix/StAX依赖 |
| PluginDistributionStorage／PluginDeclarationCatalog／StandardPreparationCopies | 原类改读统一描述与项目身份；完整性、目录未知态、原子store、copy/retention保留 | 删除Feature解析、MF双身份和独立content协议；失败清理及管理政策不删除 |
| PluginRuntimeContracts公开OSGi ID及Host/worker身份 | 项目身份值承接坐标、variant、稳定family和精确安装／模块 | 删除OSGi ID泄漏及中间适配；业务调用形式不变，如实记录身份值类型变化，不留新旧双权威 |
| 旧plugin.conf模型/codec与当前标准模型 | 原model／codec／validator收敛为一个当前模型，成熟解析库复用 | 不恢复旧类型树、resolver、升级迁移；删除最后消费者已切走的重复模型／生成器／分支及专属测试 |
| PluginModuleRuntime／Android loader／native scope／factory | 继续同一实现，输入由统一模型提供 | 不删除真实Class身份、共享API、SINGLE、完整集合、ordinary对象持有和晚材料责任 |
| Context／Data／Container／RunHost／UI | 仅适配受影响身份／描述，原存储、冻结、传输和双主题合同保持 | 不另开服务或恢复已撤销机制；删除旧格式消费者时保留行为断言 |

**新实现与切换。** §10的9A–9C依序实施：唯一SDK/model先定义同源输出；原安装器、Host与worker一起切换材料入口；再收缩远程catalog及清掉最后重复消费者。真实Diagnose、独立provider与KernelSnitch、bundled assets及外部SDK均通过原产品入口，不用新路径旁证旧路径已迁。每批切换时断开相应旧默认入口，未切完不能关单。

**旧结构退出。** 以生成产物和实际依赖／调用链确认不再读Feature、Repository XML、code-space等旧运行描述；移走最后消费者后同批删除生成器／解析器／依赖及旧格式专属测试。成熟库只在无剩余有效用途时退出。普通manifest和第三方bytes可保留，但不得自动激活旧语义。不以source exclusion、假适配或删除业务场景通过构建。统一模型校验、Gradle映射、catalog编解码和身份适配是新增/保留成本，不能把整文件行数算净删收益。

**历史边界。** 更早Framework/Connect/DS/Koin及两套Host装配的删除要求仍保持；先前表述中的“标准ZIP返回Unavailable”等是早期实施沿革，不再代表当前状态。最新已验证标准路径见步骤9历史记录；本轮只替换其描述层，不重开已成立的运行架构或冒称新路径通过。

### 8. 同功能选型、成本与推翻条件

**当前描述层选型（2026-12-28，CDA EVOLUTION）。** 对比原样恢复旧实现、精简MF/Feature/Repository、统一产品模型＋成熟工具，选择第三项。第一项带回已撤销限制；第二项仍为无求解/DS需求的模型支付转换成本。已核Feature复制业务/内容、Host双份比较、Repository的Feature→ZIP过滤关联及code-space扫描猜边；删除协调层，保留Gradle/AGP/D8/KSP/ASM/NDK实际能力。统一schema、catalog编解码、身份适配及固定图仍自研，不虚报净行数/人时。下表保留原运行架构比较背景，其Feature/Repository推荐由§2/§5取代；真实互操作需求出现才重评边界适配，不预建双后端。

VERIFIED：CallerDefinitionGraph已用私有koinApplication、allowOverride(false)和exactKey factory；StandardDsRenderer此前只生成零参PluginDefinitionProvider服务及属性，未生成业务Reference/激活回调。现有AndroidClassSpaceGraph.capture输入为BundleWiring，AndroidBundleClassSpace仍执行import/required/reexport/export过滤，旧AndroidDependencyClassLoader按dependencies首个可加载。这些实现证明现存职责，不能证明新固定图的完整成本或可行性。检查范围内未发现默认真实业务需要DS动态Reference/ConfigAdmin或包范围候选组合，不等于声称所有外部插件都无消费者。

| 同一产品结果 | 精确固定图＋Android loader（已批准） | 独立Resolver＋Android loader | Felix＋Connect |
| --- | --- | --- | --- |
| caller/domain选择、shape/SINGLE/完整集合 | Host保留，产物投影关联精确业务绑定 | 同样保留，Resolver不懂业务政策 | 同样保留，ranking/wire不能代替 |
| 依赖与共享类型 | 新增从真实构建产物生成/核验图与类型闭包；不做包范围求解 | 除同样精确投影外，新增Resource/Requirement/Capability、ResolveContext、候选检索、Wire转Android图、诊断映射 | 保留Framework候选/包求解、ResolverHook及wire核验；包语义适配为额外成本 |
| Android类/资源/native | 自研固定图执行、DEX/root/资源/ABI与平台检查 | 同样自研，Resolver仅返回wires | Connect后端仍自研，需承接完整wires与框架生命周期 |
| 具体类Operation同bundle双caller多版本 | 共同UNKNOWN：canonical/实现投影或更少适配路线未证实 | 同一UNKNOWN，不由resolve成功解决 | 同一UNKNOWN，不由包wires解决 |
| 普通对象创建/寿命 | 构造层按§4本轮比较；caller持有及闭包/材料owner是共同责任 | 相同 | 相同；另查framework/connector反向引用与停止后访问 |
| 更新/禁用/撤出与晚加载 | 固定图/配置/完整材料；transfer与引用队列清理 | 相同，额外脱离Resolver临时模型 | 相同，额外脱离live wiring及安全结束平台 |
| 分发与平台兼容 | 成熟Feature/Repository、D8/字节码工具可保留；真实API与内容检查转移 | 相同，加Resolver依赖/Android适配 | 相同，加Framework版本和SCR/CM（若选）的平台资格 |
| 必需测试成本 | 图生成/来源闭包/无回退、实际双版本、晚加载、失败清理及真实产品纵切 | 全部共同测试，加约束投影、无解/歧义/循环、Wire转换及Resolver版本兼容 | 全部共同测试，加Framework/Connect/包语义/平台停止与适配资格 |

推荐固定图是因为现有效需求是精确工件与业务选择，独立Resolver/Framework引入的通用包约束求解没有独立产品依据；不是成熟框架不够强，也不是旧投入不足。独立Resolver标准返回Wire映射，需要调用方提供资源和上下文，并不提供Android DEX/资源/native或完整生命周期。[OSGi Resolver §58](https://docs.osgi.org/specification/osgi.core/8.0.0/service.resolver.html)；DexClassLoader提供dexPath与librarySearchPath等加载能力，图和业务政策仍归项目。[Android官方API](https://developer.android.com/reference/dalvik/system/DexClassLoader)。Koin factory构造而不将产物作为single缓存，但定义闭包仍可能保留loader，必须实查引用链。[Koin定义](https://insert-koin.io/docs/reference/koin-core/definitions/)。

先前574行旧resolver/runtime/Android loader和160行新ClassSpace计数不等于同功能净收益：前者含业务选择/平台职责，后者不含图来源、验证、材料/Context等完整生产链。当前没有可靠完整行数/人时，不虚构节省比例。共同未知成本包括具体类投影的静态/inline方法、构造/初始化、self-type、字段与继承调用、metadata和DTO闭包；不将“ASM能改字节码”当语义证明，不收窄原普通Kotlin体验。

推翻条件：真实消费者要求包版本范围/uses候选组合且精确图无法直接表达时，记录输入和缺口后重评Resolver；具体类资格失败则暂停依赖其成立的实施并回设计，不能改成接口demo。若成熟描述工具在Android成本过高，定点比较成熟替代，不把所有分发协议一起重写。未知不要求当前跑生产资格，也不新增作者能力禁令。

## Verification and authorization

<a id="verification"></a>

### 9. 验证矩阵与真实消费者

平台排期以§10最新用户纠正为准：下列两平台目标保留最终覆盖，但当前Android交付仅要求其适用平台及主机测试；Desktop actual/worker/UI在Android完整功能后单独验收，不作为本轮Android完成前置。

通用Container新增资格（不以单一literal demo结项）：JVM及Android31/37分别验证普通/suspend body、无Operation函数、多语句/泛型/可空返回、literal/函数值/方法引用/第三方来源；无Serializable的不可变Kotlin data class、嵌套泛型/多态/循环/alias、同FQN双版本对象图、context/服务重绑定、资源交付；mutable capture不自动回写；异常/取消/返回编码失败；minified release与编译插件组合。非工具构建函数值未解决时保留UNKNOWN，不把拒绝等同“任意lambda”通过。

本轮为CDA EVOLUTION及文档修订，没有生产修改或新产品运行测试。既有holder、DS/Connect、Koin局部资格只证明原范围，不验证本版默认直接定义链。

| 门 | 真实消费者/输入 | 必须观察的结果 |
| --- | --- | --- |
| V1 作者API与标准构建 | 原Diagnose Operation/Contribution/PluginContext源码不加DS注解；固定服务依赖构造注入候选与一次EP贡献声明；无参/context class、object/factory/静态形态；两个独立EP贡献；bnd→Feature/Repository→JVM/Android最终工件 | 普通class实例由框架创建/注入后归调用者持有，无框架长期实例缓存；特殊factory注册及所有权正确；无需作者双写XML/implementationClass清单；不再为了固定依赖持有整个context；sync/suspend及已承诺形态保持；静态目录构造计数零；Feature/Repository Android描述资格分列 |
| V2 类空间与资源 | 两版不同业务内容、共享API+DTO、私有依赖、MR/multiroot/multidex；Host编译API | 两版同时可调用；Class身份与精确类型来源正确；资源首选/枚举符合标准；业务identity/shape与Class可赋值性分别验证；Android31及当前37分别验 |
| V3 选择与直接注入 | A/B consumer不同provider配置，provider再引用自身codec；未选默认、显式、冲突 | 框架按caller选择注入正确对象；provider不继承根caller；ranking只用于允许默认阶段；typed本地调用无通用method-key dispatcher/RPC，普通对象由调用者持有，框架不增加逐方法关闭代理；同publication配置身份可诊断；同接口不同点不串项，ALL不丢项，缺依赖声明可见但不得冒充可用实例，lazy失败不静默跳过；B先就绪且owner已激活、C后就绪时，最终调用实际消费B和C，不能只断言registry数量；相同contribution.id的两个版本/两个配置通过精确key区分；没有SCR/CM运行平台依赖 |
| V4 引用寿命与冻结 | 调用者持有Operation/贡献对象期间发生更新、禁用、卸载或执行结束；后续放下所有引用；挂起与显式后台任务独立终结 | 已有引用仍使用原版本/配置并可继续调用，旧资源/native可晚加载；新选择服从管理状态；框架无默认长期强实例缓存，完整引用图不可达后符合JVM/ART回收条件，不承诺立即GC；实际工作未结束不能提前回收外部资源；不再检查缓存对象关闭拒绝 |
| V5 真实产品纵切 | bundled Diagnose+独立Provider→资源保存→准备/显示→显式App UID/Shizuku Container→worker生成lambda入口，普通方法/Operation经工厂创建/注入后交付caller，不作为DS强持有的业务实例 | Feature/Repository定位生产工件，Android实际执行已核精确加载图；UID/PID/输入/结果与选择一致；不依赖旧通用实例容器/模块loader；保留必要声明/实例化与身份适配；普通关闭准入桥删除，原物理退出门保留 |
| V6 native/数据/高级能力 | JNI/JNA两版本同名依赖、共享/私有JNA、原始bytes与转换、并行旧版数据写者、UI切换、Custom实际引擎 | native不串版本、保留到真正终结；格式/事务/Provider保存顺序不丢；迁移不破坏旧writer；Custom不透明跨进程，未选引擎不冒称完成 |
| V7 回收与维护面 | 重复打开/关闭执行会话及失败注入；标准产物构建 | 无不可归属FD/线程/lease增长；记录启动/RSS趋势；删除映射各有最终consumer和证据；标准模型不另有镜像权威；作者原注解/context/resolve/extensions保持，Container仅需lambda且不用手工get/unget；生成范围仅限§4，不残留第二实例容器 |

JVM/AVD/真机结论分列；API35旧实验不能外推31/37，DEX descriptor检查不等于真实加载。没有完整退出证据不能以framework STOPPED或无异常替代。Desktop完整UI/worker支持仍按原范围，不因标准JVM资格通过而扩张声明。

<a id="roadmap"></a>

### 10. H6后继路线图：安卓功能按模块交付，Desktop最后实现

本节取代上一版M0–M7验证主题排期，作为当前功能实施顺序唯一入口；§9的V编号只用于验收覆盖。最新用户明确Android优先，当前路线图全部Android功能、非UI审计和UI完成后，再实现Desktop actual。主机JVM单元测试/标准兼容检查只是开发手段，不再单设JVM产品纵切作为Android前置，也不要求Desktop worker、平台actual或UI通过才能交付Android。平台公共合同保持可实现性。2026-12-29用户最新决定将内置插件JVM产物/本机native及所需加载接线提前；Desktop完整UI/Container进程仍留步骤13，不能用此次有限支持关闭整项。

此前 Operation 修订曾获生产实施授权；本轮统一描述修订只准设计，以下既有能力合同继续保持：步骤1/3按[绑定合同](#operation-binding-contract)细化显式可选 API、函数绑定生成和 Host 语义（保留已有构造能力，不扩展自动 DI），步骤2承接公开签名类型的精确材料路由（不递归提取到 API JAR）；按此范围原位推进，不扩展自动 DI。

用户此前已批准加载架构差异并恢复实施；构造层重评曾暂停生产，现已获批准恢复，原批准和历史证据保持原范围。下表每一行明确要写什么模块、先后依赖和用户可观察结果。已有功能不是一律重写：模块负责人先核当前实现，直接复用未受影响业务，只替换旧运行时接线；不以已存在文件或旧测试等同新合同通过。

| 顺序 / 任务 | 实现功能和主要模块 | 前置 | 本步完成后可用的结果 |
| --- | --- | --- | --- |
| 1 / gl-luo.1 | **公共SDK与Android插件构建**：plugin-devel/api、ui-api的最小合同；Operation/ExtensionPoint/Contribution业务声明、PluginContext、通用Container/Attack声明；薄声明及必要特殊形态适配、代码根/声明与精确依赖投影/Feature/Repository产物、Android DEX与发布集成；真实bundled Diagnose/独立Provider/KernelSnitch作为构建与消费输入 | 本差异获实施授权；唯一SDK整理不依赖具体类未知 | API+两个独立贡献+聚合插件能从正常工程构建为Android可加载工件；Container先定对外合同，内部机制未锁；不制造JVM产品前置 |
| 2 / gl-luo.2先段 | **Android模块加载**：精确图生成/核验、Android固定图加载、工件/资源定位、合同Class身份、私有依赖及多版本类空间 | 1 | 在真实Diagnose/独立贡献及直接Operation接线内先验证同bundle双caller v1/v2的实际可赋值性，canonical仍候选，失败回设计；不新建资格工程，不阻断无关SDK整理。Android进程能加载真实插件与资源，同名不同版本不串类；图来源/类型闭包可核验，选定来源缺失不回退，不恢复旧first-match |
| 3 / gl-luo.2后段 | **默认定义直连与开发者调用面**：精确代码节点定义入口、caller私有factory、Contribution完整发布、普通class创建与必要factory适配、resolve、extensions、调用者持有的实例交付、完整集合聚合 | 2 | 在Android实际声明一个点、安装两项贡献、聚合并普通调用；新增贡献不改Host实现列表；对应旧holder/实例缓存/通用dispatcher退出 |
| 4 / gl-luo.6 | **插件管理与分发接线**：PluginManager、声明目录、builtin/外部导入、content URI、安装/启停/更新/卸载、Repository发现/下载/信任、原子store、设置/选择持久化 | 3；复核旧gl-c84.1–.3已有成果 | 能管理真实插件，显示声明而不必构造实例；失败不破坏当前安装/选择；标准分发接管旧专有通用包模型，保留Host业务事务 |
| 5 / gl-luo.3 | **选择、冻结与运行生命周期**：caller/domain/provider binding、实际完整贡献集合、执行快照、工件/配置与实例引用保留、实际运行任务和外部资源终结 | 4 | 不同caller可选不同实现；运行中更新/卸载不改变旧执行；已有对象继续有效、后续选择正确，引用归属及实际工作终结满足Android V3/V4 |
| 6 / gl-luo.7 | **PluginContext基础服务**：身份/locale、plugin i18n、logger门面、files、storage、DataStore、生命周期与资源访问接线；Host文案仍Compose Resources | 5；复核旧gl-c84.4–.5已有成果 | 插件在新运行时中使用自己的文件/配置/日志/语言服务，owner及scope正确；不重复实现已有业务存储 |
| 7 / gl-c84.6 | **数据与Provider业务**：ResourceLibrary、ArtifactStore、原始bytes与contract/codec、导入/显式转换、Provider准备/保存、copy-on-edit、Exporter | 6及原业务前置 | 外部数据能进入资源库，被Provider准备和保存，产生可查询/导出的产物；调用者申请数据contract子集，自动匹配Host或插件自有来源并返回投影，不能以完整bytes读回代证；失败/取消不破坏既有revision与选择；不等待完整Container才实现纯数据业务 |
| 8 / gl-luo.5 | **Android通用Container**：现有App UID carrier接通execute(lambda)、捕获/原结果映射、冻结context/服务重绑定、异常/取消、执行资源owner | 7；资格比较可在1后提前，但不据此关闭本任务 | Android真实不同PID执行普通方法、挂起lambda、函数值/方法引用/第三方来源，无Operation root/DTO/Serializable；返回原R；缺口具名保留，不以拒绝算支持；工具细节只在本任务内决定 |
| 9 / gl-c84.7 | **其他插件能力与外部SDK，统一描述补正**：保留既有data-only／Operation／外部SDK能力，依序完成9A–9C | 9A–9C已接通并完成各自必要验证；gl-c84.7已关闭 | 同一运行时和唯一DSL，旧层退出后按新合同关单 |
| 9A / gl-c84.7 | **统一model与SDK产物已接通**：原生成任务合成模块、Gradle直接已选边、业务/factory/API事实及用途；真实bundled和外部编译工件映射 | 用户已批准并实施；产物范围通过 | 自动plugin.conf；真实同release多模块、data-only、JNA/Commons有序根、native及外部Maven消费已核；不是9B运行PASS |
| 9B / gl-c84.7 | **原安装器、Host与worker同源输入**：原位切换描述及身份，保留管理、稳定storage family、固定图、类型投影与材料owner | 用户已批准实施；原安装/Host/worker接通，必要运行证据见下 | 原Diagnose调用、具体类多版本及冻结保持，不重选；同步删除被替代读取/副本校验；不把未执行用例记为通过 |
| 9C / gl-c84.7 | **原catalog及删除收口**：签名目录直接关联精确包，原下载/安装/更新保持；移走最后旧层消费者/依赖 | 用户已批准并实施；真实远程用例及SDK签名通过 | 真实远程/外部SDK可用，在线离线同身份；无双读双写，§7各项有退出证据 |
| 提前项 / gl-c84.10 | **Bundled Desktop JVM与本机native**：唯一SDK的标准jvm目标、三个真实插件、原固定图/factory/共享材料owner；KernelSnitch非Linux明确拒绝 | 用户2026-12-29明确提前授权；不以完整Desktop UI/Container为前置 | 真实JVM Diagnose调用及晚加载验证；其他OS native和Linux内核效果分列，不关闭步骤13 |
| 10 / gl-c84.8 | **完整Android worker服务**：App UID/Shizuku双域、bounded log writer/导出接线、stop/death/close、PFD/workspace、构建发布；Settings/Storage共用目录与MultiProcessDataStore，精确路径随图捕获；复用carrier | 9；已完成，gl-c84.8关闭；最终产品日志UI门仍保留 | 两个执行域都贯通通用Container；身份、资源、日志、取消与进程死亡有实际Android证据；原gl-bvj/gl-f47失败门不改判据 |
| 11 / gl-luo.4→gl-c84.9 | **已完成：native与非UI整体收口**：JNI/JNA加载/双版本/晚加载、真实Diagnose+独立Provider全链、资源回收、旧层删除清单、非UI全部业务审计 | 10及原物理门 | 原V1–V7在Android及适用主机测试范围完成；无legacy fallback/假adapter；全部非UI要求有直接证据；基础native smoke在2/8提前做，不把可行性风险留到末尾 |
| 12 / gl-75t | **完整Android Host UI与产品验收**：本轮生产暂停，仅统一 [页面与接线设计](../ui-followups/host-pages.md)／Beads／预览及审查；详情、PluginUi、Attack Action与常驻选择器、首页session状态、仓库控制器、设置与图标纳入同一实施序列。此前局部工作树不代表完成。先按 [统一 API 引用产物](#unified-operation-api-artifact) 完成 API 同源生成/仅编译期视图/精确材料与入口引用事实/构建无关核心，再 SDK 对象→Host 局部冲突准备→插件管理页选择入口→Diagnose；未知动态形态单列，不将普通 typed resolve 全部阻断；SDK 引用与按入口 Host 非 UI 阶段已实施；插件对象与选择 UI 待接，不新增隔离域 Tab。其余插件管理、导入/更新/选择、执行页、资源/Provider选择、进度/日志/结果/导出等已定业务界面，Material/Miuix双主题 | 11；保留原非UI完成后再做UI要求 | 用户可在Android App完成安装→配置/准备→执行→停止/结果/导出；回归重启/升级/失败场景。已有UI工作保全、按新合同适配；这一行完成才表示本路线图Android功能完成 |
| 13 / gl-thq | **Desktop actual最后补齐**：平台files/storage/资源访问、Desktop Container/进程、UI平台接线与端到端；bundled JVM工件及本机native加载已由gl-c84.10提前接线 | 12及Android完整非UI审计/运行时收口 | 复用稳定公共模块和同一作者体验，验证Desktop实际行为；只替换平台实现，缺口定点回合同，不用Android证据冒称Desktop支持 |

**步骤9历史实现（2026-12-28，原标准路径曾关闭；统一描述补正重开，生产暂缓）。** 第一段已原位接通 data-only Artifact（`24b90eb0`）：唯一 SDK 的原 AndroidDexBundleTask 在没有 KSP 输出时生成空业务目录并合并 data 声明；无代码根不调用 D8。原 PluginModuleRuntime 仍核验完整精确依赖图与实际 class-path 内容，只跳过无字节码、无 native 模块的 ClassLoader，保留它的依赖传递与内容材料。隐式目录根（只有子文件、无 ZIP directory entry）与现有物化器保持一致。没有新运行时、SDK 入口或独立资格工程。

真实 bundled Diagnose 内构建一个独立纯数据 Feature，原 PluginManager → AndroidPluginHostBootstrap → PluginDataRuntime → 普通 DiagnoseOperation 读取其 Artifact；验证空业务目录、无 ClassLoader，以及撤出 Feature／关闭运行时之后快照晚打开、关闭快照后已开流仍能读完并核对摘要。Mondrian API36 的同一新增用例最终 1/0/0/0；原始结果在 `shared/build/outputs/android-runtime-qualification/data-only-artifact-directory-root/junit.xml`，构建日志 `shared/build/diagnose-data-only-artifact-directory-root.log`。首轮默认 class-path 已通过，随后只对审查修正的目录根重跑该用例；旧 Container／Data 用例未重跑。工具 Provider 已改为配置路径输入，不在 Gradle 依赖图或配置缓存阶段读取待生产 JAR；空 NDK Provider 保留空平台表 fallback，最终 dry-run 配置缓存通过，但未装 NDK 的独立环境未验证。

后续用户已纠正为框架直接处理结构化 JSON，自定义格式交插件；c177d774 的跨 Feature codec／解释身份草案已撤回。包资源的 canonical 查找、KType／decode 回调已原位删除，原 Jackson／Room／SQL 字段投影接通纯数据 Feature，API36 实际 Diagnose 两项受影响用例 2/0/0/0；详细合同及证据仍以 complete-plugin-host-non-ui/design.md#packaged-typed-resource 为准。前批 Extractor／Custom 只是既有普通 Operation 能力的验证，不计作新增功能：构造注入具体类、双域精确版本、同PID、撤出／runtime close后普通对象仍可调用、原异常返回，API36 新增单项1/0/0/0。已清除旧 PluginProxy／OperationValue 设计入口和无消费者的 OperationType 类型树，不新增管理层。本轮唯一SDK／API／KSP已完成本地Maven发布，真实diagnose-plan-provider从发布仓库独立构建，并以该ZIP进入原Host，API36单项1/0/0/0；具体命令与证据见complete-plugin-host-non-ui/design.md#host-runtime-kinds。toolchain复用原Gradle／KSP／D8／NDK，不新增Host工具管理机制；具体提取算法和未选语言引擎不由本项代证。

平台载荷剩余接线已提交 `5924c940`：原代码投影写入Android与最低API，原preparation先核全体固定输入；原SDK NDK inspector及native物化处核实际ELF；Host/worker统一按进程位数选ABI。真实Diagnose单一新增方法覆盖错误平台、过高API、错native架构与正常JNI，API36 arm64 22:03:07 1/0/0/0，`platform-native/junit.xml`；首轮仅测试Repository摘要大小写修正后复验，既有多版本/冻结/晚加载未重跑。独立代码审查无阻断；步骤9关单。步骤11整体native/非UI审计及步骤13Desktop不由此关闭，其他ABI和32位执行不冒称已验证。

**统一描述必要验收（9A产物与9B必要调用链已运行；9C尚未运行）。** 9A核真实bundled及外部SDK产物/依赖身份；9B只在原Diagnose受影响链核多模块/data-only/有序根、可选Operation、贡献集合、具体类双版本、捕获后撤出与晚class/resource/native及worker冻结服务；9C沿原仓库用例核签名候选、身份/摘要不符、缓存时效、取消/原子安装及多单元管理范围，最后核旧层生成物、依赖与运行入口退出。不建资格工程，不机械重跑未受影响矩阵；旧标准路径PASS不算统一模型PASS。测试在后续生产授权后按实际改动面执行。

**主线顺序。** SDK/Android产物与图投影→Android固定图loader（内含首个具体类具名未知的真实接线）→组件/扩展调用→管理分发→冻结生命周期→Context服务→数据/Provider→通用Container→其他插件类型/外部SDK及统一模型9A–9C→双域worker→native/非UI收口→Android UI/完整产品→Desktop actual。默认按此顺序交付，避免把功能都放进一个“Host接入”大箱子。成熟工具选择和无依赖的技术资格可以提前并行，但共享SDK/Gradle单writer、任务完成仍须满足表中消费者依赖，不靠资格demo越过后续产品接入。

**工具不驱动计划。** 默认factory的有限IR适配已获批准，不能据此扩张为Container闭包方案已定；Container的反射/打包字节码/IR与codec仍属于第8步选型。对外目标仍是最简普通方法/lambda执行、自动映射、无Serializable。第1步先固定该合同，资格失败只回第8步及实际受影响接口；若无法满足第三方函数值等目标，显式报告缺口，不偷改成literal-only。

**任务归属和恢复。** gl-luo.1负责1；.2内部依序负责2/3；新增.6负责4、.7负责6；.3负责5；c84.6负责7；.5负责8；c84.7/.8负责9/10；luo.4与c84.9负责11；gl-75t负责12；gl-thq负责13。移除c84.6对Container .5的等待，改为.7；.5改等c84.6，c84.7改等.5，形成正向业务链。原已完成c84.1–.5保留历史状态，由第4/6步核其当前适用性，不直接重开为全量重做。最终审计仍等待luo与原门；父任务不成为业务子任务的全局阻塞。步骤1–3曾按3c6167a4恢复，最新构造层重评期间生产暂停；后续仍按依赖推进，原blocked物理门保持blocked；当前状态以Beads原生记录为准，不由本文改判。

**平台验收取代范围。** 本次明确调整此前§9“两平台同时”的排期：Android实现、release与设备门在第1–12步完成；JVM上的单元/标准兼容测试仍按适用范围运行，但Desktop actual与独立产品进程门在第13步。gl-luo关闭表示本轮Android标准运行时及产品接入完成，不表示Desktop已实现；两平台能力的最终覆盖由Desktop后继补齐。此排期不降低任何Android原物理/native门，也不把Desktop NOT_RUN改成PASS。规范与目标图同步该边界。

**变更和估算。** 每步交付后删除已被真实消费者替代的对应层，不先清空旧工作树；需求改变只重开受影响合同/样例/验收。第1–3步及Container早期资格给出实际耗时后估算余下周期，当前不虚构日期/百分比。近期首先交付的是Android上能加载、贡献、聚合、普通调用的插件系统；Desktop不是它的前置条件。

### 11. 授权与证据入口

2026-12-28后续用户已批准9A实施；唯一SDK与真实bundled统一产物已完成本批构建、归档核验与外部SDK本地消费。gl-c84.7仍in_progress，等待9B原Host/worker和9C远程消费者收口；gl-c84.8保持deferred和原依赖。shared/build.gradle.kts的androidPluginRemoteRepositoryElements消费者尚未切换，旧Host不能据此宣称可读取新包。本批未运行设备/端到端，先前运行证据不当统一输入链PASS。

**9B实施证据（2026-12-29）。** 用户明确批准原位切换。原PluginDistributionStorage/PluginDeclarationCatalog、捕获/copy、Android准备及PhysicalRunCarrier读取统一plugin.conf；精确release含variant，module包含内容摘要，worker仅用捕获输入。删除旧PluginMetadataCodec/HoconManifestParser/ManifestSemanticValidator/OperationDescriptorAdmission/PluginPackageManifest、旧PackageStorage/Registry/SetResolver/InstalledDirectoryRetention/ProvenanceStore；仍被分发和Data使用的原子文件操作留在PluginFileOperations，不重建安装器。API支持contract由既有SDK发布坐标生成Host资源，在Host/worker共用准备入口检查；按新9A的精确GAV合同匹配，编译工件摘要是来源事实，不新增全JAR字节相等准入。

本批只执行真实DiagnoseContainerDeviceTest受影响用例：API37 arm64 AVD上双版本独立callable、撤出/关闭后worker首次加载两个native版本、捕获Context/Storage/Resource冻结服务各通过；新增不兼容Host API在caller创建前拒绝及正常对象图经原worker执行两例通过。双版本用例首次失败于测试把moduleId当旧版本坐标，修正为明确version字段后单项通过，没有降低Class身份或晚读取断言。Android/JVM主源码及JVM/AndroidHost测试源码编译通过；仅编译保留用例，未重跑旧测试矩阵。设备原始XML在build/androidApp/outputs/androidTest-results/connected/debug，具体命令/结果归Beads gl-c84.7；AVD不是物理真机证明。

旧测试按现行行为收缩：两套分发测试改用真实Diagnose嵌套plugin.conf，保留来源/安装/替换/撤出/失败清理；退休manifest/registry模型测试退出。一次误删涉及原测试WIP，已先从IDEA删除前历史恢复并核对，再依现行合同逐项处理；不恢复被撤回的codec迁移设计。shared远程fixture仍引用已退出的SDK远程配置，9C继续承担直接catalog及最后依赖删除；本批不运行该入口、不以其他链PASS关闭9C。步骤9保持in_progress。

设计批准沿革归Beads gl-l4k，本次差异/实施暂停由Lead在gl-luo及子项维护。3c6167a4曾获明确实施批准，后续构造层重评曾完成独立审查并获实施批准；本轮描述修订不重开固定图架构，也不沿用该历史批准启动生产。历史DS/Connect、Koin、IR资格不作为固定图/具体类新链PASS。具体类多版本已在正常 SDK 产物与原 Host 固定图中接通；真实 Diagnose 的两caller精确选择、独立实现、普通方法与晚类/资源/JNI/JNA读取，以及引用释放后的材料回收证据归 gl-luo.3。当前待推进为9A–9C统一描述补正；步骤8原通用Container结果继续保留，不重开已解决的具体类身份问题，不恢复scan fixture或无关全矩阵。

一手依据：[IDEA扩展点](https://plugins.jetbrains.com/docs/intellij/plugin-extension-points.html)、[VSCode贡献声明](https://code.visualstudio.com/api/references/contribution-points)、[OSGi Whiteboard](https://docs.osgi.org/whitepaper/whiteboard-pattern/Listeners-Considered-Harmful-The-Whiteboard-Pattern-201904.pdf)、[DS](https://docs.osgi.org/specification/osgi.cmpn/8.1.0/service.component.html)、[ConfigAdmin](https://docs.osgi.org/specification/osgi.cmpn/8.1.0/service.cm.html)、[Feature](https://docs.osgi.org/specification/osgi.cmpn/8.0.0/service.feature.html)、[Repository](https://docs.osgi.org/specification/osgi.cmpn/8.0.0/service.repository.html)、[Connect](https://docs.osgi.org/specification/osgi.core/8.0.0/framework.connect.html)、[ComponentPropertyType](https://docs.osgi.org/javadoc/osgi.cmpn/8.0.0/org/osgi/service/component/annotations/ComponentPropertyType.html)、[bnd组件](https://bnd.bndtools.org/chapters/200-components.html)、[bnd基线](https://bnd.bndtools.org/chapters/180-baselining.html)、[Eclipse Feature Runtime实现](https://github.com/eclipse-osgi-technology/feature-launcher)、[Aries Subsystems](https://aries.apache.org/documentation/modules/subsystems.html)。版本来源为Maven Central各工件的maven-metadata.xml，不把主分支SNAPSHOT写成稳定发行。

本轮Container一手来源：[KSP边界](https://kotlinlang.org/docs/ksp-overview.html)、[编译器插件](https://kotlinlang.org/docs/custom-compiler-plugins.html)、[Android lambda限制](https://developer.android.com/studio/write/java8-support)、[Kryo](https://github.com/EsotericSoftware/kryo)、[Fory固定1.7.8 Android合同](https://github.com/apache/fory/blob/v1.7.8/docs/object-serialization/java/android.md)、[Fory Android测试](https://github.com/apache/fory/blob/v1.7.8/integration_tests/android_tests/README.md)。Container部分仍为规范/源码核验，未运行跨进程项目资格；普通标准DS资格的范围见§4和gl-luo.1。

### 9C 实施证据（2026-12-29）

原 catalog 协调器直接读取 `repository-catalog.json` 及其 `.sig`，缓存只保存原 catalog bytes 和签名；原 key pinning、时效、防回退、配置 revision 重核、下载 ticket、长度/摘要、原子安装、显式恢复与更新政策保留。原 `PluginRepositoryResources` XML/LDAP/Feature 关联层、旧 freshness 生成器和最后 OSGi/Feature/Felix/bnd/StAX/旧 schema 构建依赖已删除。唯一 SDK 恢复 `androidPluginRemoteRepositoryElements` 及显式 `signAndroidPluginRepository`，后者直接签 catalog 原 bytes；发布 generation 必填，Diagnose 本地 fixture 显式给定。签名输出与未签名输出独立，普通打包不读取私钥。

验证：Android/JVM主源码与真实Diagnose remote产物构建通过；原仓库10项用例首轮9通过，剩余一项在修正“空管理状态不强制落盘”和“revision递增”的旧fixture断言后定点通过，未重跑其余9项。API37 AVD 的 `AndroidPluginRepositoryTransportDeviceTest#realUrlConnectionVerifiesCatalogAndInstallsExactArchive` 为1 tests / 0 failures / 0 errors / 0 skipped（XML 2026-12-29T02:11:22）；真实SDK签名任务通过，签名前后catalog原bytes相同且OpenSSL验签成功，临时测试私钥已删除。签名首次构建的Gradle configuration-cache Project捕获问题已改为Directory provider后通过。9B已通过的多版本/冻结/native用例不重复运行；此前9A外部SDK证据复用，未扩展为物理设备或整路线图验收。

9C实现提交 `954d4ca5`；非作者 `sdk_unified_9a_review` 按代码审查入口复核最终差异与原始日志，旧签名任务及默认generation两项发现已修复关闭，最终阻断0。步骤9关单只覆盖9A–9C，不代表步骤10完整worker服务或步骤11整体验收完成。

### SDK 作者入口与 Resource codec 清理补正（2026-12-29）

用户明确批准实施：DSL 使用 lowerCamelCase `lsprivilegePlugin`，不保留 `androidPlugin` 或全小写别名；group/id/version集中声明；平台使用标准KMP配置，native编译归作者，SDK只从标准产物生成唯一plugin.conf，真实bundled原位迁移。Resource的 `ResourceCodec`、codecPoint、canonicalCodec、生成事实及Host选择中转全部退出；普通结构化create/update/read/import使用已有ResourceDataMapping，保留contract、revision、原始内容、转换与冻结规则，插件内部自定义格式处理不由Host接管。通用Container传输编码不属于本项删除范围。

前版嵌套AGP方案的审查仅作为历史，不能算最新KMP接线通过。用户已批准标准KMP/native产物方向及实施，非作者sdk_author_dsl_design_review已定点审查最新KMP/native差异，阻断0；不代表实现通过。必要验证集中于真实bundled产物、id与Gradle项目名不同的独立发布消费、选定variant最低API及受影响Diagnose资源/冻结链；不重跑无关矩阵、不新建资格工程。实施证据另记原任务。

### 步骤11：实际 JNI/JNA 调用后的材料回收（2026-12-29）

复用已通过的 JNI→DT_NEEDED 同名依赖双版本、共享/私有 JNA、worker 撤出后晚加载证据，不重新运行。原普通对象/Resource 回收用例未执行 native，因此只在原 `DiagnoseCallerRuntimeDeviceTest` 增加 `nativeCallerReleasesMaterialAfterJniAndJnaCalls`：正常安装真实 Diagnose、启用并捕获，撤出并关闭 runtime 后由调用者持有普通 Operation；首次 JNI 调用返回 one:1，JNA 连续调用递增；放下唯一业务对象引用后观察 loader 入队和原 prepared 目录实际消失。复用原回收 helper、生成 factory、Host 与 native 加载器，无新 owner、重试器或生产实现。

Mondrian/API36/arm64 实际结果为 1 test / 0 failures，0.837 秒；设备日志 2026-12-30 04:07:18–19（UTC+8），PID14569。原始输出 `shared/build/step11-native-reclamation-device.log`、`step11-native-reclamation-logcat.log`；最终构建 `step11-native-package-clean-resources.log` SUCCESS 3s，测试 APK SHA256 `28d5015b34b6409cbd93429cf4a5a94513193908fbff4609fedaf0ff7fa41371`。直接执行已安装 APK 的精确 class#method，未重跑其他用例。

此前构建被空格数字后缀的 KSP/classes/资源产物阻塞，首次设备执行因这些重复 native 文件被打入真实归档而报 AmbiguousNativeLibrary，未进入回收判据；失败 XML 保留于 `shared/build/outputs/android-runtime-qualification/step11-native-contaminated-input/junit.xml`。使用原清理脚本删除实际构建输入中的重复文件并重建派生归档，最终 APK 内 Diagnose 分发包逐项确认无重复文件后才执行上述成功用例，未增加忽略规则或兼容读取。

这关闭 JNI/JNA 实际调用后该普通对象图的材料回收缺口，不承诺立即 dlclose、任意插件后台工作终结或所有 ABI。清理失败沿既有合同单独报告，不因步骤11额外增加自动重试管理。整体非 UI 审计和资源趋势证据仍由 gl-c84.9 按实际覆盖判定，不能以本单项成功代替全部 V1–V7。

**V7 重复捕获/释放趋势。** 随后只执行新增 `repeatedCallerReleaseRecordsResourceTrend`，沿同一真实 Diagnose 安装/捕获/撤出/普通对象释放链连续三轮；每轮实际观察 loader 入队、prepared 目录删除，并核 `/proc/self/fd` 无残留该轮 caller 文件。Mondrian/API36 原始 `shared/build/step11-resource-trend-device.log` 为 1 test / 0 failures，2.076s；`step11-resource-trend-logcat.log` 记录 UTC+8 04:10:40–42，PID14701。安装至撤出捕获耗时分别为609.03/485.47/395.82ms；释放后 RSS 为263156/259860/258608KiB；FD均102，线程均16且线程名称集合相同。该短样本未观察到累积增长，不外推长期压力或任意插件线程。构建 `step11-resource-trend-build.log` SUCCESS9s，APK SHA256 `06702fa488a0a7b0d155d9440994974b3c23be67e651d6d6966deb212374f337`。仅测试和日志采样，无生产监控机制；此前通过的 native 单项未重复执行。失败终结复用步骤10已有 writer/worker death/workspace 证据。

**撤销条款同步。** `complete-plugin-host-non-ui/specs/host-plugin-values/spec.md` 原位删除已撤销的 codec 支持/canonical 选择、插件升级 Migration 协议和 OperationOutcome 依赖，改为现行框架 JSON 与显式 converter 行为；原始输入、revision、copy-on-edit、精确包视图和冻结内容保留规则不变。这是同步既有用户决定，不新增接口或验收要求。

作者按原自检规则核对本批差异；非作者 sdk_unified_9a_review 复核两项新增测试及 values/context 规范同步，无本批代码阻断。converter 旧候选扫描条款已按其指定条件改为命令显式 exact 选择。OpenSpec strict 与 scoped diff-check 通过；当次审查留下旧 management repair 条款与实现差异；后续用户已明确撤销该条款，收口结果以下段及 gl-c84.9 为准。

步骤11最终收口：用户明确删除独立 repair 条款与对应阻断，保留损坏状态具名诊断、不自动改选、不影响已冻结对象。container_payload_design_review 定点设计审查阻断0；sdk_unified_9a_review 复用六类现行规范及既有实现/设备证据复核，无剩余具名非UI缺口。完整映射归 complete-plugin-host-non-ui/design.md 的分层验证矩阵；gl-luo.4、gl-c84.9据此关闭。此次仅文档/任务同步，不修改生产代码或重跑测试。后续UI、Desktop、真实攻击及线上服务验收保持各自未完成边界；步骤12不作为步骤11的反向前置。

**Container 注解命名（用户批准原位替换）。** 公开方法注解统一为 Container.Callback，实例字段注解为 Container.Ignore；删除顶层 Transfer／NoTransfer，不保留别名或旧描述符识别。仅调整API归属和名称，调用上下文、原对象身份、字段排除及冻结语义不变。

**执行位置与作者规范（用户确认，不改变执行模型）。** 进入 Container 后普通代码、辅助方法和 JNA/JNI 调用均在 worker；只有 Container.Callback 显式回发起侧原实例，Attack 中即 App/Host。Callback 内普通调用仍在 Host，切 IO 线程不切进程。Host 专属字段用 Ignore，外部/第三方库本身不是回调判据；worker native 资源在 worker 创建使用释放。static 按真实进程和精确 Class 归属，不做共享或自动合并。作者以完整业务动作封装 Host 回调，不造远程属性层。规范和完整示例见[SDK Container 开发规范](../../../../../plugin-devel/docs/container-execution.md)，真实 Diagnose 源码核对见同页；本轮仅文档，不重跑已有门禁。

### Diagnose 作者示例重建（用户已批准实施；脚本接线细化中）

用户要求删除当前 Diagnose，从零以现行 SDK 展示完整作者体验。功能基线为第一次内置插件提交 `dc51ec64` 的父版本：`DiagnoseFlow.kt`、`DiagnoseNativeBinding.kt` 与 `backends/diagnose/diagnose.cpp`；不是当前 qualification 集合。保留 Kotlin→JNA→native→payload/finish shell handoff、UID/PID/nonce 回传验证、native/shell 日志、独立阶段结果与资源清理。不恢复 Flow、AttackSession 或旧插件协议。

同一真实 `bundled-plugins/diagnose` 原位重写，只发布一个 AttackDefinition。保留 `AttackDefinition<T,R>`、Composable name/description、status、executeParam、ConfigurationContent 和 Content；按用户新增批准，执行签名扩展为 `execute(param: T, scripts: AttackScripts): R`，不把 Host 脚本塞进 T，也不传给插件 UI。用户进一步明确：参数中分别提供 payload 和 finish，由插件决定调用或拼接；不能只交付强制合并入口。原顺序、required/alwaysRun 与结果协议仍由现有生成器负责，不要求插件作者重新实现协议。配置保留在 App，Host 读取参数并将 execute 放到现有 Container；插件通过 Container.Callback 将增量日志和阶段结果写回 App 原实例，Compose 状态使用 Container.Ignore。PluginEnv 复用所属插件现成 Context/资源/信息实例。JNA/native 仅在 execute 的 worker 内创建和使用，不通过 Callback 把 native 工作送回 App，不传输 native 指针或句柄。

交付包括实际源码与逐文件代码量，区分作者手写 Kotlin、native/CMake、Gradle 声明和 SDK 生成部分，不以省略号、虚构 helper 或伪 API 声称完整示例。配置 UI 与执行 UI 使用简单日志和阶段结果，不新增通信管理器、注入机制或注册表。payload/finish 复用 Host 原选择、脚本生成及结果协议；本轮验证 payload 是用户批准的无害自定义脚本，输出标记和进程信息后正常退出，不执行默认 root manager 或系统修改。finish 保留原有顺序、alwaysRun、失败与取消语义，不能直接改成 Kotlin finally。脚本及文件需在 Run 接受时固定并进入 worker 可访问材料；不得把 App 私有绝对路径或活的 URI 当成跨进程可用内容。缺口不能以普通字符串日志冒充 native/shell 成功，也不能静默恢复旧 Host 协议。

删除当前 Diagnose 的测试专用发布项、fixture/native 多版本材料及仅服务它们的构建任务；逐项删除只引用这些产物的旧测试入口。独立 diagnose-plan-provider 和 Host 的通用测试不随目录名称被盲删：仅解除与已删除发布项的引用，若整个独立产物只有旧测试用途则列入同批删除清单。历史验证记录保留，不作为新实现 PASS。KernelSnitch 与无关未提交 UI 改动不触碰。

实施顺序：核清旧无害 handoff 在现行 SDK 的接法和删除消费者清单；重写唯一 Diagnose 的业务、UI与native；清掉失效依赖；经原SDK产物构建、原安装助理与后端选择器进入运行。在真实 Diagnose 链核对配置参数进入worker、JNA的UID/PID/nonce、native/shell阶段与日志、Callback原实例回显和取消清理；不重跑无关旧测试。设备依赖的native/handoff成功按原真机门槛，AVD只证明其实际覆盖的环境。用户已明确批准此重建范围和分别提供脚本的方向；补齐具体接线并完成差异审查后实施，不重新请求相同范围批准。

当前接线核对：AppContainer 的 payload/finish 仓库目前只接编辑/预览，AttackRuntimeHandle.execution 仅闭包调用 execute(param)；ProductRootScriptPlanMapper 暂无产品调用者。RootScriptRenderer/ResultCodec 与 Container FrozenPhysicalRunPreparation/LocalRunMaterializer 已存在，优先原位复用。此处属于尚未接通的产品行为，不把预览成功记作执行成功。具体替换接法如下；当前为已确认方向的实现细化，不能记作产品运行通过。

本轮删除消费者核对（实施前清单）：
- `bundled-plugins/diagnose/src` 中旧测试发布项及配套资源整套退出，由单一业务后端与必要JNA/native实现替代；原 Gradle moduleProbe、双JavaCPP、versionTwo、dataOnly产物任务删除，保留标准KMP/SDK/native接入并改为新业务产物。
- `bundled-plugins/diagnose-plan-provider` 当前四个业务类与双版本native任务均依赖旧Diagnose合同/native源；它是旧资格产物，不是新Diagnose业务必需Provider。删除其旧产物及settings/打包引用，不将旧测试能力搬进新示例。
- 专用消费者：`DiagnoseContainerDeviceTest`、`DiagnoseDesktopRuntimeTest`、`DiagnoseCallerRuntimeDeviceTest`、`DiagnoseProviderPackageContractTest` 中只服务上述旧发布项的用例退出；`DiagnoseTransferDeviceTest` 等其余名字匹配还需精确引用核对，清单不以名称当删文件授权。
- UI消费者：`DiagnosePluginManagementUiTest`、`DiagnoseAppContainerRunOwnerDeviceTest`、`DiagnoseRunPagesDeviceTest`、`DiagnoseInstallationAssistantDeviceTest` 的旧测试入口与身份匹配删除/改接新唯一后端。新验收通过正式安装/选择/配置/运行页面，不用控制器预设安装成功代替UI接线。
- Host/SDK通用实现、独立通用单元测试、历史证据、KernelSnitch与既存其他工作树改动保留。清理引用完成后才删除旧发布项，不能留下构建脚本对不存在的旧双版本产物的引用。

**本批具体接线。** `AttackScripts` 分别持有 `payload`、`finish` 两份脚本内容、冻结的 `RootScriptExecutionPlan` 及 `materials: List<AttackScriptMaterial>`；材料只含相对路径和现有 `ReadablePayload`。没有新的执行器或注册入口。原纯 plan/result/GLR1 codec 移入 SDK API 的 attack.script 包并更新消费者，Host renderer 继续使用它们，不复制第二套结果定义。插件可写出分别调用，也可拼接两份内容。

payload 在自身函数内打开结果文件、写 GLR1 头和有序 payload 事实，关闭 FD 后返回，正常末尾不退出外层脚本。finish 在独立函数内验证同一 run/generation 和精确 payload 前缀、恢复 required 状态，再追加 finish 及原 handoff/complete 事实。缺失、错序或无效前缀以非零失败且不写 complete，不补造成功；不依赖跨 shell 变量/FD，不增加第二份状态文件。原严格结果 codec 继续判定最终完整结果。

AppContainer 沿现有 handle 接线提供脚本准备函数；Run 接受时读取 T，随后在 IO 固定 payload/finish 仓库值及实际 URI/文件内容，复用 ProductRootScriptPlanMapper。材料以现有 ContainerFrozenPayload 捕获、保留和传输，经原 LocalRunMaterializer 到 worker；任一准备失败或取消均关闭已获材料，不启动执行。成功捕获后不再读取编辑器当前值。worker 使用本次已有 MaterializedRunWorkspace 的执行子目录及显式相对材料路径，不能传 App 私有路径或修改全进程 cwd/env。AttackScripts 的 worker 目录由现 Container 解码绑定；它不是 PluginEnv 的持久临时目录，不改 Context/Settings/Storage 冻结路径合同，回收继续归原 workspace owner。

Diagnose 的 native 借用显式传入的脚本路径和日志 FD；插件持有读写端与临时材料，native 持有其创建的子进程并等待退出/reap。native 和 shell 两路日志分别读取后批量 Callback 回 App；UID/PID/nonce、native 调用结果和 shell GLR1 分别核验。正常结束先停止子进程及日志访问，再关闭 FD、释放临时目录；取消沿已有 Container 取消与 worker 终结，不能以排空超时或新增生命周期管理器替代。具体实现与必要实际验证仍待完成。

### 插件复用公共 component（用户批准先于 Diagnose UI 实施）

沿现有 `plugin-devel/ui-api` 原位开放通用组件，不新增组件模块或 Host 转发门面。shared 中的通用按钮、文本、输入/选择、卡片、Badge、Dialog 及其纯视觉依赖移入此模块；Host 页面仍组合这一份实现。日志上传、权限选择、主导航及依赖 Host 业务的组合留在 shared，不把整个应用作为插件依赖。Diagnose 的最终 UI 等此入口接通后再编写，已完成的执行脚本/native 工作保留。

现有 LocalUiKit、双主题实现、UiMode/LocalUiMode、必要的主题 CompositionLocal、图标和 backdrop 辅助随组件迁移，统一归入现有 `org.lsposed.lsprivilege.plugin.ui` 子包，保持公开函数参数与行为语义，Host 机械更新导入且不留别名。Host 根主题及设置读取继续由 Host 提供；插件不自行选择另一套主题或初始化另一份局部对象。复用现 loader 的 plugin.ui Host 共享前缀，确保 Host 和插件命中同一个类及 CompositionLocal 实例，不把整个 Host UI 包导出。不能只让编译能引用、运行时却把主题库副本打入插件。

唯一 Gradle SDK 的现有 compileOnly 接线提供 ui-api；继续使用已有 plugin-ui-api 产物角色、版本事实和打包排除，Host 持有组件实现及其库依赖。使用项目已解析的 Compose/Miuix 版本，不升级库、不改变既有外观或交互。公共组件移除对 Host 配置仓库、控制器、资源命名空间及日志包装的反向依赖：少量库文案使用库自己的 Compose resources，日志使用现有 Log4j API，主题设置本身不迁入库。

最小作者用法是直接在 ConfigurationContent 中调用现 InputField/选择组件，在 Content 中用现文本和ActionButton等；无新注入、注册、主题切换参数或组件复制。公开组件抽取只保证现有Android/JVM源码目标，最终真实主题继承、Host开关和插件不重复打包需在新Diagnose链验证；编译或ABI dump成功不替代此观察。不重复已有无关页面测试，不因抽组件重排 Host 页面。

公共 UI 依赖闭包：Compose 沿既有 androidx/kotlin/kotlinx Host 提供路径；公开签名与主题状态实际使用的 Miuix (`top.yukonga.miuix.*`) 由 Host 同一类加载器提供。ui-api 的 api 依赖提供编译可见性，SDK compileOnly 与现打包排除同步，显式重复加入同一 Host UI 库也不打入第二份。jsoup/commonmark等内部实现依赖不因此全局化，其他插件私有库仍沿精确图。现 ABI generator 扫描新 plugin.ui 全公开面，file facade 只检查 Java 方法ABI；R8、PlatformDialogText及文档组件的expect/actual一并迁移。固定非作者design critic已关闭依赖闭包finding；实际构建、插件归档和主题运行证据待实施。
