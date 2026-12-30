## Why

2026-12-28用户已同意以旧统一模型更新正式设计和路线图：唯一Gradle DSL与现有功能保持，默认MF／Feature／Repository／code-space描述层原位退出。本轮只设计，生产代码不得修改；当前权威见design.md#unified-plugin-model与#roadmap。

用户要求按真实现有功能重评插件运行架构：保留最简业务标记、精确选择、contract兼容、多版本与冻结，不再将OSGi包级求解、Felix必留或高级DS当作需求。优先比较精确依赖图＋自研Android加载器与独立Resolver/Felix的同功能职责和成本；历史投入、资格与标准能力不能反推产品需要。

## What Changes

本轮用户确认并要求更新设计：插件可选实现 displayName/description/icon，复用自身 i18n，经 context.manifest 统一访问；静态加载事实保持 plugin.conf 权威。冲突页默认显示 contract 名（可用译名，否则原名或 ID），每项只显示当前插件或待选择，点入单项选择并返回总览统一保存，所选插件和候选默认展示完整包标识 group:artifact 和精确版本；只有签名及实现细节收起。只设计与审查，生产实现尚未授权；目标合同见 design.md#plugin-manifest-presentation。

本轮设计目标：增加可访问插件结构化对象，公开只读 manifest 与 Operation 描述/获取，保留直接 resolve；冲突选择归 Host 准备阶段，插件管理页提供入口，不增加独立隔离域 Tab。复用原目录与绑定记录，不公开环境图；用户补充 resolveAll 与相对编译引用来源的 ORIGINAL/COMPATIBLE 查询，来源不足明确未确定。SDK 统一生成 JVM class API 引用产物，编译消费者/第三方实现与包内 API 同源，Android 通过既有 D8 派生运行 DEX；API JAR 仅含生成合同及来源，DTO/实现/依赖由仅编译期视图提供，运行时复用精确插件材料，不递归抽取类型实现闭包或重复打包。SDK 核心及产物协议不依赖构建系统；现有 Gradle 是薄适配，Maven 专用适配按需，Ant 可调用共用工具，本批不新增这两套实现。自动记录精确材料与入口引用事实。Host 按实际入口需求准备，不能将未使用合同当必需；未知动态形态的具体准备边界需在实施前关闭，详见 [设计](design.md#operation-access-and-host-choice)。用户先批准并实施构建系统无关 SDK 核心、现有 Gradle 和真实 bundled 引用链，随后批准按入口引用事实及 Host 冲突选择。本批接通原 PreparedCaller/StandardBindingPlan 的入口准备及 PluginManager 原域选择写入；插件对象与选择 UI 等后续目标不计作本批完成。

推荐Host从真实构建产物、同源业务声明与同次caller/domain选择生成并核验精确依赖及类型来源图，Android loader只执行固定路由，构造层本轮推荐直接生成factory，按精确publication key执行既有构造与注入事实，该差异已获批准。删除Framework/Connect/默认DS中转及SCR/ConfigAdmin平台作为目标必需层；保留完整集合、shape/SINGLE、Class可赋值性、平台/工件身份检查、管理事务、Context及材料owner。高级DS不是核心需求，不为它保留整个平台；不宣称新链支持任意DS输入。保留Gradle/AGP/D8/KSP/ASM/NDK等实际处理能力；统一plugin.conf承接产品描述，原签名catalog直接指向精确包，Feature/Repository转换退出。

Operation直接标记具体实现，扩展点与Contribution清晰区分，普通resolve/extensions及sync/suspend调用保持，不强制接口、Component、Koin注解或手填注册表。唯一公开SDK入口org.lsposed.lsprivilege.plugin-sdk真实源码/配置归plugin-devel，不新增SDK入口或buildSrc实现；KernelSnitch直接Operation，业务验证统一真实bundled Diagnose及独立贡献。

具体类多版本已在正常SDK产物与原Host固定图中接通，既有证据归gl-luo.3；本轮保留实际Class可赋值性及API/实现投影，不因统一描述重开该已解决问题。原始提案曾将其标为UNKNOWN，该判断仅属历史；新输入链仍须在真实Diagnose受影响调用中验证身份保持，不能用接口demo或拆caller bundle替代，也不增加独立资格工程或全局前置门。

普通实例由调用者引用持有，图不可达后才具GC条件，不承诺立即回收；管理更新/禁用/逻辑撤出及准备结束不使旧对象失效。完整冻结材料经互斥transfer交给loader/对象图及实际工作owner，覆盖晚加载class/resource/native；对象GC、loader回收与物理资源终结分别验证。

Container通用execute { ... }、原返回R与自动捕获/映射保持后续需求；不要求Operation root/DTO/Serializable。Android全部功能及UI完成后才补Desktop actual。

## Capabilities

- 修改managed-plugin-runtime：显式业务发布、完整贡献聚合、精确绑定及固定图执行；保留普通对象与材料寿命、数据/物理运行合同。
- 默认OSGi描述适配亦退出：统一发布单元/模块模型承接业务事实，删除Feature副本校验、code-space猜边和XML/LDAP候选转换；成熟构建工具保留。
- 同功能删除/保留/新增职责、测试成本、未知及推翻条件统一见design.md §2、§7–§10。

## Impact

影响plugin-devel SDK/生成及构建、Android加载与准备、Host组合根/Context、类型身份及材料owner；管理/Repository/数据与物理执行未变职责复用。旧.glplugin及旧runtime入口在真实消费者切换时断开并按删除映射退役，不先清空WIP。

用户已批准3c6167a4的固定图/Android加载器/Koin设计并曾恢复实施；后续构造层比较已完成独立审查，用户已批准a8e5191b直接生成factory并恢复实施，固定图加载架构不重开。新实现接替原职责，随批退役旧入口及重复层；历史批准和DS/Connect/IR/Koin资格保留原范围，新固定图及具体类多版本未实现未验证。Beads由Lead同步，路线图仍在design.md#roadmap，批准不等于实现或产品验证完成。

构造层比较见design.md §4：现有Koin只消费exactKey factory和递归get，生成器已决定Context、普通参数、完整贡献列表与具体构造表达式。直接桥删除容器注册、Scope/qualifier ABI及仅绑定它们的依赖；新增精确factory索引、同次构造重入循环诊断、并发独立路径及失败清栈，保持每次请求构造和显式object/factory身份，不缓存半成品或擅自关闭已逸出依赖。未发现默认single/scope/lazy消费者不等于禁止插件自用DI；KSP、绑定、SINGLE、类型和材料不计作DI删除收益。替换同一内部入口并迁走消费者后退役旧桥，不并排新建第二链。

本轮Android Host页面合同修订仅授权设计与审查，暂停相关生产实施：静态产品信息与context.manifest同源、普通PluginUi contribution、同一AttackSession状态及页面外准备owner；参见 [共享合同](design.md#host-ui-contracts) 与 [统一页面设计](../ui-followups/host-pages.md)。不新增实例管理层、更新协议或服务器。
