# 设计意见

## 2026-12-28 作者职责自查（用户后续已批准所列收缩）

用户要求自查框架是否从插件作者手中接管过多工作，随后明确“剩下的也批准”；实施边界统一见 design.md 开头“作者职责收缩”。本次核对当前 SDK、生成器、Host 实际路径和 bundled 消费者，现按批准边界实施；不以 Diagnose 测试用例存在反推产品需求。

- **已决定删除：Host 插件升级协议及数据代切换。** 用户明确同域同插件共用 Settings／Storage，由作者负责兼容。删除迁移声明、执行／恢复、进度文件、schema/version 前进判据及专用用例；新旧数据写入可互相可见。正式边界见 design.md 开头“插件更新的数据责任”。旧 manifest 仍有 settings schema/default policy 和连续迁移链校验，必须计入清理，不只删除最新协调器。
- **已批准从通用 Resource 收缩：ResourceMatcher／ResourceCrudHooks。** AttackContracts.kt 的 ResourceType 另挂 matcherPoint/hooksPoint，PluginRuntimeContext 选择 SINGLE 实例，FileResourceLibrary 在 create/update/import 时先 normalize/校验、提交后回调。业务实现仍由作者提供，并非 Host 自己决定内容，但框架已经承担业务规则的调度、失败分类、原始/处理后内容关系。这两项入口默认null，并非所有插件被强制使用；当前定点搜索的具名作者场景在 Diagnose，不能据此证明所有插件都需要这套公共 CRUD 管线，也不能断定它们全部由本轮首次引入。建议业务校验／归一化留在作者自己的服务或普通 contribution，Host 只承诺基础存储与引用。用户已批准这项公开 API 收缩，与本批作者职责收缩一并实施。
- **用户纠正：OperationOutcome 是旧设计清理遗漏，不是本轮新增越界。** 用户明确指出该类型早应删除；不再把它列为待讨论的新增架构问题或因还有调用者而永久保留。清理必须同步接通 KernelSnitch/Diagnose 的现有调用者，业务结果由业务合同定义，通用 execute<R> 仍只负责交付 R 与基础设施异常；不得改变攻击行为或降低真实资源终结判据。ExternalEffectState 按实际业务消费者决定归属，不凭名称整体误删。ConfigurationDocument 同批删除：当前 Host 无处理消费者，空标记无需成为通用作者责任；该删除范围已随本轮补充批准确认。
- **已批准简化但不是直接抢夺业务：codec 重复支持声明。** SDK data.codec/canonicalCodec 静态支持与 ResourceCodec.supportedContracts 运行时事实重复；StandardBindingPlan 实际先筛选再构造，并核二者一致。这是有功能收益的双重责任，但作者不应长期维护相同常量两次；删除运行时 supportedContracts getter，以现有静态声明为选择权威；不改变调用者只申请contract子集、框架自动匹配来源的已定需求。不能简单删静态事实却继续承诺构造前筛选。canonical codec 仍有包内 Resource 消费者，迁移删除后不等于整个 canonical 能力可删。
- **警惕把自动构造限制升级成插件限制。** 现有 factory 只自动处理 Context、明确依赖及 EP 集合，标量或普通 List 不自动推断。用户已要求保留已有构造能力、不扩展 DI；不增加 nullable/default 注入规则或容器scope，不要求插件内部对象全部进入 Host graph。当前这些限制是自动构造入口的能力边界，不能据此禁止插件内部普通 Kotlin 构造。
- **保留真实基础责任。** 精确 Class/代码来源、多版本固定图、调用者可达期材料持有、用户显式选择和 SINGLE 歧义、真实 Contribution 集合、通用 Container 传输与进程终结、Host 管理 Resource/Artifact 的原子写入/revision/冻结/回收，都直接服务已确认需求。它们不能替作者判业务成功、语义兼容或私有存储布局，也不因本次削减就一并删除。

本节列出的收缩已获用户批准，生产实现与必要验证进行中；设计批准不代表实施或真机验证完成。

## 当前方向：调用者申请数据 contract 子集，自动匹配资源来源

状态：用户最新明确默认调用应只声明 contract 子集及必要定位参数，由框架自动匹配来源，不先取得具体来源 ref。撤回 b5aba7f9 的 ref 优先接口批准请求；ref 只保留为可选精确来源/修订定位。数据库/JDBC/GraphQL/ORM 等成熟能力须先评估，纯反射投影不再作为预设选型。2026-12-26 用户此前明确纠正“都是自动检测contract子集了，那么调用者应该知道自己申请的是什么”。撤回上一轮“统一查询是否覆盖插件自有存储，还是调用各插件不同方法”的二选一问题；不能以当前实现缺失反推这一需求待定。当前收口设计与实现差距，不把示例 API 或投影机制视为已批准实现，不继续按静态 codec 自动筛选组织上层资源访问。

补充：用户追问 `@ResourceSource` 的来源。该注解是主线程新提出且未实现的方案，不是现有标准或用户要求；撤掉默认作者示例中的这一前提。来源参与读取的公开关系优先核对已有 contribution/Operation 及成熟框架注册能力，不能把普通返回同类 DTO 的方法全部自动纳入，也不能把现有 factory 参数误当读取参数。最新源码接入事实与组件级候选仅维护在上述 ResourceLibrary 设计原段，不代表框架已选定或 Android 已验证。

最新批准：用户同意以 Room + BundledSQLiteDriver 管理结构化正文、索引、修订、引用及发布／回收状态，流式文件层缩到内容准备、打开和删除，并保留跨存储协调；最初只批准更新正式设计，随后用户明确“恢复”实施 Resource 原位替换。Document／Artifact 拆成两套物理仓库只是旧设想，不作为需求。不得新建平行 object store；共享旧账本与恢复层须在相关调用方全部切换后才能删除，本次不授权迁移其他调用方。正式职责、发布／冻结／回收合同及删除条件维护在 complete-plugin-host-non-ui/design.md §4；这取代此前数据库尚未选定的研究状态，生产实施批次 627e6d28 已接通 Room 持久化与原冻结调用链，结果见 gl-luo.2；动态结构化正文、字段投影与 typed 子集仍未实现，步骤7不因此完成。

### 已定要求

- 调用者申请明确、可类型化的数据 contract 子集；系统自动检测来源合同能否覆盖申请，沿既有 caller/domain 精确选择和 factory 取得来源，读取并投影为调用者申请的类型。调用者不用先猜数据布局、逐个挑 codec、resolve 具体来源 Operation 或制作来源 ref；需要定位记录时再提供参数。
- Host 托管资源和主动对外提供数据的插件自有存储都参与这条访问链。插件内部使用数据库、文件或其他方式由插件决定；不要求迁入 Host 数据库，不自动读取未暴露的私有数据，也不强制每个插件再手写 repository/adapter/interface。
- codec 只服务来源需要的编解码。原始内容和处理结果的不可变保存、metadata/revision/来源关系仍由相应存储 owner 承接；不能以整个 BLOB 的读回代替结构化子集访问。
- 字段覆盖与查询条件分别判断：拥有某字段不自动证明能满足任何筛选、排序或分页语义。用户已定的是子集申请和自动匹配；通用查询语言、查询下推、全量读取后投影的取舍不是本次自行新增的规则。
- 固定代码/入口不能冒充固定内容。需要内容冻结的既定执行场景，必须实际持有不可变 revision、一致快照或受控副本；插件普通本地访问实时数据保持自由，不恢复会话关闭使普通对象失效。

### 当前证据与待完成细化

ResourceLibrary.query(type) 当前只按 type.id 与 acceptedContracts 筛记录；read/freeze 面向完整内容。ResourceContractId 标识和普通 Operation 的 callable shape 目前都不能证明 Resource 字段子集投影已实现。PluginStorage 只提供路径，插件自有存储尚未接入上述统一访问。普通贡献、精确绑定、factory 和已验证原始字节保存可复用，但不能将这些局部成功记成子集访问完成。

技术细化仍在 complete-plugin-host-non-ui/design.md 的 ResourceLibrary 原段。主链已修正为“申请输出 contract 与参数 → 静态覆盖/参数适配 → caller/domain 精确选择 → 原 factory/读取链 → 投影”，并补充 Spring Data、GraphQL、Calcite、JDBC/TypeORM 的成熟机制核对；具体执行器选型仍待接入比较，不把 JVM 文档当 Android 证据。旧 ref 优先草案已被用户纠正取代，旧独立审查不等于新链实施批准。实际 schema/覆盖/投影及 Android 行为均未实现，步骤7未完成。

无当前实现上下文的 gpt-6.1-sol medium 已按该纠正给出同一最小链路建议。先前 ScanRecords 领域方法只是访问实现示意，不能替代自动 contract 子集机制。数据库持久化已按后续批准进入实施，不新增查询 DSL 或组件容器；具体 typed API 用法只在上述正式设计原段维护为待批准草案，不视为实施授权，步骤7保留未完成状态。

## 最新方向：优先评估精确依赖图与自研 Android 加载器，构造层比较 Koin 和直接生成 factory

状态：用户要求主线程按现有功能重新选型、按最新协作要求审查；**先不要改生产代码**。本节取代下文必须保留 Felix、包级解析及高级 DS 通道的前提，不直接批准替换实现。高级 DS 不是核心需求，不为它保留整个 Framework；历史资格只证明对应机制可行，不证明产品需要该机制。

- **需求与机制分开**：保留 contract identity/shape 兼容性、caller/domain 精确选择、SINGLE 冲突、完整贡献聚合、多版本隔离和冻结。当前检查未发现独立产品需求要求按包版本范围自动组合供应者；现有设计中的标准包解析属于方案选择，不能把 OSGi 的能力反推成需求。
- **优先候选**：Host 确定精确工件与合同绑定，生成或核验固定依赖图；Android 加载器执行明确的共享合同、平台与私有实现路由。构造层比较 Koin 与直接生成 factory，Koin 不作为必留前提。类/包名路由不等于包级约束求解。不恢复旧加载器按依赖顺序取第一个可加载类的行为，也不恢复整套旧自研容器。
- **同功能比较**：对照自研加载器加 Koin、独立 Resolver 加 Koin，逐项列出实际删除、保留、新增代码及测试。Resolver 不替代 Android DEX/资源/native 加载、业务绑定或冻结材料保留；单独列出 Resource/Requirement/Capability 投影、ResolveContext、候选检索、Wire 转加载图及诊断映射的成本。Framework、Connect、默认 DS 中转和标准包语义适配都是可删候选，需核对真实消费者。平台/API 检查、共享类型一致性和工件身份校验转移承接，不能随适配一起删掉。成熟构建、字节码和描述工具按价值保留，不将去掉 OSGi 等同重写所有工具。
- **维护量证据边界**：先前统计旧 PluginSetResolver/PluginModuleRuntime/Android loader 共 574 Kotlin 非空行（含注释），其中包含产品策略及加载职责，不能全部算作 Resolver 可替代量；新 AndroidClassSpaceGraph/AndroidBundleClassSpace 共 160 行，说明实际加载执行仍自研。现有代码与未完成候选不构成同功能净减行数证明，不拿最小资格程序冒充生产成本，不把取消旧需求的收益归给框架。

### 补充：Koin 与直接生成 factory 按真实消费者比较

用户明确要求重开 Koin 必留前提，不预先决定删除 Koin。保持 Operation 直接标记实现、扩展点/contribution 区分、显式发布、构造注入、完整聚合及 resolve 后普通调用的作者/调用者体验；不增加作者手写注册、Koin module 或另一套注解。

旁支读取的当前代码中，CallerDefinitionGraph 将所有定义注册为 `factory<Any>(StringQualifier(exactKey))`；Host 已提供精确依赖 key，DefinitionProviderRenderer 已生成 Context、普通依赖、贡献列表和具体构造表达式。PluginDefinitionProvider 的 `CallerDefinition.create` 使用 Koin `Scope.() -> Any`，生成产物直接引用 Koin qualifier。这证明本次检查的默认链主要消费按 key 查找与递归构造，不证明所有插件都不需要通用 DI；主线程须核对最新实现和真实消费者。

- **可删候选**：Koin 容器创建、定义注册与 qualifier 转换、生成入口的 Scope/qualifier 二进制依赖，以及仅为这些接线存在的平台导出和测试。删除注册后仍需精确 factory 索引；不把整个绑定计划、生成器、类型检查或冻结层计作 Koin 删除收益。
- **直接 factory 的新增责任**：执行已确定的构造计划，明确重复/缺失 key、递归构造、循环及失败路径诊断、并发下的构造状态、实例复用语义和引用持有。生成构造器/object/显式 factory 调用的必要 Kotlin 适配仍保留；不能以一个 Map 的 demo 冒充完整实现，也不能借此另造通用 DI 框架。
- **保留 Koin 的收益判据**：核对真实普通内部依赖图、共享实例、scope、延迟依赖或既有 Koin module 消费者，明确它能替代哪些自研装配逻辑；这些只是核对项，不新增需求。分别列出两条路线保留、删除、新增的生产代码和测试，未实现的净减量标为估计，不因库成熟或体积小就认定省维护。
- **共同验收**：保持 caller/domain 精确选择、contract shape、SINGLE、具体类 Operation 多版本 Class 身份和可赋值性；冻结后的构造不得读取 live 管理状态重选。factory 不缓存产出不等于无长期引用，须追踪定义、Context、查找闭包、加载器及材料的持有；不能用 Koin close 或新执行器关闭改变仍被调用者持有对象的语义。两条路线均不自动解决类型投影或晚加载 native。

请主线程将此补充纳入当前选型，按最新协作要求自检和适用独立审查后再决定设计调整。**本次只授权意见更新、比较和审查，先不要改生产代码；不把“允许比较直接 factory”当成“批准删除 Koin”。**

### 本轮必须验证的关键语义

1. **具体类 Operation 多版本**：作者直接标记实现，不强制拆接口或额外声明 Contribution。用同一 caller bundle 内不同 caller 选择同 contract/shape 的 v1/v2 验证实际 Class 身份与可赋值性；不同加载器的同名具体类不会因 shape 相同而统一。当前 canonical 合同类型及版本实现投影仍需实证，两种加载方案均不能自动解决，相关工具成本须共同计入，不能通过拆 caller bundle 缩小目标。
2. **精确依赖与共享类型**：确认跨边界 DTO/接口和签名类型的唯一来源、私有依赖多版本隔离、缺失及冲突诊断；明确依赖图来自哪里、如何冻结，不以“已有精确图”省略生成/核验责任。不自行新增第三方依赖或作者能力禁令；如发现真实包级组合需求，记录消费者与反例后再比较 Resolver。
3. **冻结与材料寿命**：固定代码、绑定、配置和资源，更新/禁用/撤出只影响新准备；验证调用者仍持有普通对象、准备结束或原安装逻辑撤出后的晚加载类、资源与 native。分别判断对象寿命、加载器可回收和物理材料回收，不能以 Koin close 或会话结束强制普通对象失效。
4. **真实完整链**：用实际插件产物串起 Operation、扩展点、多 contribution 聚合、PluginContext 和普通调用。合同 shape、SINGLE 及显式失效不回退保持独立检查；接口服务 demo、Resolver resolve 成功或 JVM 测试不能代替具体类及 Android 行为证据。

请主线程按当前最新协作要求完成作者自检和适用独立审查，基于现有功能提交可删层/新增代码对照后再调整正式设计与路线图；不沿用历史协作工具或模型设置作为当前授权。旁支本次仅更新意见并转交，未修改正式设计或生产代码，未宣称替代方案已完成验证。

## 先前方向：保留 Felix，默认业务发布直接接 Koin，DS 按需保留（保留 Felix 的前提已被重开）

状态：用户明确要求主线程按此方向核对、按最新协作要求审查后更新设计；**先不要改生产代码**。本节取代下文“默认业务发布必须经 DS Component”的实现建议，保留 Operation、扩展点/contribution、显式发布及简单调用体验。历史意见与资格证据只作沿革，不恢复已经被当前设计取代的对象寿命或逐方法关闭准入约束。

- **Felix 保留**：继续承担 Bundle 包依赖解析与 wiring；Android Connect、实际 DEX/资源/native 加载、精确类型身份和冻结类空间仍按现行要求验证。不把 Koin 当作模块解析器。
- **默认发布去掉 DS 中转**：Operation/contribution 的生成定义入口直接接 caller 私有 Koin。复用已有生成声明目录与 factory/definition，不新增作者手写注册表、全局扫描或另一套通用组件容器，也不改为手写 Activator 注册同一中转服务。
- **标准 DS 作为按需高级能力保留**：作者显式标准组件、动态 Reference、生命周期和配置服务由实际 SCR/ConfigAdmin 承接。默认插件不强制启动它们；高级能力必须有明确依赖、可用性及失败诊断，不静默删除作者要求或伪称已支持。去掉默认 DS 中转不等于删除 Felix 服务 API。
- **开发体验不变**：Operation 直接标记实现；扩展点与 contribution 清晰区分；保留默认 point/id 推导、resolve 后普通方法调用、完整贡献聚合及 PluginContext 注入。不增加 Component/Koin 注解、手工 module 或第二个 Gradle 插件入口。KSP/已批准构造工具仅保留业务声明、类型信息与必要 Kotlin 适配，不以删光工具为目标。

### 当前只读证据与可删层候选

旁支核对主工作树及 caller-factory-injection 实现分支：StandardDsRenderer 生成零参 PluginDefinitionProvider 组件及属性，未生成业务 Reference/激活回调；业务实例已由 CallerDefinitionGraph 的私有 Koin factory 创建。AndroidProviderPreparation 的 DS 消费集中于启动平台服务、跟踪/等待 provider、组件 DTO 与 component.id 归属核验。OsgiContextBinding 在检查范围内只有测试调用；ConfigAdmin 更新/删除及原生 DS 构造存在资格测试，但未发现默认 bundled 业务对这些动态能力的独立依赖。主线程须核对最新代码，不能把此范围内的未发现推成所有插件都无消费者。

可删候选：默认业务 DS XML、自动 DS extender requirement、provider ServiceTracker 与轮询等待、ServiceReference 借还和组件归属中转、默认 SCR/ConfigAdmin 启动及对应平台工件 staging。StandardDsProcessor 不能整类机械删除，声明检查/contract/factory 生成应保留；AndroidBundleRequirements 保留平台能力及作者显式要求。AndroidComponentServices、平台变体生产及原生 DS 测试是否转入按需通道，按真实高级消费者判断，不一并抹掉。声明目录复用 definitionProvider 等事实，去掉 componentResource 等默认 DS 专属字段；稳定 publication 身份与精确内容身份不能因改名丢失。完整集合、类型与工件核验用直接定义入口承接，不能借删中转降低验收。

### 主线程必须核对的语义与审查范围

1. 多版本入口通过精确工件/revision 所属 Bundle 加载，不使用全局 Class.forName 或按类名合并；保留实际 Class 同一性、可赋值性、contract shape 和 Felix wires 核验。
2. caller/domain 的完整候选、SINGLE 冲突、显式失效不回退继续由 Host 处理；Koin 使用私有容器与精确 publication key，不依赖全局接口覆盖或遍历首项。
3. 目录、定义、配置、绑定、代码及资源来自同一次 capture；更新/禁用只影响新准备。缺失或错误入口具名失败，不漏掉贡献，也不在构造时回读 live 状态重选。
4. 元数据阶段不执行业务 factory 来探测类型；直接生成入口不进入全局缓存，避免 provider/Class/构造闭包成为插件 loader 的永久根。普通对象仍由调用者持有，材料 transfer、晚加载资源/native 和最终回收责任不因移除 DS 消失；不恢复按会话关闭使普通对象失效的旧规则。
5. 用真实 diagnose 与独立贡献产物验证：默认无 SCR/ConfigAdmin 的完整聚合和普通调用、多版本类型身份、冻结前后管理变更、发布完整性、准备关闭/原安装回收后的晚加载，以及显式高级 DS 的独立通道。既有 DS 通过证据不当作新链已通过；本意见未实施或运行新链。

请主线程据上述消费者清单与语义核对结果，按**最新协作要求**完成作者自检和适用独立审查，再同步 design/specs/路线图。当前会话记录中的最新协作纠正为不再采用 Daybreak，设计及设计审查使用 gpt-6.1-sol medium；以主线程最新明确指令为准，旁支不启动或接触子智能体。本次仅授权意见转交及设计核对/更新，**不授权继续修改生产代码**。

## 先前方向：保留业务概念，底层使用 DS Component（默认底层建议已被取代）

状态：用户明确要求据此重新评估设计。本节取代下文直接以标准 DS 注解替换业务声明的推荐；下文资格证据保留，不因方向调整失效。本意见不直接修改正式设计或授权删除生产接口。

- **保留清晰区分**：`@Operation` 直接标记供调用者使用的业务实现，不强制拆成接口与实现，也不额外标 `@Contribution`；extension point 定义插件参与的扩展合同，`@Contribution` 标记该扩展点的贡献实现。不能为了统一底层，把开发者面对的概念全部改成无差别的 Component。
- **保留显式发布规则**：仅发布明确声明的 Operation 能力或扩展点贡献；实现类额外实现的普通接口不能自动成为公开服务。薄适配明确生成发布类型列表，不能沿用裸 `@Component` 默认发布全部直接实现接口的行为，也不能把 Operation 的发布前提改成必须存在单独接口。此处指服务发布，不等同包导出或不可信代码隔离。
- **底层交给 DS**：组件创建、依赖注入、绑定、激活和停用由 SCR 承担；作者默认使用业务注解，不必重复填写等价的标准组件声明。
- **KSP 只保留必要薄适配**：业务声明翻译为标准 DS 描述、显式发布接口选择和必要的 Kotlin 构造形态适配；不再以删光 KSP 为目标，也不因此保留重复的实例容器、生命周期系统或通用方法分发器。
- **调用体验保持简单**：保留 `resolve<T>()` 后普通方法调用，以及清楚的贡献集合获取入口。Host 继续负责 caller/domain 选择、调用准入、完整集合、冻结及资源 owner；通用 Container 独立评估。
- **兼容与隔离不因换底层丢失**：保留基于 contract 的兼容性和原隔离域业务语义；`SINGLE` 由 Host 显式检查歧义，不使用 DS 服务排名替代业务选择。具体规则及多版本验证见下文。

主线评估要求：以真实 Kotlin 的 Operation、扩展点、多贡献聚合和 PluginContext 注入示例，重新核对作者理解成本、重复声明及最小适配职责，列出可删与必留逻辑后再决定正式设计调整。既有标准 DS 资格测试可作为底层可行性证据，不能作为必须删除业务标记的理由。

### 补充纠正：Operation 直接标记实现

旁支上一版示例把 Operation 写成接口，再用 `@Contribution` 发布实现，增加了用户不要求的拆分；用户明确纠正为直接标记实现。目标示意如下，不代表当前工具链已验证支持：

```kotlin
@ExtensionPoint
interface TextCheck {
    fun inspect(text: String): List<Finding>
}

@Contribution
class TodoCheck : TextCheck {
    override fun inspect(text: String): List<Finding> = TODO("业务检查")
}

@Operation
class ScanOperations(private val context: PluginContext) {
    suspend fun scan(text: String): List<Finding> =
        context.extensions<TextCheck>().flatMap { it.inspect(text) }
}

// 调用者不需要额外合同接口或显式调用包装。
val findings = context.operations.resolve<ScanOperations>().scan(text)
```

主线须验证具体类服务发布、类型化 resolve 和调用准入如何共同成立，特别是 Kotlin 默认 final 的类/方法、suspend 真正完成前的在途持有及关闭后拒绝新调用。不能直接套用接口代理结论，也不能为方便代理强制作者拆接口、额外标 Contribution 或手写准入包装。底层实现选择、必要薄适配及尚未证明的形态应明确列出；冻结、选择和资源 owner 要求不降低。

### 补充要求：contract 兼容性、隔离域与 SINGLE 冲突

用户明确要求保留基于 contract 的兼容性，而非以插件/Bundle 版本或 Felix resolve 成功代替。沿用原 contract identity/shape 语义：相同 ID、相同 shape 表示结构兼容；相同 ID、不同 shape 在需统一该合同的有效合同空间中报告冲突。结构兼容不证明业务语义兼容，也不意味着不同加载器的 Class 自动成为同一类型。原规则入口为 [SDK 合同与兼容](../plugin-sdk-exact-design/design.md) 和 [架构设计](../plugin-architecture/design.md)。主线须据此重评当前设计中删除全方法 shape 判据的决定，不把包版本/uses 检查当作等价替代。

保留原隔离域业务语义：精确入口安装与 Host domain 标识、全局启用与 domain 启用同时满足、按 caller/domain/contract 选择精确实现；准备期完成绑定，执行固定该集合，后续更新/启停只影响新执行。同一 domain 的不同 caller 可选同一合同的不同实现。持久 domain、执行会话、Bundle 类空间与 framework 实例是不同概念，不应简单一一对应。原语义见 [生命周期与隔离域规范](../plugin-sdk-exact-design/specs/plugin-lifecycle-trust/spec.md)。

`SINGLE` 在当前 caller/domain 的有效候选和显式 binding 上检查：无显式选择且多个有效候选时报告冲突；有显式选择时核验并绑定该精确贡献；选定贡献缺失、禁用或不兼容时报告绑定失效，不按 DS ranking、加载顺序或其它候选自动回退。必需项无候选则报告缺失。合同兼容与贡献唯一性分别检查：两个贡献即使 shape 相同，仍是两个候选，不能合并实现以掩盖 SINGLE 歧义。Host 确定选择后再配置标准服务绑定，并核对实际获得的组件。

主线重点验证 Operation 直接标记具体实现时：

1. 同 contract/shape 的多个实现版本如何保持正确的调用类型身份；不能以相同类名或 shape 哈希冒充同一 Class。
2. 同一 domain 的不同 caller 如何精确绑定不同版本，以及单个 caller 的静态类型与实际对象如何一致；不能为方便代理强制拆接口。
3. 不同 shape 的合同冲突和 SINGLE 候选歧义分别在哪里发现、如何报告，显式绑定失效不得回退。
4. 更新、禁用或卸载后，旧执行继续使用原绑定、类空间、配置及晚加载资源，新执行使用新选择。

Host 保留业务兼容检查、显式选择和结果核验；Felix 承担通用包依赖解析及类空间连接，DS 承担组件管理。需要的合同描述/薄适配不等于恢复整套旧 dispatcher 或自研加载器。以上是要求与验收方向，不声明现有实现已经通过。

## 先前意见：接口作为扩展点，标准 DS 组件作为贡献（推荐已被取代）

状态：旁支讨论提出，待主线评估；不代表已修改设计或实施授权。

建议直接用接口识别扩展点，用标准 `@Component` 声明贡献。贡献名称默认采用 DS 组件名（实现类全限定名）；只有需要稳定名称、选择发布接口或区分同接口的不同用途时，才显式填写 `name`、`service` 或限定属性。

普通作者只需写接口和 `@Component class TodoCheck : TextCheck`，无需重复声明 `@ExtensionPoint`、`@Contribution`、point/id。由 bnd 生成标准 DS 描述，删除对应的自研 KSP 翻译和推断逻辑。依赖注入使用标准 `@Activate`／`@Reference`；调用者继续普通方法调用，按类型获取贡献集合可由薄 SDK 门面提供，无需 KSP。

保留边界：Host 仍负责 caller/domain 选择、完整集合、冻结与生命周期；组件名不能单独作为跨插件版本的精确身份。Operation 准入桥、object／factory 适配和通用 Container 单独评估，不因本意见直接删除全部生成器。

评估重点：用真实 Kotlin 作者工程验证标准注解、聚合和调用体验，比较剩余自研量；不为了保留现有 KSP 而强制保留重复声明。

## 先前主线评估与资格结果（保留证据，推荐按最新方向重评）

结论：推荐下一次作者合同修订采用标准 DS 作为普通贡献的默认入口。此处记录建议与证据，不修改当前已批准作者合同，不授权删除生产 API/KSP。标准 Bundle、Feature、Repository、Android发行链继续适用。

`StandardDsAuthorQualificationTest` 使用真实 Kotlin 源码、独立 API/两个贡献/聚合工程，无自研声明注解，也不配置自研 processor；经过正常 Android 插件入口、bnd 和 D8 生成发行物。主机 probe 使用 Felix 8.1.0/SCR 2.3.0 实际构造组件并调用普通方法。隔离已提交源码及本批差异的测试退出0；具体命令和提交证据归 gl-luo.1。当前构建 convention 仍应用 KSP 插件，这个资格只证明不需要自研声明 processor，不把尚未删除的工具依赖说成已删除。

最小 Kotlin 作者形态如下，接口可直接放在独立 API 工件：

```kotlin
interface TextCheck { fun inspect(text: String): List<Finding> }

@Component
class TodoCheck : TextCheck {
    override fun inspect(text: String) = listOf(Finding("todo"))
}

@Component
class ScanService @Activate constructor(
    @param:Reference(cardinality = ReferenceCardinality.MULTIPLE)
    private val checks: List<TextCheck>,
) : Scan {
    override fun scan(text: String) = checks.flatMap { it.inspect(text) }
}
```

另一个真实组件用 `@Activate constructor(@param:Reference private val context: PluginContext)` 注入上下文。XML中的服务类型、构造参数索引和多重引用由bnd从真实Kotlin字节码推导，未手写对应XML。普通无参贡献只需一个标准注解；上下文构造注入比当前单个 `@Contribution` 多 `@Activate` 与 `@param:Reference`，是需要明确接受的作者体验取舍，不宣称每种用法都减少字符。

| 职责 | 建议处理 | 边界 |
| --- | --- | --- |
| 普通接口的扩展点声明、贡献扫描/合同推断、DS XML生成 | 采用标准接口与Component；删StandardDsProcessor/Renderer对应翻译 | 尚未执行删除；同接口不同用途仍需标准属性/filter或具名门面 |
| 组件构造、依赖注入、激活和标准描述 | 交给bnd/DS/SCR | service默认取直接实现接口；继承、限定发布或稳定配置名需要显式service/name |
| 调用者resolve及集合获取 | 保留薄SDK门面；按类型的便利重载无需代码生成 | 现有Operations.resolve(Class)本身不依赖注解；Host实际接线未因此自动完成 |
| 普通Operation调用准入、在途许可和关闭后的调用拒绝 | 保留语义，单独评估最小代理实现 | 不能因DS取得原始服务对象成功就删掉该语义；当前全量method-key dispatcher不是必须保留的实现 |
| object、顶层/static factory或既有实例发布 | 分别评估标准显式适配或限定生成 | DS ComponentFactory不是接管任意Kotlin factory返回对象；本资格未证明这些形态 |
| caller/domain选择、完整集合、冻结、精确身份与资源owner | Host继续负责 | 组件名只是一部分身份，仍需实际工件/revision/configuration |
| 通用Container与映射工具 | 独立按原路线评估 | 此意见既不要求它依赖Operation，也不证明其生成工具能删除 |

资格特意观察A先就绪、聚合构造后B才到达：默认static reluctant MULTIPLE仍消费A；重启聚合后才消费A/B。这证明直接标准注解可完成构造与本地调用，也证明不能用服务可见数量或owner已激活替代实际完整集合检查。测试中的重启是反例验证手段，不是有状态冻结执行的恢复方案。

证明范围：Android工件与标准描述生成、主机JVM的真实SCR构造和普通调用。尚未证明Android Connect加载、Host caller/domain配置绑定、精确PluginContext目标、多版本冻结、晚加载native、调用准入/取消/清理以及object/factory适配。JVM probe为语言/组件资格使用的共享exports和模拟Android capability不作为生产后端政策。

若采纳，正式差异应集中修改design的作者声明主线、对应规范/示例及步骤1、3的适用任务，不重开已验证的通用发行链；具体差异按原设计审查与批准规则处理。当前不因这份评估替换生产接口。
