## Context and scope

> 最新用户裁定（2026-12-23）：普通业务实例归调用者持有，框架只负责代理、注入和实例化；对象图不可达后按JVM/ART GC回收。撤销普通Operation逐方法关闭准入及缓存对象关闭失效要求，不采用调用块API。默认不经SCR交付普通对象，显式高级DS仅管理自身服务，不能为保留旧选型而让全局registry强持有业务实例。运行任务与外部资源的确定终结仍独立管理。

> 当前授权：本轮仅修订与独立审查设计。用户要求保留Felix，默认Operation/contribution定义入口直连caller私有Koin，标准DS仅按需高级能力。默认DS实施暂停，现有生产WIP保留；新默认链未实现、未验证。Android-first原路线及证据沿革保留，不能把旧DS通过记作新链PASS。

> 用户最新裁定：默认factory的有限IR替换已批准，由现有SDK Gradle插件自动带入，不要求作者增加第二个plugin ID或注解。立即删除`plugin-devel/examples`独立工程；后续测试用途统一加入真实`bundled-plugins/diagnose`，由实际bundled插件及正式安装/调用链承接。下文scan工件、类名及既有验证记录仅指此前局部资格历史，不再作为后续实现/验收入口；不将其整套迁入diagnose或另建替代example。作者说明中的代码片段不构成独立可执行示例工程。

<a id="scope"></a>

本次使用CDA REVIEW增量重评业务概念与底层机制的分工。feedback.md最新用户方向取代先前默认标准DS作者推荐；9ecac523资格仍证明显式高级Kotlin/DS原范围可行，不作为删除业务标记的理由。旧实现、迁移成本与生成文件数量都不是目标；以作者理解成本、显式发布和成熟框架接管范围判断。此前批准及资格来源保留在Beads，Felix底座、通用Container和Android优先顺序不重开。
两份用户材料是重审输入，不是每条建议的自动批准。真实需求从[当前需求账本](../plugin-architecture/design.md#current-requirements-ledger)、[SDK业务场景](../plugin-sdk-exact-design/design.md)、[Host非UI消费者](../complete-plugin-host-non-ui/design.md)及实际 Diagnose/独立Provider恢复。旧文档中的实现限制在下表逐项重判，不沿用“既有合同一律不可改”的前提。

| 仍需交付的结果 | 来源与证据性质 | 不据此保留的旧机制 |
| --- | --- | --- |
| 可信插件，builtin/外部同路径；独立安装启用、多版本共存 | 需求账本 USER-STATED | 专有包协议、固定模块类层级、sandbox |
| 插件自定义具名扩展点→独立贡献→全部适用贡献聚合→普通服务；静态发现与按需激活分离 | 用户重申IDEA/VSCode参考；AttackContracts的providerPoints等真实consumer | 删除旧EP容器不等于删除扩展机制 |
| 普通同步/suspend本地调用最简；不同业务caller可选择不同provider | 用户原要求、Diagnose/Provider及binding消费者 | 强制Operation注解、每方法dispatcher、全局禁止默认选择 |
| 选定执行的代码、配置、资源不随管理升级/卸载变化 | 用户冻结要求；晚加载native反例 | 第二份模块求解器、每持久domain一framework |
| 显式App UID/Shizuku等物理执行；普通R/业务自定终态与未交付结果区分 | 需求账本用户纠正、Diagnose session | 普通方法透明RPC、Container只允许Operation root或固定OperationRef格式 |
| 原始bytes为权威、稳定数据contract、显式转换、统一查询、copy-on-edit、成功保存再选择 | 需求账本 USER-STATED | 通用Service容器、自研组件codec注册机制 |
| Provider只产出值，UI切换保留业务准备；文件/设置/日志/语言能力 | 实际Diagnose及独立Provider | 巨型PluginContext、每界面独立runtime |
| JNI/JNA/System.load/loadLibrary及本地原生引用自由 | 需求账本 USER-STATED | 同进程数据强制编码、Host绑定业务symbols |
| 取消/在途工作/清理失败有owner，不能改写已交付业务结果 | Host runtime实际消费者 | 同一对象由DS和Host各维护一套终结容器 |
| 远程发现/更新、离线分发、全部ABI、data-only、未知文件usage、数据迁移 | Host非UI已具名需求 | catalog.json通用资源模型、旧manifest整包塞扩展 |

没有查到“每个逻辑domain必须隔离静态变量”的用户裁定；该隔离不能冒充需求。Custom具体语言引擎仍未选，不为它预建跨所有语言的动态值协议。不同版本可变数据如何并发迁移是业务事务问题，不是Bundle版本或DS scope自动解决的能力。

## Decisions

<a id="capabilities"></a>

### 1. 核心主线与作者体验

模块底座保留Felix Framework；默认业务定义直接交caller私有Koin，不经过DS服务注册。SCR/DS与Configuration Admin只用于作者显式要求的高级标准组件/配置服务。bnd负责标准Bundle及显式DS输入，Feature描述独立业务插件，Repository XML描述工件。Android仅自研公开Connect后端。Host保留选择、运行owner、工件保留与物理执行适配。Feature Runtime、Subsystem、Region、Atomos不作为必需层；不是因为迁移成本，而是没有替代Android安装和执行owner，且增加管理政策。

| 能力/旧限制 | 本版决定 |
| --- | --- |
| 业务服务类型 | Operation标识供caller直接使用的业务能力；ExtensionPoint标识插件参与的扩展合同；普通内部接口不因被实现而自动发布 |
| 组件实现与依赖 | Operation实现单标记，扩展点合同与Contribution分别声明；薄适配保留明确发布与构造事实；成熟框架负责实例化/注入，调用者持有业务实例，框架不建立长期强实例缓存 |
| 构造参数 | 原无参/PluginContext构造保持简单；固定服务或集合构造按业务合同由成熟注入能力承接，不复制注入容器；不得因此转移实例所有权 |
| object、companion、顶层函数、已有factory | 能力保留；仅对实际Kotlin构造形态保留限定生成适配；已批准默认factory IR由唯一SDK插件自动带入 |
| 原Operation/Contribution/ExtensionPoint | 保留显眼业务区分；KSP保留必要声明翻译、发布接口选择、Kotlin构造适配，不以删光KSP为目标 |
| 默认选择/ranking | 未显式选择且业务声明允许默认政策时，可在开执行前选择并记录；显式及冻结选择永不被ranking覆盖。需人裁定的业务入口仍呈现歧义，不随机运行 |
| 动态服务 | 非冻结管理/发现或明确可变辅助服务可用DS动态策略；执行图的业务引用固定，不把static reluctant误当快照 |
| 反射/公开Service API/Custom禁令 | 删除泛化禁令。受信任插件可用OSGi和JVM能力；默认SDK只暴露方便使用的入口，不宣称隔离恶意代码 |
| OSGi模块能力 | 采用标准Import/Export/uses和版本范围；不另造低能力发行profile。平台无法承接的特性必须列明真实缺口，不能靠旧全局禁令缩减目标 |

完整OSGi发行平台不是本轮需求；fragment、weaving、运行中refresh等没有具名消费者时不预建，也不声称Android已支持所有可选特性。这里撤销的是无依据的全局禁令，实际支持矩阵仍由平台与消费者资格确定。

默认作者不必同时标记业务注解和等价Component/Activate/Reference，也不手写DS XML、实现类清单或普通用途的LDAP。默认Operation/contribution不生成标准组件。标准组件只由显式高级输入使用，不替代业务声明。只有业务选择/具名用途/稳定身份确需作者说明的信息才保留显式参数。

| 使用者 | 默认入口 | 底层承接 |
| --- | --- | --- |
| Operation作者 | Operation直接标记实现class；原有其他形态逐项资格 | 发布明确具体类型；普通final/suspend方法按Kotlin原生语义调用，不为关闭拦截改写方法 |
| 点owner | ExtensionPoint合同、ExtensionPointName与extensions(point) | 完整适用贡献集合由Host选择与冻结，不按ranking缩为一个 |
| 贡献作者 | Contribution类/已承诺factory；唯一业务合同可推导point，id默认实现名 | 薄适配写明确业务发布类型及definitionProvider入口，非业务辅助接口不附带发布 |
| 普通调用者 | resolve<T>()后普通同步/suspend调用 | 不强制改名get、withService或逐段借用块 |
| 需要context的作者 | 原PluginContext构造 | 生成构造定义，caller私有Koin按精确key注入本provider的Context |
| 物理执行caller | container.execute { 普通或suspend代码 }，返回原R | Container独立，不要求OperationCalls/DTO/Serializable |

唯一公开构建入口为`org.lsposed.lsprivilege.android-plugin`，真实SDK源码/配置归`plugin-devel`，根`buildSrc`仅薄bootstrap以保持IDEA单树；旧producer ID/实现待真实bundled切换后同批删除，不把旧.glplugin包装为标准ZIP。KernelSnitch直接标记具体Operation类，不增加interface+Contribution拆分。真实业务测试以Diagnose及独立Provider为入口，不恢复example。

### 2. 唯一选择权威、打包与合同Class身份

**信息唯一权威：**

| 信息 | 唯一拥有者 | 删除的重复描述 |
| --- | --- | --- |
| 扩展点类型、用途与消费基数 | ExtensionPoint业务合同、具名点与consumer需求；必要投影写入标准描述 | 作者重复填写同一业务事实或维护第二份实例图 |
| 代码贡献身份与构造描述 | 业务注解 → 同源声明目录/生成定义入口；标准DS为显式高级输入 | 双写业务注解与等价Component、手工实现类注册表 |
| 类、包、imports/exports/uses、bundle版本、组件描述 | 源码/API工件 + 同源构造/类型元数据，bnd处理标准Bundle及作者显式DS输入 | plugin.conf里的模块连接/实现位置，以及手写OSGi镜像 |
| 一个独立安装/启用业务插件所含bundles和默认配置 | 标准Feature | 专有通用插件发行模型；group仍仅分发组合 |
| 工件内容摘要、大小、URL、capabilities/requirements | Repository XML / osgi.content | catalog.json工件列表模型 |
| 业务入口展示、Resource contract/迁移、平台native/data/i18n文件用途 | 小型具名Feature扩展或独立schema工件 | 不把旧plugin.conf原样嵌入扩展 |
| 用户显式选择、默认选择政策、运行实际结果 | Host业务选择记录及冻结执行记录 | 覆盖所有服务的第二注册表/实例容器 |

**contract兼容性仍是业务规则。** contract声明为源码权威，生成identity/shape描述；同ID同shape表示结构兼容，同ID不同shape在需统一的有效合同空间报告冲突。shape沿原方法签名集合规范化语义，不以插件版本、包版本、bnd baseline或Felix resolve成功替代；结构兼容不证明业务语义，也不证明Class身份相同。两份兼容贡献仍是两个实现候选，不能合并实现以消除SINGLE歧义。元数据投影不恢复旧通用method-key dispatcher。

**具体类类型身份须落实到实际构建与wiring。** Operation作者仍直接标记实现，不强制拆API接口。不同版本同名原类各有Class身份，all-open分别生成子类也不会统一这两个父类型。不同caller bundle可由标准包wires分别连接对应版本，但这不覆盖同一bundle内两个caller分别绑定v1/v2：一个类加载器不能把同一FQN当作两个独立类型。不得以拆分caller bundle或改变domain定义缩小此目标。

下一项真实接线将以同bundle的两个caller、同contract/shape的v1/v2为输入，实现可共同赋值的合同类型与各版业务体。候选是工具生成canonical具体API类型，构建期将版本实现投影为该类型的子类；成熟字节码/metadata工具负责读写，项目仍负责构造链、字段/初始化、自类型、继承、方法及DTO闭包投影规则。它不是仅靠薄KSP描述即可完成，当前未证明；不因候选而预先实现一套通用类重写框架。若实际接线发现更少自研的可行路径，以相同输入和语义替换。作者代码和调用类型不改，不能用接口服务demo替代。

跨插件真正共享的DTO/接口继续用明确API工件；API来源可为源码、Maven或离线工件，不限定中心仓库。对每个实际typed调用核验目标可赋值性、原类及签名类型来源、Felix实际wires；不要求所有互不相交类空间的类型全局同一Class。Host自身已加载的v1 Class不能接收无继承关系的v2对象。平台共享Kotlin/coroutines/Compose/JNA只export实际提供的包，不采用全局bootdelegation。标准Require-Bundle仍可用；是否需要受控构建适配由真实合同投影决定，不先恢复整个旧抽取器或自研loader。

发现阶段允许标准兼容范围。Host先确定业务选择与允许工件集合，Felix处理通用包解析；解析完成后记录实际revision/content identity和wires供恢复核验，不自行重算模块图。显式选择不能被解析器偷换：限定候选工件，并通过公开ResolverHook及最终BundleWiring检查约束实际身份。多个bundle的BSN/version相同仍须以content identity区分，不把仓库URL视为内容身份。

Feature只含代码bundle项；data-only Feature可没有bundle，数据/native作为扩展工件引用Repository内容，安装保留所有ABI和未知usage。平台选择固定为本次启动的Feature物化结果，不能让Android/JVM互相误用工件。离线ZIP包含Feature、Repository index及工件，布局是产品分发约定，不冒称OSGi标准归档；旧.glplugin专有协议退出。

普通业务声明由限定适配投影为声明目录及定义入口，不自动生成DS XML或extender requirement；bnd处理Bundle与作者明确的标准DS输入，特殊形态适配不成为普通类的必经层；源JVM字节码和标准描述经bnd打包，再D8得到Android工件，保留作者显式DS XML及平台对应内容身份。优先使用现成bnd Gradle插件/Indexer，不继续扩建通用ModuleBundleNormalizer。标准Bundle-ClassPath及MR语义交JVM框架；Android需验证对应有效视图，不能按minSdk猜Java release。是否需要构建期展开、有效视图选择必须由目标工具链规则确定；现有未提交规范化代码仅研究素材。

**Android产物接线细化（步骤1）。** 工具端采用bnd公开AnalyzerPlugin与Parameters追加SDK描述和环境要求，保留作者已有Require-Capability、Service-Component及同namespace的不同条件；不自行解析或重写通用Manifest语法。使用`-noee: true`禁止由源class版本自动推导JavaSE，不删除作者显式EE要求。Android工件声明`org.lsposed.lsprivilege.android;filter:="(sdk>=<minSdk>)"`，数值同D8的minSdk配置；步骤2后端通过公开FRAMEWORK_SYSTEMCAPABILITIES_EXTRA按真实Build.VERSION.SDK_INT发布Long类型sdk，并核查实际system capabilities，不用targetSdk或伪造JavaSE能力放行。该条件只表达平台最低API，不证明所有引用API已兼容；Android API检查、脱糖和真机门继续保留。实现依据：[bnd noee](https://bnd.bndtools.org/instructions/noee.html)、[公开AnalyzerPlugin](https://github.com/bndtools/bnd/blob/7.5.0/biz.aQute.bndlib/src/aQute/bnd/service/AnalyzerPlugin.java)、[OSGi启动属性](https://docs.osgi.org/specification/osgi.core/8.0.0/framework.lifecycle.html)。

**AGP输入及嵌入代码根细化。** Android library使用公开variant AAR provider及实际compile/boot classpath，通过bnd公共Builder接入同一D8/Feature/Repository链；不伪造Java SourceSet，也不另造Manifest解析器。AGP输入的classes.jar提供外层代码与Java资源，其余条目保留原路径并区分已消费、仅保留bytes及未知用途；保留JNI/res/manifest/rules不等于相应运行能力。作者未指定Bundle-ClassPath时，以外层根及实际AAR嵌入JAR生成确定顺序；已有标准header则保留其根选择与顺序，不强加外层根或未列库。bnd分析前即取得最终header，D8使用成熟header模型逐实际有效根转换并写回原位置，其他有效根仅作分析classpath，不将所有根扁平合并。每根program input按逻辑entry路径与成熟字节码API读取的内部名匹配：目录根剥prefix，`.`/`/`按外层逻辑路径；例如classes/com/acme/Helper.class声明com.acme.Helper时不能灌入`.`根。非本根有效类不因此丢失资源身份；资源及header顺序保留，缺失根忽略而不替换为外层根。此为BCP-DEX-VIEW-01的实施条件，用有限目录根与显式header反例核对；正常AGP helper嵌入JAR须经过真实Host/Connect调用与资源读取，不能只据嵌套DEX存在宣称可用。MR有效视图、fragment容器及AAPT/manifest/native运行分别保持尚未资格边界，不据此新增全局禁令或降低原能力目标。

首个发行接线以每工程一个bundle/独立Feature为最小实现：FeatureService写标准Feature，Android bundle采用jar/android坐标、Feature采用osgifeature/android坐标；工件按Maven目录布局，bnd Index只索引最终DEX工件，Gradle Zip组合工件与相对URL的Repository。多bundle Feature与标准Maven发布已由8ac3187e接通：显式非传递成员加自身bundle、publication坐标权威、独立消费者编译及发行；data-only和完整业务安装仍按后继步骤接通，不新增自研catalog。发行测试证明描述与最终bytes一致，不替代Android resolve/run证据。

### 3. runtime owner与冻结

持久domain保留精确入口安装及Host domain标识；候选必须同时满足全局启用和domain启用，按caller/domain/contract精确绑定。准备期完成绑定，执行冻结，更新或启停只影响新执行。domain、执行会话、Bundle类空间和framework实例是不同概念，不作简单一一对应。持久domain只是用户选择/权限目标/配置的名称，不等于一个永久framework。执行会话继续组织冻结选择和物理工作，但不再作为普通业务实例的强制寿命上限。既有framework按会话创建的粒度须与调用者仍持有对象时的代码/资源保留一起核验，不能在会话关闭时强行停用仍被引用的业务对象。既有准备与物理工作范围：从需插件代码参与的preparation开始，到业务工作和子worker终结结束；每个参与进程为该会话创建一个framework。同一会话可包含多个caller配置和多个实现版本，不按caller或service创建framework。未打开会话的管理页从标准描述读取目录，不为了列清单创建framework。

此粒度是降低冻结与类空间管理复杂度的实现选择，不是静态状态隔离需求；先不实现framework池、Region或共享可变执行容器。未来若测量显示成本不可接受，比较同framework多配置与执行级隔离的实际收益，再改粒度；不能用共享DS实例悄悄改变绑定。平台进程、Host导出的类及native全局状态不因framework分离自动隔离。

**步骤4精确Feature管理状态的实施切口。** 精确安装Feature以归档内容摘要与标准Feature ID组成身份，保留ID的version/type/classifier；同归档多Feature、同ID不同内容分别记录，不转换旧versionCode。沿用PluginManager、PluginSelectionStore、存储事务锁与atomicWrite，在保留文件`selections/feature-state.json`保存schemaVersion 1的显式启用集合E与逻辑撤出集合W，满足E与W不相交，旧selection枚举识别该保留文件而不另建通用store。安装不自动改该集合；启用核验精确已安装且未撤出的Feature，禁用允许移除已缺失安装的残留key。管理快照区分Missing、Valid与Corrupt：Missing表示尚无显式启用，Corrupt不冒称全部禁用且普通修改不得静默覆盖。原子替换后父目录force失败仍沿用已有错误语义，调用者须重读，不承诺必然回滚。此批仅提供后续候选的管理输入，不启动SCR、不等同Ready、不改变已交付普通对象；domain绑定、冻结、卸载工件保留及显式损坏修复仍由对应后继接通。

**真实bundled产物接线。** Diagnose及独立plan-provider使用现有标准producer；APK assets staging消费真实bundled项目正常发行物，标准Host启动入口从该实际来源进入同一Manager/store，测试不得另装虚构插件替代该入口。启动导入复用原stager、完整readContent及原子发布，但不调用显式重装的W恢复步骤：同一事务先读有效E/W，验证实际归档SHA及完整非空Feature全集，全集都在W时具名SkippedWithdrawn并只清自己的staging，不重发已回收的同SHA内容；已存在同SHA先验证，跳过不兼作删除。部分Feature在W可发布整份缺失归档但E/W保持，全集含data-only及无业务publication成员；损坏不当空集合。refresh仍只读，实际调用通过既有显式enable/domain，不将旧plugin selection reconcile猜作新Feature默认启用政策。不另建source/catalog/状态库。本段承接用户真实Diagnose要求和既定启动扫描非显式重装规则。

**步骤4更新与请求卸载。** 同一PluginSelectionStore承接FeatureManagementState，不另建store；未投产的enabled-only模型/文件直接替换，不新增旧格式迁移层。requestFeatureUninstall(f)一次提交E去除f、W加入f，已撤出项幂等返回PendingReclamation，不删除bytes。显式重装清除此次恢复的精确Feature撤出记录，不自动启用；扫描、启动协调或发现内容不等于显式重装。replace(from,to)须显式同group/artifact/type/classifier，from精确已安装且未撤出；from等于to时校验后无操作成功，已撤出from具名失败。先复用纯内容验证/安装路径，不能调用有清撤出副作用的重装入口；最终单一状态提交E去除from并仅在from原启用时加入to（保留to原有启用），W加入from并去除精确to，不改同归档其他Feature。caller/domain绑定不自动迁移。内容准备或最终提交前失败不改E/W，但可能留下已验证未启用内容；原子替换后force失败仍须重读，不承诺跨文件回滚。待回收是明确未完成状态，不把逻辑撤出称物理卸载；request本身仍只返回PendingReclamation，不自动删除材料。原安装目录与第5步私有运行副本分别拥有，以下显式回收仅处理前者；legacy路径绑定及本进程计数不能证明标准工件无人使用。

原安装材料的显式reclaim沿用同一Manager、FeatureManagementState及store事务锁，不新增通用lease或来源历史store。只有该归档的全部真实Feature（包括无bundle或无业务publication的data-only Feature）均在W且均不在E，才可退役整个`distributions/<archiveSha256>`；不得只枚举当前可解释的业务声明、caller或有代码的Feature来判全集。同ZIP仍有未撤出Feature则保留整份原安装；损坏E/W、无效内容、不能确认完整Feature成员或读取失败须具名诊断，不把它们当空集合可删。reclaim不清W、不改domain/caller记录或绑定、不启用新内容；撤出但尚未回收与已退出库存应在管理结果中如实区分。

在同一store锁内重读状态与精确归档，核实际SHA/长度、完整标准Feature成员及其内容，再将整个published目录同文件系统原子move到唯一`pending-delete`真实目录；创建/认领失败不授予删除已有非本次目录的权限。Manager与存储的原安装内容读取、完整准备复制继续使用此锁，不能取到Path后提前解锁再复制：复制先获锁则移出等待其完成；移出先完成，则旧capture在取得材料时具名报缺源失败，不重选或恢复实时候选。capture本身无pin，不冒称已取得材料。移出后清理只拥有该次实际pending路径，失败保留该路径和进度并在重开后重试，不按SHA重新推导published路径；即使同SHA已重新安装，也不能删到新安装。待删目录是被移交的原材料，不复制成rollback副本，也不作为第二安装目录；库存不读取它，递归删除不能在published内造成半份有效安装。

完整旧安装退出published namespace后，显式同SHA重装建立新的安装记录，按此次真实来源与时间写origin，即使旧pending材料仍等待删除；不从pending材料复用历史origin。原完整安装仍在published时仍按现有幂等语义处理，origin Missing/Corrupt保留原诊断，不能伪造来源或时间，也不覆盖成新的有效来源。安装/重装仍按原精确恢复规则处理W且不自动启用，reclaim自身不修改这些选择。

第5步已取得并核验的私有archive/bundle副本、原Feature bytes、loader访问图及材料token不再依赖原安装路径，其清理owner保持独立；原安装回收不关闭这些owner，不使已交付普通对象失效。IR反射缓存、图不可达与私有副本最终回收、worker/native/实际物理工作终结仍各自保留具名判据，不能由原目录移出或删除推导通过。本细化对应INSTALL-RECLAIM-PARTIAL-01：完整Feature全集核验、不将损坏状态/内容当空集合可删、W/domain保全及逐实际pending路径重试须同时满足；不是以局部回收关闭整个步骤4/5。

执行准备：读取已验证Feature/工件 → 应用显式选择/允许默认政策 → 固定平台工件并取得保留 → 创建framework → Felix resolve并冻结实际revision/wires → 精确加载生成定义元数据 → 业务选择/完整集合与Class核验 → caller私有Koin定义及Context → 材料transfer → 普通对象交付；仅显式高级DS输入需要对应基础服务Ready。缺失或歧义在业务入口前具名失败，不发布半Ready。根与provider的业务绑定身份分别持久化；配置生成只翻译业务边，不复制通用依赖求解。

**步骤5首批只捕获标准管理准备输入。** 标准安装、E/W与Repository已具备可消费输入，但旧PluginActivationStore的domain仍是PluginPackageIdentity，旧SDK PluginIdentity也仍要求Long versionCode。不得把任意Feature版本伪成整数或从旧启动包虚构Feature；先沿现有Manager/ActivationStore补标准准备输入，再接固定工件/provider准备，进入真实Context创建时收口标准ID及其直接消费者的必要编译闭包。公共身份切换不机械等待步骤6，也不以本批管理输入宣称typed scan或运行冻结完成；不新增公开Legacy/Feature双身份体系。

复用PluginManager原事务锁、PluginActivationStore及atomicWrite，在`plugin-activations/standard/`保留子目录存储StandardDomainRecord；旧记录枚举识别该目录，不将其解成旧Attack activation。记录仅含hostDomainId、executionDomain、精确visibleFeatures、可选caller与callerConfiguration，外层保留原生递增revision和expectedRevision比较。caller引用精确installation、bundle ID/摘要、声明kind/ID及componentName，实际type和完整声明来自唯一匹配的现有目录，不另复制业务schema。写入核结构、精确安装及已选caller publication，允许配置尚未全局启用的Feature；domain可无caller，不增加必须Operation root的全局要求。Missing/Valid/Corrupt具名诊断，普通修改不覆盖损坏记录。

内部入口为putStandardDomain、standardDomain与captureStandardPreparation。捕获在同一事务读取domain/revision、E/W及已验证安装/目录，计算visibleFeatures与实际安装及E的交集，再排除W。StandardPreparationInput保留独立的domain/配置副本、请求集合与有效集合/排除原因、精确Feature ID及归档摘要/长度、原Feature JSON身份与受控原字节副本、bundle ID/摘要/长度/路径事实、既有目录诊断及匹配后的caller声明。不得把可变Resource attributes直接作为不可变快照。domain缺失、revision冲突、domain或E/W损坏、CallerNotSelected、caller不在有效集合、caller publication不唯一或不可解释时具名拒绝，不改状态、不换默认caller；无关Feature的排除/目录诊断保留，不伪成空声明也不要求它们全部Ready。管理变化不能改已返回输入。

该输入只固定管理事实，不取得runtime使用保留，也不保证路径永远可读。后续标准runtime准备器只消费该输入，先取得真实工件保留再交materializer；同一固定候选内读取无状态provider.dependencies、核Class/wires并补齐路由，不回读live E/W重选。普通scan只需domain允许集合与caller入口，Operation/EP override可为空：唯一候选默认、MULTIPLE完整集合、SINGLE歧义报告，provider使用自身配置，不分析body或逐边手填。当前静态投影不含constructor依赖，不以移动测试硬编码代替通用接线。原PluginDistributionStorageTest管理用例覆盖捕获A后修改E/W或domain得B、A内容不变、revision冲突保全；不提前扩runtime/GC/设备矩阵。实际资源保留、provider准备、真实Context与typed调用仍是后续具名交付。

冻结记录包含精确Feature与工件摘要、实际使用的bundle identities、业务选择、配置值、Resource/Artifact revision及物理执行输入。wires为解析结果证据/恢复校验，不是另一个手工求解权威。worker只消费该记录及交付工件；不能回读实时目录再选。管理更新/禁用/卸载改变新会话可选集合；已有会话不update/refresh bundle，也不更新其ConfigAdmin配置。冻结集合的所有可能晚加载资源/native在仍有业务实例引用或实际工作使用期间保留，不仅统计已打开文件。尚未取得的必需依赖创建失败时具名失败，不按ranking替换已选实现；已交付的普通对象不因工厂服务的管理变化自动失效。DS基础服务的自动重激活不代表恢复原业务状态，SCR只能停用其自己拥有的基础设施/工厂实例，不能据此提前破坏调用者持有的业务图或资源。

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

**显式发布。** Operation以已标记的具体实现类型发布；Contribution从已声明扩展点中选择发布合同，业务声明元数据必须明确列出该选择；默认定义入口不注册OSGi服务；显式高级DS的provide列表仅表示其实际服务，不把工厂描述伪称业务实例。未标Operation或ExtensionPoint的helper接口不会因为被实现而加入列表，包括继承链上附带的内部接口。实现多个已标合同但发布意图不明确时需明确point/合同选择，不能把“所有直接接口”当默认答案；这不是限制类只能实现一个接口。普通Contribution的ID可默认实现FQCN，需跨重命名稳定身份才显式指定；实际精确身份仍包含工件/revision/配置。

该规则是业务服务发布规则，不是caller访问控制、包导出规则或恶意插件隔离。高级标准DS输入若参与业务发布，仍须另有同源业务声明并明确service与业务角色，不以裸Component默认接口推断替代业务声明；可信内部基础服务可显式使用标准服务API，但不能因此自动进入Operation/扩展目录。两条输入不得重复注册同一组件。默认作者不为同一事实补Component或手写XML。

<a id="contribution-discovery"></a>

**聚合与注入。** 具名ExtensionPointName及extensions(point)继续明确用途；唯一合同的Contribution不重复point，多个同类型用途必须显式选择。固定Operation/Host能力或集合构造由成熟创建/注入能力按已选工厂与业务声明承接，DS reference仅用于框架持有的服务，集合基数来自业务点与consumer需求。原PluginContext查询始终可用，不强迫作者为省生成器而改写全部构造器。无法唯一映射的服务或任意String/Int不按类型猜注入；具名业务配置仍归现有入口。

KSP只读取符号并输出发布/构造事实，不自行创建、缓存或关闭普通组件。成熟框架负责实例化和依赖注入；Host提供caller/domain精确选择与context事实，调用者接收并持有实例。SCR标准服务的创建/绑定/停用不自动等同此所有权，实际交付路径必须核验，不能另写通用实例容器或用weak/cleaner包装掩盖框架的反向强引用。需要的Kotlin构造形态适配应以实际字节码和标准DS可表达性为据，不把当前处理器只支持无参/context的实现范围升格成需求。

高级DS历史资格9ecac523已证明真实Kotlin标准Component/Activate/Reference可生成描述并由主机SCR构造调用，仅用于显式高级通道。它不证明业务标记应该删除，也不证明Android执行、精确context绑定或Host完整集合。A先到、owner激活后B到的反例要求Host在对外准入前核对实际boundServices/SDK实际取得集合；registry数量和static reluctant不能替代冻结准备。准备阶段重新绑定不是运行中有状态恢复。

**普通Operation对象所有权（用户已裁定）。** `resolve<T>()`返回供调用者持有的普通业务对象；框架只负责必要代理、依赖注入和实例化，不作为其默认生命周期owner。已有对象不会因管理禁用、卸载、更新或一次执行结束而被强行失效；仍持有它的调用者继续使用原配置和依赖。只有整个对象图不再被任何强引用可达后才满足GC条件，不承诺立即回收；正在执行的协程、其它调用者和显式共享实例仍属于实际引用。调用者的缓存是正常持有，不是必须拦截的错误路径。

**框架持有边界。** 目录、选择记录及工厂描述可由框架保留，不能借此默认长期强持有已交付的普通业务实例。注入完成后，实例及其依赖图由调用者的引用关系维持；不同caller的配置仍在创建/注入时固定，不在调用时改绑身份。不预设每次resolve都新建，也不预设全局singleton；共享只按具名业务声明，且不得形成无人使用却由框架永久保活的默认缓存。现有SCR实例使用计数、注册表、线程及context的反向引用须查实际来源；不能把ServiceObjects/unget或ComponentInstance.dispose直接宣称为caller-GC。

**默认与高级DS边界。** 默认直接链是：实际bundled标准产物→同次capture/受控副本→Felix resolve/冻结访问图→目录逐项精确加载definitionProvider→Host完整候选/shape/Class与SINGLE选择→私有Koin exactKey定义及各provider Context→材料删除权transfer→调用者持有普通对象→resolve/extensions普通调用。生成入口只承接构造事实，不是第二套注册表或递归DI；Koin负责实际依赖创建，不按全局接口override或getAll取代具名贡献集合。

高级作者通过现有唯一android-plugin提供明确标准DS输入（作者Component注解经bnd生成或显式Service-Component/XML）、所需SCR extender/CM capability及平台工件依赖。SDK保留这些显式输入且不自动给默认业务补齐；Host依据同次固定输入的明确requirements纳入已核平台工件并启动对应服务，不能见到类名就自动猜高级模式。显式DS缺平台工件、requirement不满足、组件/Reference/配置未就绪或失败时，相关高级consumer具名失败，不静默降级成普通定义。显式组件保持DS自己的生命周期和服务使用责任；它不自动成为Operation/Contribution，也不接管caller-owned业务对象。没有高级声明的默认Diagnose不得启动或staging SCR/CM。AndroidComponentServices、标准服务API及原生DS/ConfigAdmin资格保留于这一按需通道，不据未发现默认消费者删除高级能力。

删除默认StandardDsRenderer XML、自动DS extender requirement、ServiceTracker/轮询、ServiceReference借还/component.id归属核验及默认SCR/CM staging；保留StandardDsProcessor的符号检查、contract/shape、定义/默认factory适配和静态目录生成，删除componentResource等默认DS专属字段。publication身份为(精确Feature安装、bundle ID/内容SHA、声明kind/id/type、publicationId)。publicationId沿用现有componentName的确定性生成值，含源码class/factory/function定位，目标语义为生成publication身份而非DS组件；不以contribution ID或type单独去重。现有持久componentName字段可原值读取为publicationId，不能删该维度或重算成较粗ID；definitionProvider是该publication的精确入口核验事实，不取代publication身份。componentResource仅默认DS专属字段退出；多贡献/多版本/同ID不同源码定义各自完整保留。AndroidBundleRequirements继续保留平台要求及作者显式requirements，不能整类删除。对应清理与切换同批，真实消费者接通前不得先删必要能力。

**实例化/注入选型：caller私有Koin factory。** 保留Felix模块；业务声明目录指向无业务缓存的definition-provider，直接由精确Bundle加载，不注册服务或经SCR发现。provider只返回创建定义，不保留请求、caller Context、KoinApplication或创建结果；业务对象不注册回DS。现有caller-factory-injection中`CallerDefinitionGraph`已按exactKey配置私有Koin factory，`StandardDsRenderer`只注册零参provider，`AndroidProviderPreparation`仍强启SCR/CM并tracker/component.id核验；这是可复用构造与待删默认中转的代码证据，不是直接发现已实现。保留`io.insert-koin:koin-core-jvm:4.2.2`作为已有资格输入，使用生成的普通DSL，不引入Koin compiler plugin、不让作者新增Koin注解。Maven固定POM的传递运行依赖为Stately concurrency/collections 2.1.0，stdlib声明2.3.20须与项目2.4.20实际解析/构建核验；不以文档可用代替Android/bnd/D8资格。[固定发行POM](https://repo.maven.apache.org/maven2/io/insert-koin/koin-core-jvm/4.2.2/koin-core-jvm-4.2.2.pom)、[Koin定义](https://insert-koin.io/docs/reference/koin-core/definitions/)。

**真实装配链。** A编译时只知道B合同，运行时选择Bv2，Bv2再依赖C。Host固定A→Bv2与Bv2→C的业务选择、各provider自己的Context及具名EP的完整贡献集合，不先递归创建B/C。definition-provider生成的A定义调用Koin `get`取得精确Bv2，Bv2定义再由Koin取得精确C；构造递归由成熟DI执行，Host不另写constructor resolver或通用实例图。Context构造从本定义的provider/config输入取得，不通过root Context参数级联。EP ALL把已选精确key列表逐项交Koin创建，不能用无条件`getAll<T>()`取代具名点或版本选择。默认factory不缓存结果；caller正常保存并复用所取得的实例，显式object/共享能力继续按原声明，不擅自引入全局single/scoped业务缓存。

**持有关系与身份。** `koinApplication`不注册到GlobalContext，创建定义容器及其输入归caller侧图持有，不能由DS definition-provider、Host全局map或框架配置反向强持有。生成构造定义可以在这张caller图中持有固定输入，但不可捕获/存储已创建业务结果。已有Context不得继续以标准服务注册到全局registry。Koin 4.2.2的indexKey由类全名、qualifier与scope字符串组成，因此定义和依赖边都使用精确provider/revision/config/业务绑定key作qualifier；禁止同名后注册覆盖或以裸`get<T>()`重新选择。qualifier不替代实际Class身份、合同shape与Felix wires检查。Koin只创建对象，不拥有普通实例关闭权；对象GC、模块/classloader保留与线程/native终结分别核验。创建图仍被caller使用时不调用容器close破坏其后续依赖获取。[隔离容器](https://insert-koin.io/docs/reference/koin-core/context-isolation/)、[固定版源码工件](https://repo.maven.apache.org/maven2/io/insert-koin/koin-core-jvm/4.2.2/koin-core-jvm-4.2.2-sources.jar)。

**内部公开API接线约束。** 固定4.2.2源码的`KClassExt.classNames`是库级强KClass缓存。为避免本桥把每个插件Class额外放进该全局root，业务定义统一使用共享`Any::class`和`StringQualifier(exactKey)`，查询也用`get<Any>(StringQualifier(depKey))`，在生成体按原构造参数类型cast。不得在这条内部桥生成`bind<PluginType>`、typed Koin get或类型qualifier；这不是限制插件自行使用Koin，也不改变作者的typed resolve。实际Class可赋值性与业务shape仍独立核验，Any不是业务传输模型或method-key dispatcher。

本桥不给Koin get传非空`ParametersHolder`/`parametersOf`，不靠参数栈注入Context：4.2.2参数匹配按Class而非qualifier，Any会匹配其它参数并掩盖缺定义。各定义从caller私有图中捕获本provider的固定输入即可。生成Module前先核对精确key不重复，再设置`allowOverride(false)`；不能只靠后者，因为单Module内mapping可能已覆盖。

**构造完成与失败。** Koin get返回只证明同步构造完成，不证明具名异步Ready或显式高级DS Activate。失败不交付根对象/半图、不缓存失败，不换provider。Koin不自动回滚已创建依赖；未交付普通对象按引用/GC处理。若C已取得FD/native资源或启动工作而B随后构造失败，该资源仍由其既有Context Resource/Artifact/任务owner或插件资源owner承接失败收尾，DI不得扫描并擅自close任意AutoCloseable。该规则不禁止构造器使用native，也不新建通用实例清理容器；无实际资源终结证据时不得宣称该具名业务完成。

**取舍与验证范围。** 薄factory直接new只能覆盖现有无参/context，不能将其扩成自研递归DI。Dagger适合单插件静态图，但A/Bv2跨独立安装的图仍需逐边运行时factory桥，不能宣称Dagger自动发现并装配动态插件；因此本轮不并行引入Dagger。新增Koin运行依赖的代价换取动态创建/注入由成熟框架执行；Host保留的只是原业务选择和元数据投影。先用真实Diagnose动态依赖/完整EP贡献纵切验证provider Context、不串版本和完整集合，以及应用级管理状态不持definition-provider/Class/业务产物；不恢复普通方法拦截资格矩阵。引用图可回收需有实际证据，不能把一次System.gc未立即收集解释成JVM违约，也不能以weak wrapper掩盖反向强引用。复杂循环/延迟依赖、显式共享和模块退役的实现边界仍须如实记录，不借这份选型宣布已完成。

**可删与必留。** 删除为普通方法关闭拦截而增加的OperationCallGate/Carrier、OperationAdmission、生成子类、all-open、Byte Buddy Advice/rebase、suspend恢复重写、构造前gate注入和CM gate target；未合入的同类适配停止整合。声明扫描、明确发布选择、必要实例化/注入适配及特殊factory能力保留；不恢复旧统一holder、第二实例容器或method-key/OperationValue dispatcher。`resolve<T>().method()`保持原样，不改成`call { ... }`，也不要求作者加open、接口或关闭包装。删除前确认该代码仅承担已撤销职责，不能删除Container、线程、进程或native资源的真实owner。

**object/factory能力保留。** 作者显式声明的object、companion或已有factory仍可使用；构造适配取得该对象并交给调用者，不把返回的业务实例再次注册为DS服务。默认工厂不是DS服务；显式高级DS自有服务的寿命不能伪装成普通对象GC。作者显式共享singleton的身份按其声明保留，不因框架看到AutoCloseable就关闭借来的对象，也不把所有普通class提升为singleton。顶层函数维持普通静态调用/必要语言入口，不引入通用method-key分发。工厂的创建/注入接线与对象身份需实际资格，不能把生成入口加载或高级DS注册当作caller-owned实例交付成功。

**默认参数factory的精确调用（此前实现，已批准由下述IR方案替代）。** 不同重载的声明身份必须对应其实际调用；例如`make()`与`make(options: Options = Options())`不能在省略参数后都生成无类型约束的`make()`。对于含可选参数的factory，生成完整参数类型约束的真实Kotlin callable reference，在创建闭包内通过公开`KFunction.callBy`提供已注入参数并省略可选项，让原编译实现执行默认表达式。不使用实验性lambda反射、不复制源码默认表达式、不手写`$default`掩码ABI。普通无默认参数factory继续直接调用。bound object/companion引用也在实际create内首次建立，不提前初始化业务对象；参数map、Context及产物不存入DS provider或全局缓存。[Kotlin callBy](https://kotlinlang.org/api/latest/jvm/stdlib/kotlin.reflect/-k-callable/call-by.html)。

该限定适配采用与当前Kotlin工具链一致的正式kotlin-reflect，需验证真实bnd/D8及Android调用。固定2.4.20源码的`CacheByClass`在无`ClassValue`时回退库级强`Class`缓存；Android的ClassValue从API34提供，因此API31–33会额外保留插件声明Class/ClassLoader。该事实不等于保存一次factory调用的Context或业务产物，但也不能把业务图GC证据当作模块可退役证明。此成本属于尚未完成的模块退役接线：步骤5必须核对反射元数据root与冻结工件/资源释放，必要时换有限构建期适配；不以缓存仍在为由永久占用工件lease、提高minSdk或宣称卸载完成。不得调用kotlin-reflect内部清缓存API作为隐含支持合同。[固定反射源码](https://repo.maven.apache.org/maven2/org/jetbrains/kotlin/kotlin-reflect/2.4.20/kotlin-reflect-2.4.20-sources.jar)、[Android ClassValue](https://developer.android.com/reference/java/lang/ClassValue)。

**已批准替换：有限IR默认factory适配。** 以限定于框架生成default factory wrapper的Kotlin IR适配替换上述callBy入口，消除这条框架入口引入的Host全局反射Class缓存。完整typed callable reference仍由编译器选定精确symbol，适配生成省略默认实参的精确IR调用；默认参数bridge、mask和原默认表达式执行由Kotlin lowering负责。不手写`$default`规则、不复制默认表达式，不采用ASM备选；普通无默认参数factory路径不扩改。作者不增加annotation、不填写默认值，原重载身份、注入实参求值次数及顺序、object/companion在实际create时才初始化的语义保持。异常保留原业务异常及其cause供现有创建层报告，不承诺复制callBy特有的反射包装层；直接调用与反射调用的包装差异属于本次生产替换提案的明确变化。

有限IR候选已通过`CallerFactoryInjectionQualificationTest`正常SDK→bnd→DEX/发行物及JVM组件创建资格，并通过原Android scan两例的API31 ART默认factory调用及停止框架后资源/业务访问资格。当前实证覆盖零参/全默认重载、混合注入与默认实参、顶层factory、带默认参数的object/companion、原有静态factory路径、初始化/default/body顺序及默认表达式异常原对象与cause；最终生成入口没有callBy或未转换marker调用。继承default、value-class/mangled及其他未覆盖形态仍未资格，不据此预设作者签名禁令；factory body异常与更广泛异常形态也不由默认表达式异常结果代证。证据及调试失败沿革归原Beads记录，本段不覆盖或改判先前失败。移除该框架入口不等于第三方任意反射缓存消失，更不等于完整loader/材料GC退役已证明。

SDK在一处Gradle集成，所有使用该SDK构建插件的工程都会加载匹配工具链的编译器插件，即使仅默认factory wrapper被转换。当前资格固定Kotlin 2.4.20；编译器插件/IR API并非跨版本稳定ABI，版本配套、编译顺序、增量构建及发布/D8兼容维护由项目承担，升级不能直接沿用本次证据。本提案不扩为任意lambda或Container路线；未覆盖形态或后继资格失败回本段设计处理，不静默reflect fallback、不新增签名禁令。替换差异已完成独立审查，用户现已明确批准生产整合；由现有`org.lsposed.lsprivilege.android-plugin`自动接入，不要求作者另行配置编译器插件。批准不等于生产整合或完整GC资格已完成；接续验证使用真实Diagnose工厂及调用链，不恢复已删除的scan工程。

**Operation调用与冻结保留。** `@Operation class ScanOperations`以及`resolve<ScanOperations>().scan(...)`继续是默认接口，方法签名按普通Kotlin能力表达。普通调用没有额外逐方法准入/在途计数；final、继承、inline和suspend不再因关闭拦截而需要专门变换。此前桥资格仅保留历史证据，不再作为当前交付门，也不能以旧测试要求恢复该机制。对象仍可调用时，所依赖的冻结代码、配置、资源和可能晚加载native输入必须保留；管理变化只改变后续选择，不能提前破坏现有对象。对象/ClassLoader的引用、模块注册及工件保留的具体承接仍须实证，单看一个WeakReference或一次System.gc()不能证明整个图可回收。

GC不等于确定的进程/线程/native终结。Container与显式后台工作的取消、等待和物理退出仍由各自owner管理；需要明确释放的外部资源使用其既有资源合同，不向所有普通业务对象强加close、调用块或统一代理。普通扩展/Contribution实例同样归实际调用者持有；标准DS高级基础服务只能在其明确的框架服务生命周期内使用，不可冒充caller-owned业务对象。

resolve仍按当前caller/domain已选择的binding返回对应合同句柄；provider内部使用自己的PluginContext身份，不能继承外部caller或用thread-local改绑同一对象。需要不同上下文/配置的普通对象在创建/注入时传入各自输入；CM factory configuration仅用于其适用的框架服务；取得句柄可以与实际服务取得分离，以保留构造期持有句柄的用法，首次调用必须满足原激活/就绪合同。隐藏在业务代码里的resolve不是DS静态Reference，不能声称SCR自动看见所有依赖；已声明业务选择由Host检查，运行查询使用标准registry，实际调用未就绪目标具名失败，不补建另一套通用依赖求解器或自动换provider。

**扩展点查询与聚合。** ExtensionArea保留为面向开发者的门面，删除其内部反射构造与实例缓存职责。extensions(point)取得本caller/domain完整的固定服务集合并返回普通List<T>，返回集合及成员由调用者持有，caller不用手工get/unget；框架的注册/缓存不能成为业务实例的默认永久root。MULTIPLE保留全部适用项；SINGLE由Host先从业务声明目录检查有效候选：无显式选择且多候选时报歧义，有选择则核验精确贡献，缺失/禁用/不兼容时报绑定失效，必需项无候选时报缺失。不得按DS ranking、加载顺序或可强转的其它服务回退；同shape贡献仍分别计数。Host完成选择后核验实际工厂/声明/配置/revision和结果Class；DS target仅配置它实际拥有的服务；不能先让OSGi按可赋值性过滤候选，再宣称SINGLE唯一。扩展对象继续普通对象/Compose寿命，不给每个EP对象强加Operation代理；List<T>会取得实例，不把旧接口伪称“只查元数据”。管理目录另读静态声明而不构造对象，按需先显示再使用只在真实管理consumer提供，不强迫所有插件改用条目句柄。普通注入的DS高级组件仍可直接用标准多重Reference。

**静态目录与身份。** 原Operation/EP/Contribution声明是源码权威，构建时生成标准DS描述与必要业务元数据投影；不得让作者再手写同一份注册信息。标准DS XML里包含构造/服务事实，必要点/入口业务描述归Feature具名扩展；投影可重建而非另一个手工权威。精确身份仍包含工件内容、组件/贡献声明与配置，不靠contribution.id或显示名区分两版本。CM不得静默改写声明身份；准备阶段核对标准服务实际属性/所在revision。缺配置/缺引用的运行诊断来自ServiceComponentRuntime，静态声明目录不冒称可运行实例。

**静态目录的当前实施切口。** 在上述已批准Feature方向内，每个编译bundle输出一份`META-INF/lsprivilege/declarations.json`：`schemaVersion: 1`与`declarations`数组。KSP用成熟JSON tree API写出已计算的不可变符号事实，DS XML与投影共用合同/发布/shape事实；不读取生成XML反推业务，不引SDK的Koin/JNA到构建工具，也不新增共享model模块。独立本地ExtensionPoint、接口Operation同样收集，零贡献点仍可见；外部合同只作引用。跨轮按源声明身份收集，finish聚合一次并使用aggregating依赖，错误不输出半份，增量删除以真实重建验证。

v1记录的`kind`区分operation、extension-point、contribution；保留id、type、displayNameKey、domains、cardinality及必要contract引用。`shape`保留format/status/value/gaps，未知精确shape仍UNAVAILABLE；`publication`仅对真实发布项记录sourceKind/source、declaredProductType、definitionProvider、componentName/componentResource，纯合同为null，factory不伪称已知实际concrete Class。函数合同聚合保留各callable的name/signature/displayNameKey/domains，signature只是静态声明描述，不是新dispatcher句柄；不把方法domains取union变成合同权限。现有注解的有效默认/覆盖语义沿用，不另创权限政策。

Feature task从实际最终DEX bundle读取完整投影tree，使用已解析的标准FeatureBundle ID包装，不从文件名猜归属；扩展为`lsprivilege.declarations`、JSON、OPTIONAL，其外层`schemaVersion: 1`与`bundles`数组每项为`id`及`projection`（缺失为null）。构建端使用已有Jackson搬运tree和FeatureService标准codec，不复制Host业务验证器。shared拥有业务schema解码与目录诊断。Manager目录按Feature/bundle关联已验证内容身份，返回Available、MissingProjection、UnsupportedVersion或MalformedProjection；未知/缺失不是已确认的零声明，也不是可运行对象。对可解释的v1，Feature副本必须与实际已验证bundle内投影按成熟JSON tree结构核对，或直接以bundle投影为声明权威；不符只归目录Malformed，不把正确bundle摘要当作另一份metadata一致的证明。此类目录状态不改既有标准安装失败语义，仍保留原Feature/Repository模型，不启动Class、SCR或provider，不承担后续选择/冻结。资格复用正常SDK产物、原storage主机用例与API31安装聚合单例，覆盖字段保真、零贡献点、外部合同归属、多bundle、删除重建及未知/不符状态。

**静态承载候选的实践取舍。** 曾比较直接使用标准`@Capability`/`@Attribute`→bnd `Provide-Capability`→Repository来省去声明JSON与Feature聚合。固定bnd 7.5.0的正常Bundle/D8/Index资格实际读回4条而非3条：首项同时含宏样文本原值和展开值。源码核对表明AnnotationHeaders首次header seed在后续getProperty再展开，与raw条目合并造成重复；空header初值虽可避开此第二轮，第一轮宏处理仍能改变合法自由文本中的builtin宏样内容，因此不能用此配置宣称任意字段保真。日志formatter对引号的展示不是字段丢失证据，未据此新增失败结论。该annotation-only候选撤回，不限制作者合法字符串、不删断言造PASS、不实施生产投影。

公开`ManifestPlugin.mainSet`结合成熟Attrs/Parameters可以另设最终header投影，但仍需项目新增钩子、输入与资格，现阶段不比既有FeatureService和小型业务schema更少维护。因此继续原已批准Feature具名扩展方案；标准Feature/Repository codec仍交成熟库，项目只维护业务字段及同一符号事实的投影。仅有Repository正确content hash也不证明其附加声明属性等于Bundle Manifest；已撤回候选的目录来源反例及失败实证归gl-luo.6，不将其称为生产目录或Android验证通过。后续若工具提供无需额外投影钩子的保真公开通路，再据新证据重访，不维护并行实现。

**冻结与完整集合。** 准备阶段按既有选择固定所有适用贡献及配置，Felix解析类空间，SCR只构造/发布适用的工厂与基础服务；业务实例经创建/注入交付caller，SDK门面返回准确集合。核验实际消费的业务实例及其声明/配置/工件身份；DS boundServices只证明它拥有的工厂/基础服务绑定，不代替业务图所有权与完整集合证据。B先就绪、C后就绪时不得因早期0..n已满足而漏C；最终调用要实际消费B/C。延迟取得失败具名报告，不静默缩短集合。管理更新/禁用/卸载不改变旧会话，旧配置及所有可能晚加载的资源/native保留，尚未取得的必需依赖创建失败时具名报告，不自动重选或把基础服务重激活当业务状态恢复；已交付对象不因工厂管理变化而失效。

**生命周期与失败。** OPEN→CLOSING→CLOSED仅描述Container/显式任务及其资源owner：停止接纳该任务入口的新工作，等待实际后台/物理工作完成或合作取消，按该资源合同收尾。它不控制普通Operation/贡献对象的可调用性。即使本次任务已结束，只要caller仍持有普通对象，就不能因此停用其依赖、停止所需framework或释放可能晚加载的工件。模块退役/工件释放必须同时尊重仍有效的对象引用和实际工作，具体承接在局部设计中确定，不能以framework STOPPED代替物理终结。DS Deactivate仅约束DS拥有的工厂/基础设施，不表示caller-owned业务图可销毁；清理失败单独报告，不覆盖已交付业务结果。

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

序列化实例按执行类空间配置，启用引用跟踪，固定codec版本/选项。两端类型表使用精确工件/revision+类身份关联public register(Class,id)，不能仅按FQN或注册顺序；同对象图中两个不同bundle的同FQN Class必须分配不同ID。动态实际类型在执行消息类型表中与精确工件对齐，类加载仍走Felix wires，不扫描任意邻居。复用成熟registry扩展点，不自研第二模块解析器；若首选库public API无法承接该图，回选型而非静默串类。序列化对象池必须随会话释放，不能把bundle ClassLoader留在全局缓存。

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
| contract identity/shape兼容 | 保留同ID同shape结构兼容、有效统一合同空间同ID不同shape冲突；标准包版本和实际wiring另验Class身份，不相互替代 |
| 单参数+OperationOutcome及可编码类型 | 当前仅toTransportModel的适配条件；不得提升为本地Operation限制，映射职责迁至Container |
| public/唯一身份/实际实例来源 | 保留跨插件可访问性、无歧义身份及实例来源；局部/匿名不可寻址对象不因“完整Kotlin”自动成为发布合同 |

返回对象按普通引用关系和实际使用延续寿命。Flow由调用者的收集scope管理，回调由持有/注册者管理；普通冷Flow的创建、稍后收集不再经过Operation关闭准入。涉及后台任务或native句柄的具名能力仍遵守其外部资源owner合同，不能只用方法返回或对象GC推断物理终结，也不因此禁止这些Kotlin类型或自动包装返回对象。V1检查实际签名与构造交付，V3检查多实现/工厂与完整集合，V4检查引用仍在时继续使用和真实资源终结；不再要求冷Flow因创建时是否被接纳而拒绝收集。V5保留本地调用不编码、Container显式映射。默认参数由Kotlin语义处理，不丢失参数名/默认行为，不发明远端缺省规则。

**维护取舍。** 选择“保持简单SDK + 限定声明/构造适配 + 标准模块运行时”，不是原系统原封不动套Felix。普通class不再由统一holder持有；无实例缓存的构造/注入适配、必要身份代理与边界metadata保留，删除普通方法关闭准入代理。模块求解、JVM loader、标准服务注册事实、普通class组件构造/作用域由成熟框架接管。标准DS注解可作为高级输入，但不是普通作者必须学习的新概念。

### 5. Android Connect后端与标准管理工具

JVM用Felix原生loader；Android实现公开ModuleConnector/ConnectContent和Android ClassLoader。对安装的不可变location调用installBundle(location)或null stream，使框架进入connector；非空InputStream明确走普通bundle路径。Android委派遵循resolved package/bundle wires、共享exports、私有DEX/资源和标准类空间规则；不得因失败扫描任意邻居。读资源、MR、multidex、并发及native查找都需真实产物验证。DEX只读准备、内容缓存、open/close和revision owner由平台后端承接，不fork Felix/SCR。

直接采用Feature模型和Repository标准，不把Feature Service当安装器。核查的Eclipse Feature Runtime和Aries Subsystem内部以非空流安装bundle，不能直接承接Connect；预安装后认领仍需验证卸载/共享语义，当前额外收益不足。Thin Host只执行标准描述确定的安装和ConfigAdmin配置，不发明第二套依赖算法。

基础选型原基线为Felix Framework 8.1.0、SCR 2.3.0、ConfigAdmin 1.10.0、Feature Service 1.0.2；构建bnd 7.5.0。发布元数据核验不等于Android通过。**Android兼容差异已获用户批准：** 8.1.0在Android API 33的实际启动因原始核心类静态依赖StackWalker失败，不能按原基线继续宣称Android可用。Android采用官方7.0.5原始发行物，不改核心实现，保持最低API 31；Desktop仍后置，届时按所选JDK验证框架版本，不把Android的7.x锁定强加给Desktop。7.x保留所需公开Connect SPI，但官方仅承诺关键缺陷修复、不再增加特性；这是本次明确接受的维护代价，不能称为8.x同等活跃维护。7.0.5的API 33启动/资源资格只支持继续实施，不关闭最低API 31、业务DEX、SCR/ConfigAdmin、native及全部运行门；详细命令与结果归gl-luo.2。依据：[官方发行与维护线](https://felix.apache.org/documentation/downloads.html)、[8.x升级说明](https://felix.apache.org/documentation/subprojects/apache-felix-framework/apache-felix-framework-8-upgrade-guide.html)、[Android StackWalker API](https://developer.android.com/reference/java/lang/StackWalker)。后续若上游维护政策或平台能力变化，按实际证据复核，不靠提高minSdk或私改核心悄悄解决。

**受控平台运行库Android派生规则（同次差异已获用户批准）。** SCR 2.3.0和ConfigAdmin 1.10.0原始manifest显式要求JavaSE，真实Android capability不能满足。允许仅对这两项固定版本的基础运行库构建Android派生产物：在现有Gradle/bnd/D8产物链中登记原始坐标及已验证内容身份，使用bnd标准header模型把其JavaSE执行环境条件转换为真实Android平台条件，并生成DEX；保留所有非EE requirements、组件/服务声明与原始源码实现。派生物使用独立classifier/内容身份及Repository摘要，记录原始工件来源和转换工具版本，沿现有工件store与保留owner安装，不另建下载器或运行时manifest过滤器。这不是声明Android满足JavaSE，也不把修改后的字节冒充上游原件。该例外不适用于插件作者工件；前文“Android产物接线细化”所述保留作者显式EE规则不变。新增其他需要同类改写的平台库须先核其具体差异，不能自动把所有依赖加入此例外。D8/bnd成功不能证明平台API兼容；派生物必须在API 31及适用较新Android验证真实resolve、SCR构造/激活、ConfigAdmin配置变化和停止，并接入真实扩展聚合。若出现不可用API，先找成熟公开适配；不得通过删非平台约束、伪造capability或fork库核心掩盖。原始JAR保持不变；批准授权实施本规则，不代表尚未执行的平台资格已通过。

Repository解析优先Felix Utils 1.11.10的公开StaxParser/BaseRepository或等价成熟R5实现，Host先验证字节再交解析器，不使用会绕过来源政策的自动URL下载。其javax.xml.stream依赖在Android需显式携带成熟StAX provider并验证；不能宣称Android内置完整JavaSE XML。这个适配若失败，换成熟解析实现，不立即自研Repository XML解析器。

Repository osgi.content负责摘要/URL/大小；Host保留来源信任、过期、防回退、取消、原子发布和安装保留。标准increment不是单调generation；可用独立签名的新鲜度封装保护标准index原字节，不能重建一份工件目录。已有签名库/验证流程用于防御性完整性工程，本设计不更改密码算法。Feature/Repository及显式高级ConfigAdmin的Android可用性分别验，不能用旧Core/SCR实验替它们担保。

**步骤4远程Repository接线。** 细化上述标准内容权威与既有信任职责：发布根固定提供`repository.xml`、`repository-freshness.json`及其detached signature。新鲜度JSON仅含`schemaVersion: 1`、`repositoryId`、`generation`、`issuedAtEpochMillis`、`expiresAtEpochMillis`、`indexLength`、`indexSha256`，不包含工件列表。沿用既有`keyId/signature`文档和JCA验证流程签验原始freshness bytes；先验证封装，再获取XML并核原字节长度/摘要，最后经过局部Woodstox预检交Felix StaxParser，不规范化或重序列化XML。保留过期、防回退、同generation不同原始封装拒绝；网络/解析完成后在原事务内重核配置revision、配置值及完成时刻时效，再核generation并发布。同一原子缓存保存原封装、原XML和签名信息，重开重新验证，不信任单独的已验证标记；失败保留前份缓存，过期内容仅可stale展示而不能授权ticket。既有transport承担URL访问，Resource不得自行下载绕过来源流程；referral未支持时具名报告，不让parser自动递归下载未经此入口验证的索引。

现有ZIP内bundle-only index保持其离线职责；外层发行索引在最终Feature、DEX与ZIP完成后生成，不能装回被其摘要引用的ZIP。构建端直接使用固定bnd 7.5.0公开ResourceBuilder/CapReqBuilder/XMLResourceGenerator，DEX沿用bnd分析结果，Feature JSON和ZIP增加标准osgi.content capability。二者的osgi.identity均用合法symbolic-name `lsprivilege.content.<sha256>`、`type=unknown`及`Version.emptyVersion`；不把含冒号的Maven ID塞入identity name，也不用emptyVersion比较业务版本。Feature Resource以附加属性`lsprivilege.feature.id`保留完整标准Feature ID，该属性是项目约定。ZIP对每个Feature各有一条osgi.content informational requirement，以精确Feature JSON摘要过滤，并标记`effective=meta`、`resolution=optional`、`classifier=feature`；`feature`同样是项目关系值，不声称OSGi定义了本项目发行格式。该关系不触发通用依赖求解，不新增私有entries或XML codec。

候选是已验证Resource的内存视图，以精确Feature ID、Feature JSON摘要及ZIP摘要区分；请求、ticket、下载及审计贯穿精确Feature与内容身份，URL/大小/摘要只来自osgi.content。相对URL相对外层index地址解析；同内容多个位置保留且ticket固定其中一个已验证位置，不依赖遍历首项，不引入自动镜像重试。相同Feature ID而不同ZIP内容是不同候选；歧义不得静默合并。版本比较采用成熟`maven-artifact:3.9.11`的ComparableVersion处理Feature ID版本，保留显式allowDowngrade、自动更新政策及来源约束，不自行解析版本或用比较结果代替授权。

下载通过原stager核ZIP长度/摘要后走纯内容prepare；必须核实实际归档含请求Feature ID，且该Feature的原始JSON摘要等于关联Resource，然后才允许管理状态提交。不能在带恢复副作用的installDistribution返回后补验。Repository候选F1安装只恢复精确F1，不启用它，也不恢复同ZIP内已撤出的F2；这与用户显式重装整个distribution的范围不同。替换仍沿前述from/to单次E/W提交，未选中的同归档Feature不变。核验失败可留下已验证但未恢复/启用内容，不能改E/W；原子提交后force失败的重读语义不变。

本批替换PluginRepositoryCatalog私有entries解码及Repository候选→ticket→下载→安装中的旧PluginPackageIdentity/versionCode/InstalledPluginPackage分支，不加未投产协议迁移层。保留配置、信任、新鲜度、transport、取消/并发、审计与provenance；旧bootstrap等仍有消费者的结构不冒称已删。复用MultiBundlePublicationTest核最终Feature/ZIP Resource及关联，PluginRepositoryDistributionTest保留信任/新鲜度/失败和精确管理范围断言，AndroidPluginRepositoryTransportDeviceTest使用正常scan ZIP实际URLConnection下载、安装并读回管理目录；API31同时验证新增成熟版本比较依赖。此批不前置UI、不改变普通对象寿命，也不关闭选择/冻结/物理回收。

来源承接保留原行为：实际归档摘要/长度、目录内容地址和标准内容验证独立建立有效安装身份，原origin文件单独返回Valid(source, installedAt)、Missing或Corrupt(reason)。缺失、坏JSON或origin身份与实际内容不符，不伪造来源/时间，也不把仍有效的内容当成不存在；payload损坏仍失败。自动更新仅接受符合原政策的有效Repository来源；来源未知时显式新候选安装仍可用，但不豁免降级、候选核验及精确替换规则。新安装原子写入正常origin，幂等重装不覆盖未知旧来源，不恢复旧旁表。当前Feature匹配多项或E/W损坏分别具名AMBIGUOUS/INVALID_STATE，不折成null/NOT_INSTALLED；有歧义时需要精确replaceFrom，不借歧义绕过自动来源或降级判断。原来源用例实际删除/损坏origin，不能改成LOCAL_USER来替代缺失/损坏覆盖。

Android API31首次实际仓库资格在平台Ed25519服务缺失处失败；官方Signature支持表为API33起。保留既有Ed25519、X.509 key和原字节签验协议，固定成熟`bcprov-jdk15to18:1.87`，向JCA显式传局部provider对象，同时用于配置key解析和验签，不改进程全局provider注册、不自研密码原语。发行侧签名为显式Gradle任务，与无需密钥的remote XML生成分开；已签发行使用独立输出目录，避免remote重建删掉签名。发布私钥仅执行时读取，不写入发行工件。是否兼容API31仍以适用设备资格为准。依据：[Android Signature支持表](https://developer.android.com/reference/java/security/Signature)、[Bouncy Castle发行入口](https://www.bouncycastle.org/download/bouncy-castle-java/)。

**步骤5准备工件与provider元数据消费。** StandardPreparationInput之后先接真实输入所有权，不把空close或无删除消费者的计数视作保留。AndroidProviderPreparation构造无文件/framework副作用，caller先取得handle；取得输入和启动provider是两个明确交接阶段。首个私有根及child路径在创建前归该attempt登记，只有实际创建成功的路径才允许清理；部分创建/清理失败仍由caller持有的handle承接，不能因prepare抛异常丢失owner。Manager在原事务中只按捕获eligible集合复制精确归档，核副本长度/摘要、实际Feature ID与原JSON bytes，再从固定副本抽取并核bundle长度/摘要，不回读live E/W重选。runtime仅使用私有根内只读工件；原安装路径以后变化不影响该准备结果。此类副本是实际执行输入，不承担安装回滚或第二工件store。

同物理bundle只有一个materialized child；每项retainedInputs只持有并删除本child的独立source文件/子目录，不删除同摘要共享归档、兄弟项或父根。父attempt先登记整个child子树，再调用现有materializer，覆盖其失败catch中可能只作为suppressed报告的部分清理。父根和共享归档最后由attempt清理，不另加通用lease/refcount层。仅显式高级DS的SCR/ConfigAdmin使用已有android-runtime正常ZIP、标准index和derivation，通过按需outgoing variant接APK staging；默认业务不产生这条依赖。固定实际bytes/摘要与来源，不按文件名推断、不伪造Feature、不在运行时选最新版。

复用AndroidFelixRuntime resolve与冻结访问图；默认不启动AndroidComponentServices。预期publication全集来自同一次capture的已核验声明目录，逐精确Feature安装、bundle内容/revision及publication认领，不按FQN合并或取前N项。沿已有definitionProvider字段从其所属实际Bundle/revision加载生成入口，核生成入口的定义归属、零参构造和PluginDefinitionProvider接口Class同一性；contract/product/dependency Class按实际wires核验，合法imports不要求由实现bundle定义。仅构造无业务状态的生成metadata入口并读声明Class/dependencies，不调用definition(input)、Koin graph.get或业务factory，不创建SDK Context。入口缺失、重复、不可加载、类型不符或目录与bytes不一致均具名诊断；未知目录不当已知空集合。不新增registry、全局扫描、Activator或按类名猜入口。元数据实例/反射事实仅归准备handle及其交付图，不进入应用级强缓存。直接生成入口必须为无静态业务状态的零参metadata类型，其初始化/构造不得调用作者factory、object getter或业务构造器；不能用运行factory来确认产品Class。这是新目标，不是既有DS资格已证明。

**步骤5元数据到冻结业务路由的有限接线。** 在上述provider metadata准备之后，从同一个StandardPreparationInput及其已核验的完整metadata生成内部不可变`StandardBindingPlan`；只翻译业务选择，不调用definition/create、不创建Context，不另建模块求解器或递归DI。计划保留捕获domain/revision、精确caller publication、候选/选择来源、每publication的构造依赖与动态Operation/EP路由，以及具名未决诊断。publication身份使用精确Feature安装、bundle ID/摘要、声明kind/id/type及上文publicationId（现存componentName原值）；一个publication作为provider caller时，以它自身身份建立路由，不继承root caller配置。共用物理bundle不抹掉Feature/publication归属；无法唯一归属的候选须报告歧义。当前仅有root callerConfiguration，没有provider独立配置持久字段，计划不复制root配置给其他provider，也不宣称已完成其配置交付。

选择先核静态业务合同，再核实际Class：候选适用性沿捕获executionDomain与原业务声明判断，domains仅为声明适用事实；函数保留逐callable事实，不将并集替代各自声明，也不据此新增普通方法授权、逐方法拦截或关闭代理。从captured eligible目录关联operation声明、contribution的contract引用和extension-point声明，按合同kind/ID及所声明type定位有效合同空间；外部合同引用不凭空补成重复声明，shape取同源已核验投影，不用component/实现版本或FQN替代合同身份。需统一空间内同ID不同精确shape为`ContractShapeConflict`。缺失/UNAVAILABLE shape或不可解释目录保留`ContractMetadataUnavailable`及具体原因，仅表示相应兼容路径尚未获证；public property、泛型、context、extension、value-class等因当前ContractShapeFacts投影缺口而未获精确shape，不表示其合同/签名非法，也不据此关闭整个准备。确需跨实现兼容证明的消费链须局部保留未完成并修正投影；不能用Class可赋值、静默放行或跳过该项代替shape证明，未涉及该兼容路径的本地目标不因此新增禁令。相同shape的不同publication仍是不同候选。构造metadata中的contract Class须通过其owner的实际resolved Class关联上述合同事实；无法确定对应合同为具名依赖诊断，不猜一个同名类型。业务候选集确定后才按允许的默认政策作选择，再核requester的resolved Class与选定serviceType可赋值及实际wires；Class不兼容为`ClassSpaceMismatch`，不能先按当前wire/Class过滤到只剩一项而偷偷代替业务选择。

无override时，Operation唯一适用候选记录默认选择，多候选为`AmbiguousOperation`，缺失为`MissingOperation`；EP MULTIPLE固定完整适用贡献集合（已知零贡献为合法空集合），SINGLE多候选为`AmbiguousExtensionSelection`、缺失为`MissingExtensionSelection`。集合顺序只用于可重现记录，不按ranking、发现先后或first缩减成员；任一选中成员不兼容就保留整项失败，不静默丢弃。同合同/shape的v1/v2无override仍有两个候选并报告歧义，即使Felix当前只将requester wire到其中一版。StandardDomainRecord尚无逐caller override字段，本批不新增或伪称已有显式多版本选择；后继提供精确选择后仍须独立核Class，同bundle多caller的具体类canonical身份缺口不由本计划解决。

必需构造参数按provider.dependencies的parameter生成精确dependencyKey；带point的集合参数按同一EP政策生成collectionKeys，并核point与成员合同。计划保留各publication的构造可用状态；选中根及实际请求创建的provider，其必需构造边缺失、歧义或不兼容必须在该对象构造前具名拒绝，不交付半实例、不换候选。动态resolve/extensions不能从body可靠推断使用情况，故为每个provider caller投影可见业务路由全集及未决查询诊断；未使用动态查询的缺失/歧义不升级为整个准备失败，实际查询该项时按已冻结诊断拒绝，不读live registry重选。未选候选自身的构造诊断也不阻断无关根。计划不提前创建依赖或模拟Koin构造，不把这些路由投影扩成第二个DI graph solver。

历史DS资格（仅沿革，新链不复用其PASS）：原AndroidScanAggregationDeviceTest曾按以下方式接线：正常安装/capture/provider metadata后计算plan，用其精确provider关联、dependencyKeys/collectionKeys及每provider的operations/extensions生成既有OsgiDefinitionBinding，删除原手填边和重复来源的路由表，再执行已有typed caller与两次过滤业务断言。这样计算错误会实际改变创建/调用结果，不能仅在另一份硬编码路由旁断言plan相等。可暂保留该资格已有且明确标识的旧SDK测试Context身份，不将其映射成标准Feature、不宣称产品Context/公共身份已接通。少量直接算法场景仅验证业务歧义不得被wire掩盖、shape冲突与MULTIPLE不得丢成员这三类真实风险，不重复Android scan或无改动矩阵。本批不改变caller-owned普通对象、metadata handle close或真实工件owner合同；标准Context身份/旧bootstrap编译闭包、实例交付前owner转移仍是后继条件。

**Android Connect已解析访问关系的独立承接（步骤5必要后端细化）。** API31单变量实验79094中，原scan不停framework的对照通过；stop变体在公开stop/wait确认STOPPED、材料仍保留时，首次owner about.txt读取即被AndroidBundleClassSpace.requireCurrent拒绝。原日志归档于`shared/build/outputs/android-runtime-qualification/held-caller-framework-stop-resource-failure-api31`；API资源及首次业务invoke未执行。该结果证明现有运行期依赖live wiring的访问路径不能直接用于交付后停止framework，不证明底层文件丢失，也不允许仅删除guard放行。

Felix继续唯一负责解析。AndroidFelixRuntime.resolve在公开FrameworkWiring.resolveBundles成功后、平台组件/业务provider启动及metadata交付前，安排connector完成一次访问图捕获：仅在该捕获阶段读取公开BundleWiring、BundleWire和BundleCapability，以实际resolved revision关联已固定的材料节点，不按BSN/version重选。先为所有参与revision唯一建齐Android loader节点及明确Host节点，再填入精确package import、原顺序Require-Bundle/reexport边与export include/exclude事实，处理互相引用后统一发布不可变图。所有非Host节点及其边必须直接引用connector自身唯一创建的实际Android loader；不能保存providerWiring.classLoader等Felix托管loader或包装器，因为其可能实现BundleReference并反向持有Bundle，当前自有Dex loader并不实现BundleReference。公开wiring只在捕获期用于revision与自有loader的关联核验；非Host provider无法关联时具名报告该输入的能力缺口，不降级保存框架loader，也不将此扩大为全局插件禁令。捕获前后核实际wiring/revision一致，任何缺节点、身份变化或填边失败均不发布半图，由原准备handle承接失败清理。早期Connect getClassLoader可取得唯一节点，但未完成发布时不得用部分边执行类/资源查询，也不回退live backend；不能因递归构建provider loader生成两份同revision节点。

发布后的AndroidBundleClassSpace只执行该已解析图，不再持有Bundle、BundleWiring、Wire或Capability，不调用Bundle.loadClass/adapt或重新查询registry；临时builder及捕获引用在发布后释放。节点只持上述自有实际loader、材料与深复制的访问事实，不捕获ArchiveContent/connector/framework作为本地访问闭包；不能以ClassLoader类型隐藏对BundleReference包装器或其他Felix托管对象的引用。Host节点使用实际Host loader及明确export事实，不保留system bundle wiring或扩大boot delegation。现有AndroidWireDexClassLoader的本地DEX定义、完整有序class/resource根和ABI native搜索路径继续复用；connector捕获与冻结节点合为同一正式运行路径，不维护长期live/frozen两套后端，不实现新resolver或动态update/refresh适配。本图只固定捕获时已建立的wires；首次DynamicImport建线、动态fragment及weaving不由本批自动宣称支持，也不由此禁止可信插件自行使用公开OSGi API或反射。

执行语义保持：Import-Package按解析到的provider原子委派，类缺失/不可见不能落回本地同包副本；Require-Bundle按原wire顺序访问，保留reexport、包split与允许的后续required/local查找。class export include/exclude仍按原导出事实作用于类访问，不套用到package资源；getResource/getResources保留import/required/local与Bundle-ClassPath的现有顺序、可见性及枚举完整性，不为方便去重不同实际资源。provider访问改为节点间loader调用，循环保护按冻结节点维持；这些是对Felix既有结果的执行，不自行重算imports、uses或版本选择。框架停止只结束其基础设施，不能再通过live revision guard阻断已冻结访问；合法性在捕获/统一发布边界核验，材料删除权则由真实owner单独控制。

本后端批以原scan实验转正式资格：同一工件/输入下保留不停framework对照，变体在已持有caller及metadata断言后公开stop/wait且保留材料，首次经held owner loader读取既有owner/API资源并执行原typed业务与两次过滤断言。必须保留原失败证据并在同一真实路径重建验证，不能改为忽略异常或只读文件绕过loader。通过只证明停止后这些首次资源/业务使用仍有效，不称完整未加载类覆盖、普通图GC或完整资源owner已实现；不新增JDWP/helper类/GC矩阵。

新默认产品Context批须以真实Diagnose承接该图并交付普通对象：从精确provider取得caller-private definitions、配置真实Context后，在业务对象对外交付前将材料删除权从preparation单向转移到caller图/实际loader可保持可达的输入owner；不得由metadata handle.close继续删除交付对象所需文件。转移与close在同一owner状态下互斥认领，close已开始则不得再交付，转移成功后旧handle不再清理已转移材料；显式高级DS的live服务另由真实consumer可达的基础设施owner承接，必要服务未终结时不得随metadata关闭停止，不另加通用lease层。删除权转移前失败仍沿原可重试清理；转移不能伪装为材料已释放，也不能把无Context对象遗漏于只挂Context的保留路径。访问图可持有输入owner，但用于最终清理的状态只登记实际owned材料/路径及失败进度，不得反向持有loader、访问图、Context、Koin图或业务对象（包括通过framework/connector间接持有），避免将潜在GC收尾变成自保活；仅冻结后端的该批不借此选定weak/Cleaner机制；下一产品Context批按下文明确API31引用队列承接。native/后台工作终结、逃逸URL/stream及其晚打开材料、不可达判定与最终回收、反射元数据可能保留loader的成本仍须后继具名核验，不能以STOPPED或本资源资格跳过。标准公共身份及旧bootstrap必要编译/退役闭包仍与真实Context同批收口，不再以冻结metadata替代对象交付。

**历史DS metadata准备与清理资格（保留沿革，不是新默认链的执行指令）。** 未移交材料的metadata准备handle的close先处理uses/trackers/ComponentServices并尝试停止framework、等待安全停止。前置cleanup任一失败，即使随后收到STOPPED也保留失败项和诊断供重试；本批统一在全部已登记前置cleanup成功、framework确认安全停止后才关闭children/source并删除父根。删除失败保留对应项，不标CLOSED；stop抛错或超时保留所需文件，尚无framework的早期失败可清理已登记的部分目录。该close只适用于尚未交付业务对象的metadata阶段，后续创建普通对象须另行延续所有权，不能当作caller对象寿命上限，也不以STOPPED推导native/后台工作终结。资格复用原AndroidComponentServicesDeviceTest单例：保留真实CM更新/读取/删除断言，增加正常scan安装/domain捕获→取得实际副本→移除测试临时原来源→启动并取得provider metadata/资源→close清准备产物。原scan业务断言不削减，不扩本批未承诺的GC/worker/native矩阵。

**步骤5真实标准Context与普通对象交付。** 公共PluginIdentity收口为`feature: org.osgi.service.feature.ID`与`archiveSha256`，ModuleIdentity为`plugin`、`artifact: ID`与`contentSha256`；ExactExtensionRef及PluginResourceRef以ModuleIdentity作为唯一来源，再附点/贡献ID或resourceId，不重复保存可分歧的plugin/module身份。Feature、归档、bundle及内容事实直接取同一capture/plan，Host核成员关系；不伪造Long、不公开Legacy/Feature双身份。SDK只公开依赖Feature API，Host精确export其同一API类空间；旧stable/shortcut及toPackageIdentity回转不从标准ID猜旧包，保留独立数据合同坐标的用途，不把它重新当安装身份。

**新增公开配置读取细化。** PluginContext增加`configuration: JsonObject`，提升SDK已有JSON依赖为正式公开依赖；Context内部保存规范输入的受控副本，读取不暴露可改写原快照的嵌套容器。原StandardDomainRecord的root-only callerConfiguration替换为单一精确publication→配置map，root与其他provider使用同一权威，不并存两份根配置；同一ActivationStore记录、revision/CAS和capture事务承接，不新建配置store。配置只能按该publication的精确Feature/bundle/component身份取得，缺项取自己的空配置，不能继承root值。它是本次绑定的不可变输入；settings仍是可变DataStore用户状态，不能把构造时读取的实时preferences伪称冻结配置，也不在管理更新后改写旧图的configuration或路由。

生产Context factory复用OsgiPluginContext及caller-private Koin：operations/extensions取每provider的plan；storage复用已有路径校验和实际文件实现，标准Feature/bundle family组织持久数据，精确内容组织cache/临时材料，不把旧manifest目录冒充标准身份；resourceLibrary复用FileResourceLibrary的原bytes/revision合同；settings复用Android MultiProcessDataStoreFactory/Preferences serializer，以实际标准作用域路径复用基础设施实例，其缓存不得持Context/Koin图/业务产物。标准新目录的普通preferences真实读写与已声明schema/default/migration分开，已有schema数据不得在缺少解释时当普通新文件覆盖，后继迁移不冒称已完成。localization复用真实locale source与标准内容catalog，files从实际Feature文件用途/目标事实打开固定内容；明确无声明按原Missing结果返回，未知事实保留诊断，不能用匿名stub或假空目录代替。logger复用Log4j上下文封装，记录标准身份/内容/domain；普通Context不沿旧PluginContextScope、ScopedPreferencesDataStore或run-close日志门使对象失效。数据基础服务可长寿命持自己的路径/store/scope，不能因此反向保存普通业务图。

**files/localization的标准内容来源细化。** 当前ResourceModel(id/path/mediaType)、I18nBundleModel(namespace/locale/path/default)及PluginFilesImpl/PluginLocalizationImpl均由LoadedPluginModule旧manifest提供，正常AndroidPluginFeatureTask目前只输出lsprivilege.declarations，scan现只有各bundle的about.txt；不能据此假称已有标准资源用途schema。本批新增小型`lsprivilege.content` OPTIONAL JSON Feature扩展，仅承载文件/语言bundle用途，不重复Operation/EP/Contribution注册或嵌入整个旧Data系统。每bundle的唯一可重建投影为`META-INF/lsprivilege/content.json`，v1字段为`schemaVersion`、`files: [{id,kind,path,mediaType?}]`与`localization: [{namespace,locale,path,default}]`；kind由file/directory用途声明产生并核对最终entry/prefix，entry长度/摘要取最终受验证内容，不由用途记录取代Repository工件身份。path为该bundle内规范相对entry/prefix，目录child规则、mediaType、locale canonicalization/fallback沿已有服务语义；Host只按实际owning bundle读取，不能被同名import资源替换。

作者源头是正常androidPlugin下新增可选content Gradle声明，例如file(id="about",path="example/scan/owner/about.txt",mediaType="text/plain")及localization(namespace="example.scan.owner",locale="en",path="example/scan/owner/i18n/en.properties",default=true)，无需手写两个JSON。该语义不能从任意文件名可靠猜出，故明确是新增的可选用途声明负担，替代旧resources/i18n用途输入；普通只发布代码的作者不必填写，也不限制公开ClassLoader/文件访问。producer从这一个输入生成bundle投影，经正常bnd/D8保留；FeatureTask从最终DEX JAR读投影，按真实bundle ID包装`{schemaVersion:1,bundles:[{id,projection}]}`，由FeatureService写标准扩展。所有SDK producer即使无用途也生成明确空投影；外部bundle缺投影为不可确认，不能当已知零用途。Host只维护一份content schema解码，仿现有declarations的JSON tree同源核对Feature副本与已验证bundle投影；已知v1空列表/不存在ID才返回MissingResource/MissingNamespace，缺失、未知版本及副本不符分别保留目录诊断，实际查询为带原因LoadFailure，不改标准安装有效性或让未使用服务阻断Context。scan-owner复用现有about.txt，另加正常en.properties（scan.title=Scan Owner）；同一生产owner Context须正向open("about")得到真实metadata/bytes，openBundle("example.scan.owner","en")读取真实语言内容，并保留fallback与未知/无声明区别，不能以全部Missing或测试自行直读ZIP代替调用生产Context服务。

AndroidStandardPluginHost成为AppContainer的真实组合入口，复用同一PluginManager与标准安装/管理状态，提供`prepareCaller(domainId, expectedRevision)`返回调用者先持有的准备handle，再由其`createCaller()`返回普通对象；不把业务对象存进应用级state。实际链为capture→copies→resolve/冻结访问图→metadata/plan→生产Context/definitions→必要metadata结束与材料删除权转移→Koin创建/普通caller交付。AppContainer.refreshPlugins现有previous.close→旧bootstrap.open替换为同一Manager的refreshManagement快照读取，管理state不持已交付图，refresh不得close、stop或重建旧对象所需图；AppContainer不再自动调用旧AndroidPluginHostBootstrap的.glplugin/installBundled/buildRuntime链；其旧PluginRuntimeSet/PluginRunRuntime→PluginRuntimeContextFactory/ScopedPluginContext→toApiIdentity实例化和旧SDK引用制造必须随新入口接通退役，不能伪ID、source排除、throw/TODO或测试fixture维持假生产入口。只做组合根与旧运行入口必要退役，不重做UI；UiCompositionOwner/RunPage现有PluginRunPanel调用点消费真实管理状态，标准Run/Attack面板适配尚未接入时明确呈现该能力未接入，而不因标准内容已安装或普通caller可创建就返回fakeReady、伪造旧Attack runtime或触发旧bootstrap。prepareCaller/createCaller仍是AppContainer可实际调用的非UI产品入口，面板缺口不取消该入口。管理refresh不启用Feature或启动framework。Data/Attack/worker中身份值/序列化的必要编译适配与旧创建源退役须列明，不等于新Data迁移、Attack/Container或worker执行已实现，保留独立的业务和真实物理终结职责。

材料以一个共享token承接，不逐实例建缓存/计数容器。冻结loader图（覆盖无Context对象）、Context/Koin图、实际材料accessor和真实物理工作owner持token。transfer与close在同一owner状态下互斥：所有实际loader已attach同一token、phantom清理record已成功登记且必要metadata清理成功后，才允许完成删除权转移/返回对象；任一前置失败仍由原准备handle拥有材料并可重试，不存在双方都已放弃所有权的间隙，也不使已登记但尚未转移的record提前删除。成功交付前必须单向认领删除权；close先开始则不得交付，成功转移后的旧handle不得删材料。未转移失败沿原可重试清理；转移后构造失败也不擅自销毁可能已逸出的依赖或资源。API31采用公开PhantomReference/ReferenceQueue：应用级reclaimer强持phantom record及材料清理状态，不持referent/token，get不能用于取得referent；清理状态只存实际owned路径、顺序、已完成项和技术失败事实，不通过callback/异常附带对象/framework反向持loader、图、Context或产物。队列到达且所需前置基础设施/物理工作已安全结束后，实际按child/source/共享归档/父根顺序删除，失败保留记录与诊断可重试，不标已删除；不能拿人工enqueue或一次System.gc当不可达证明。该机制不是仅记释放计数，也不承诺GC时间。Android Cleaner从API33提供，不用它抬高minSdk或依赖隐藏API。[PhantomReference](https://developer.android.com/reference/java/lang/ref/PhantomReference)、[ReferenceQueue](https://developer.android.com/reference/java/lang/ref/ReferenceQueue)、[Cleaner](https://developer.android.com/reference/java/lang/ref/Cleaner)。

普通生成definition-provider不缓存业务图、其闭包不依赖live DS时，可在取得definitions后结束metadata基础设施，冻结loader和材料仍有效；不能由scan局部证据推导所有DS可停。高级DS输入、动态辅助服务或确需持续基础设施的依赖，须由其真实基础设施owner保持服务/framework及材料的有效期，先满足实际终结条件再释放相应持有；不能统一stop、用队列代替停止，或为了本批简化禁止此类公开能力。本批只交付正常生成provider的普通scan闭包，不宣称任意高级DS的GC式退役已经解决；如实际选中依赖需live服务，必须保留该需要而不能偷偷套用普通关闭路径。

新默认验收使用真实bundled Diagnose及独立Provider，通过生产AndroidStandardPluginHost/Context factory创建，不使用旧SDK测试身份或匿名服务替身；核真实Feature/module身份、provider各自configuration与真实settings读写、locale/files/resources来源，保留原typed调用及两次过滤。管理启停/更新和后续capture只影响新图，已交付对象仍能使用其原配置/选择/材料。材料回收仅验证不反向持有referent的清理机制、实际删除和失败重试，以及URL/stream/物理owner持有时不提前删；不新增GC矩阵，不以这组机制资格宣称本scan整图已入队或完整退休。默认factory使用已批准有限IR适配，资格落在真实Diagnose Provider；旧callBy强Class缓存问题与未提交IR实现不算已经关闭。不得用新chain绕过loader/token真实回收判据。

### 6. native、数据与其他业务边界

native仍按精确内容、目标ABI和加载owner准备不可变搜索目录及DT_NEEDED依赖；JNI/System.load/loadLibrary/JNA自由保留。Host不绑定业务symbols，JVM共享JNA与插件私有JNA对象不可混用。framework/类加载器隔离不保证链接器namespace、JNA缓存或同名依赖隔离；Framework STOPPED不证明native unload。必须测试同版本跨会话、不同内容同SONAME/传递依赖、私有/共享JNA及晚加载。

**Android native接线细化。** Connect自供loader不能依赖框架托管loader替其准备native；公开osgi.native capability/wire描述环境而不提供选中文件清单。复用成熟header解析、OSGi Filter/VersionRange及同次framework实际环境，薄适配只选择Bundle-NativeCode的clause/paths并接入既有物化器和唯一Android loader，不选择模块或另算wires，不使用Felix内部NativeLibraryClause，不为首个smoke增加单clause产品限制。ANDROID-NATIVE-SELECT-01要求保留原逗号clause组和组内全部paths：FelixUtils公开parseDelimitedString保组，再parseHeader取完整attributes；不能把展开后的path当独立clause，也不能用getAttribute丢掉重复属性的OR。保持标准匹配、osversion floor优先、language优先及原header顺序，无匹配及可选末尾星号按标准承接。同一clause重复osversion时，先OR判断是否匹配，再以该clause全部范围的最高floor排名，与固定Felix 7.0.5行为一致；这不是规范唯一解释的断言，固定框架源码只作行为参照，不构成生产私有API依赖。[Core native算法](https://docs.osgi.org/specification/osgi.core/8.0.0/framework.module.html#framework.module-nativecodealgorithm)、[Connect自供loader](https://docs.osgi.org/specification/osgi.core/8.0.0/framework.connect.html#framework.connect-bundleclassloader)。

ANDROID-NATIVE-ENV-02要求先拥有代码及源副本，在同一个framework初始化后取得实际native capability aliases及有效launching properties，再准备native并一次固定结果，之后才创建loader、resolve/冻结和交付；不另开探测framework，不在已交付图中改搜索事实。任意selection-filter必须消费该次实际属性，ABI对应当前进程而非仅取设备支持列表首项。公开API实际提供环境的时点及属性读法在实现中定点核实，未知不转换为全局禁令。ANDROID-NATIVE-LOOKUP-03要求选中但缺失的库保留选择事实，到实际加载时失败；basename重复保留原左首，即使首项缺失也不能用后项或系统同名库替代。必要时用公开findLibrary承接固定精确映射，未声明名保留原回退，不限制System.load/JNA等公开能力；不能把选中missing返回null而触发java.library.path误加载。[Android findLibrary](https://developer.android.com/reference/dalvik/system/BaseDexClassLoader#findLibrary(java.lang.String))。

ANDROID-NATIVE-OWNER-04沿用同次受控副本、child-owned只读目录及loader/caller持有的既有lifetime，不另造owner容器；准备失败走原cleanup/retry，metadata关闭和原安装回收不删已交付对象可能晚加载的材料。基础资格复用正常AGP scan和原API31单例：真实ELF经生产Host交付普通对象，在metadata结束及原安装回收后首次loadLibrary并JNI返回确定值，保留原typed聚合/资源断言。clause选择的有限反例按本批实际算法适用验证，不扩全native设备矩阵；此资格不证明卸载、同SONAME多版本、传递依赖、JNA或后台工作终结，第11步原门不降低。本段为原Android-native责任的实施细化，不改变作者/调用者API或生命周期合同。

**Context材料的实际逃逸边界。** SDK返回的材料URL由实例级URLStreamHandler保持token，实际URLConnection和FilterInputStream/包source继续承接，成功关闭stream后才释放其持有；实际材料I/O在完成前保持token强可达，必要处使用API28已提供的公开Reference.reachabilityFence，不增加普通业务方法gate。不能只让Context持token而漏掉独立保留的URL/connection/source。此适配保证实际提供的URL/通用URLConnection/source访问合同，不假称所有JarURLConnection子类型或转字符串/裸Path后仍透明保留；若真实consumer依赖具体connection子类，须针对该用法保持合同并资格，不能只改其强转或忽略异常过门。Host已知native/Container/物理工作owner在真实终结前持同token；GC入队、framework STOPPED或Java资源关闭都不代替native/后台终结。任意裸Path/JNI/第三方缓存无法由queue自动识别，具体使用须保留真实owner条件与诊断，但不得把这些潜在任意逃逸升级为普通Context构造、公开插件API、反射或native自由的全局禁令；不宣称本批已完成它们的自动追踪和物理回收。[Reference.reachabilityFence](https://developer.android.com/reference/java/lang/ref/Reference#reachabilityFence(java.lang.Object))。

若现有支持组合不能在同进程正确并存，记录真实平台限制并回设计：不可静默错误复用，也不可用透明RPC或拒绝加载冒充“多版本通过”。只有用户/插件显式选择的Container/forwarding可以提供物理隔离。native资源保留到已证明的句柄释放或进程退出；原Shizuku PID absence门不被替代。

ResourceLibrary/ArtifactStore/安装store/数据迁移保留产品责任：原始bytes、stable data contract、revision、事务、copy-on-edit、引用保留、冲突与失败语义。codec/provider/editor/matcher/converter是通过声明/工厂交付的caller-owned业务对象，不再有独立EP实例容器；适用的工厂/基础设施才是DS服务；包版本不能推断数据格式。格式转换需明确步骤，不因已有Resolver就猜数据转换链。用户资源与包代码寿命分开；破坏性schema迁移在仍有旧版本写者时不能就地覆盖，需等待、并存新数据空间或明确兼容迁移，选择属于具名迁移计划，不由DS自动决定。

UI继续Compose共享实际runtime，业务准备state不随UI profile切换重建；Provider成功产值后由Host保存再更新选择。日志继续成熟Log4j2及native桥，语言资源/typed settings/storage作为可注入服务，不强制一个巨大Context。Custom可使用所选引擎的成熟JVM互操作访问已选运行内服务，不恢复一刀切反射禁令，也不承诺任意引擎自动懂suspend；尚无首个引擎消费者时不建通用OperationValue协议。脚本到suspend/生命周期的薄适配由实际引擎资格验证决定，不能暗中跨进程。

### 7. 删除、保留与新增映射

删除以新消费者接通及适用验证为条件；本轮不删除生产文件。下列文件路径以仓库根为基准，类的业务部分不能按文件名机械清空。

| 层/路径 | 目标 | 必须留的项目责任 |
| --- | --- | --- |
| plugin-devel/api中的Operation/Contribution/ExtensionPoint、Operations、ExtensionArea、PluginContext | 保留作者/调用者接口与必要行为；替换底层 | 不强制更名/新增DS注解；Generated SPI不属于作者手写合同 |
| plugin-devel/operation-ksp中的生成 | 缩为声明→生成定义目录、必要实例化/注入适配、特殊形态发布适配及边界metadata | 不能承诺全删KSP/proxy；删除typed本地通用dispatcher/重复构造缓存，shape不再替代标准类空间 |
| shared/.../host/ExtensionAreaImpl.kt | 保留门面职责，删除反射构造/自研实例容器 | 完整固定集合查询、业务实例/返回集合由调用者持有；框架仅持声明和适用的工厂服务 |
| 同目录ScopedOperations.kt、OperationRegistryImpl.kt、OperationBindingPlan.kt、OperationRuntimeAdmission.kt | 按职责重构，删除通用实例装配和typed本地method-key路由 | resolve、调用者持有、精确选择、已承诺动态入口/物理边界；删除普通方法关闭准入，不按类名机械删除 |
| 同目录PluginModuleRuntime.kt；jvmMain/.../JvmModuleClassLoaderFactory.kt | 删除手写模块图及JVM loader | Felix resolver/wiring；工件保留属于store owner |
| androidMain/.../AndroidModuleClassLoaderFactory.kt | 替换为公开Connect后端 | DEX/资源/native平台行为，不能声称此层零自研 |
| core/PluginPackageManifest.kt、PluginMetadataCodec.kt、ManifestSemanticValidator.kt通用模块/包部分 | 标准Feature/Repository/Manifest模型替代 | 资源/迁移/用途等业务schema校验移出，不整文件盲删 |
| host/distribution/PluginRepositoryCatalog.kt、PluginRepositoryModels.kt通用目录 | 标准Repository resource模型替代 | 信任、新鲜度、防回退、更新决策、provenance |
| PluginPackageStorage/Installer/DirectoryReader及PackageGlPluginTask | 删除旧格式专用读取和手写标准描述 | 原子store、保留、崩溃恢复、D8/native/业务扩展薄构建集成 |
| 新增但未提交ModuleBundleNormalizer、已提交ManagedOperation holder生成 | 不继续无条件扩大；普通class实例按调用者所有权交付后删除其统一holder，特殊factory适配单独评估 | 不因本次保留API而恢复全部旧实现；保留资源/MR反例 |
| PluginRuntimeSet/PluginRunRuntime/PluginRuntimeContext | 缩为执行会话owner和标准framework装配入口 | 配置、冻结保留和实际任务失败事实；不再拥有普通业务实例寿命或逐方法借用许可 |
| Container/PhysicalRunCarrier/RunHost及Resource/Artifact/数据事务/Compose宿主 | Container改通用lambda，删除强制OperationRef/Q/root适配；保留物理职责 | UID/PID、输入交付、死亡/取消、数据不变量、真实业务state |

Container仍需冻结入口/类型映射、服务/资源身份适配；闭包处理采用反射、打包字节码或限定Kotlin IR的范围待第8步资格决定，通用对象图优先交成熟库。新增/必须自研包括必要的业务用途/声明目录薄适配，以及具名适配而非“所有旧层缩小”：业务选择→精确Koin key；显式高级DS才配置标准服务、执行会话/工件保留、Android Connect/native、显式worker边界、项目数据/UI/脚本适配。每项都有消费者；不另写通用DI、模块求解、普通RPC、标准Feature/Repository codec。

### 8. 自研删减、独立方案比对与推翻条件

最新用户纠正保留Felix与业务概念，默认定义直接接caller私有Koin。代码证据：既有StandardDsRenderer只发布零参definition-provider，而CallerDefinitionGraph本已用私有Koin factory创建业务对象；AndroidProviderPreparation的默认DS层主要跟踪/借还元数据入口，没有具名默认业务动态Reference消费者。因此省去该中转，同时保留显式高级DS。与继续默认SCR发现相比，直接入口删除XML、服务等待/组件关联和默认平台启动成本，代价是Host须从精确目录逐项核验定义入口归属、完整性与Class；这些判据在上文明确，不以少文件数作为选择理由。不采用自建registry或Activator替代中转。新chain仍未实现/未验证。

若某种Kotlin形态不能由DS直接表达，应给出该形态的最小反例与限定适配，不限制所有普通方法或降低Container/native目标。标准DS资格保留作为框架能力证据；直接定义发现/工厂、Android普通调用、caller-owned引用图、完整集合/冻结和资源终结仍需各自证据。

用户要求的独立agent使用fork_turns=none，只收到需求，不读取仓库/现有方案/附件；初稿推荐平台ClassLoader + ServiceLoader + 显式工厂，复用Resolver/Repository。其原结论保留，不伪造两人一致。随后只询问其方案的责任归属，作者确认最初“三个机制”分组漏显了跨插件实例容器和类空间执行成本。

| 决定 | 独立方案A | 本版方案B | 比较结果 |
| --- | --- | --- | --- |
| 普通调用 | 普通接口、运行块内直接调用 | 现有resolve/Operation方法面，调用者持有普通对象，框架仅承担创建/注入及必要身份代理 | 早期独立草案未评估保留SDK语义，不能把旧一致结论外推到本次修订 |
| 组件 | ServiceLoader发现显式factory；内部可手写/Dagger | 同源目录精确加载定义，私有Koin创建业务对象归caller；高级DS按需 | 旧SCR直接持有实例的成本结论已失效；两者实际注入/依赖就绪成本须按新owner核验，不提前声称B已消除 |
| JVM类空间 | URLClassLoader/合同父层；若接受完整OSGi wires需自研执行 | Felix原生 | B直接退出自研JVM模块loader；A可选择较窄能力但不能算同等覆盖 |
| Android | DexClassLoader平台适配 | Connect + Dex后端 | 两者都需自研；B用标准wires为连接权威 |
| 冻结/物理运行 | 固定图、lease、显式worker | 冻结标准工件/实际wires、lease、显式worker | 一致保留业务责任，B不维护另一份组件图 |
| 分发 | Maven/Repository，未具体选择Feature | Feature + Repository +业务扩展 | B减少发行模型；不能把描述服务算完整安装器 |
| native | 指出类加载器不足，显式worker可隔离 | 保留同样物理限制及原要求 | 不接受把拒绝同进程加载直接算满足已承诺组合 |

推荐B的理由是“少维护一套运行系统”，不是框架功能更多。A适合插件数量少、显式手工装配且不要求完整模块/组件管理退出的产品；当前选择Felix解析与Koin创建/注入，额外自研DI/类空间不划算。Koin不承担模块连接；高级DS生命周期仍由SCR负责，不再维护一条备用产品实现。

若直接定义/Koin链无法覆盖Kotlin/Android真实消费者，或标准工具必须fork才能完成安装/类空间/metadata，定点回设计；不能默默恢复全量holder或旧manifest；保留API所需的具名适配以本版§4为界。若Feature/Repository依赖在Android成本高，先比较成熟实现替代和仅保留标准描述的薄适配，不把所有OSGi管理层一起撤掉。无可靠行数/人时数据，不给虚构维护节省百分比。

## Verification and authorization

<a id="verification"></a>

### 9. 验证矩阵与真实消费者

平台排期以§10最新用户纠正为准：下列两平台目标保留最终覆盖，但当前Android交付仅要求其适用平台及主机测试；Desktop actual/worker/UI在Android完整功能后单独验收，不作为本轮Android完成前置。

通用Container新增资格（不以单一literal demo结项）：JVM及Android31/37分别验证普通/suspend body、无Operation函数、多语句/泛型/可空返回、literal/函数值/方法引用/第三方来源；无Serializable的不可变Kotlin data class、嵌套泛型/多态/循环/alias、同FQN双版本对象图、context/服务重绑定、资源交付；mutable capture不自动回写；异常/取消/返回编码失败；minified release与编译插件组合。非工具构建函数值未解决时保留UNKNOWN，不把拒绝等同“任意lambda”通过。

本轮为CDA REVIEW及文档修订，没有生产修改或新产品运行测试。既有holder、DS/Connect、Koin局部资格只证明原范围，不验证本版默认直接定义链。

| 门 | 真实消费者/输入 | 必须观察的结果 |
| --- | --- | --- |
| V1 作者API与标准构建 | 原Diagnose Operation/Contribution/PluginContext源码不加DS注解；固定服务依赖构造注入候选与一次EP贡献声明；无参/context class、object/factory/静态形态；两个独立EP贡献；bnd→Feature/Repository→JVM/Android最终工件 | 普通class实例由框架创建/注入后归调用者持有，无框架长期实例缓存；特殊factory注册及所有权正确；无需作者双写XML/implementationClass清单；不再为了固定依赖持有整个context；sync/suspend及已承诺形态保持；静态目录构造计数零；Feature/Repository/CM Android基础资格分列 |
| V2 类空间与资源 | 两版不同业务内容、共享API+DTO、私有依赖、MR/multiroot/multidex；Host编译API | 两版同时可调用；Class身份与实际wires正确；资源首选/枚举符合标准；业务identity/shape与Class可赋值性分别验证；Android31及当前37分别验 |
| V3 选择与直接注入 | A/B consumer不同provider配置，provider再引用自身codec；未选默认、显式、冲突 | 框架按caller选择注入正确对象；provider不继承根caller；ranking只用于允许默认阶段；typed本地调用无通用method-key dispatcher/RPC，普通对象由调用者持有，框架不增加逐方法关闭代理；同publication配置身份可诊断；同接口不同点不串项，ALL不丢项，缺依赖声明可见但不得冒充可用实例，lazy失败不静默跳过；B先就绪且owner已激活、C后就绪时，最终调用实际消费B和C，不能只断言registry数量；相同contribution.id的两个版本/两个配置通过精确key区分；默认无CM；高级CM不能改写冻结业务身份 |
| V4 引用寿命与冻结 | 调用者持有Operation/贡献对象期间发生更新、禁用、卸载或执行结束；后续放下所有引用；挂起与显式后台任务独立终结 | 已有引用仍使用原版本/配置并可继续调用，旧资源/native可晚加载；新选择服从管理状态；框架无默认长期强实例缓存，完整引用图不可达后符合JVM/ART回收条件，不承诺立即GC；实际工作未结束不能提前回收外部资源；不再检查缓存对象关闭拒绝 |
| V5 真实产品纵切 | bundled Diagnose+独立Provider→资源保存→准备/显示→显式App UID/Shizuku Container→worker生成lambda入口，普通方法/Operation经工厂创建/注入后交付caller，不作为DS强持有的业务实例 | Feature/Repository定位生产工件，Android实际进入connector；UID/PID/输入/结果与选择一致；不依赖旧通用实例容器/模块loader；保留必要声明/实例化与身份适配；普通关闭准入桥删除，原物理退出门保留 |
| V6 native/数据/高级能力 | JNI/JNA两版本同名依赖、共享/私有JNA、原始bytes与转换、并行旧版数据写者、UI切换、Custom实际引擎 | native不串版本、保留到真正终结；格式/事务/Provider保存顺序不丢；迁移不破坏旧writer；Custom不透明跨进程，未选引擎不冒称完成 |
| V7 回收与维护面 | 重复打开/关闭执行会话及失败注入；标准产物构建 | 无不可归属FD/线程/lease增长；记录启动/RSS趋势；删除映射各有最终consumer和证据；标准模型不另有镜像权威；作者原注解/context/resolve/extensions保持，Container仅需lambda且不用手工get/unget；生成范围仅限§4，不残留第二实例容器 |

JVM/AVD/真机结论分列；API35旧实验不能外推31/37，DEX descriptor检查不等于Connect加载。没有完整退出证据不能以framework STOPPED或无异常替代。Desktop完整UI/worker支持仍按原范围，不因标准JVM资格通过而扩张声明。

<a id="roadmap"></a>

### 10. H6后继路线图：安卓功能按模块交付，Desktop最后实现

本节取代上一版M0–M7验证主题排期，作为当前功能实施顺序唯一入口；§9的V编号只用于验收覆盖。最新用户明确Android优先，当前路线图全部Android功能、非UI审计和UI完成后，再实现Desktop actual。主机JVM单元测试/标准兼容检查只是开发手段，不再单设JVM产品纵切作为Android前置，也不要求Desktop worker、平台actual或UI通过才能交付Android。平台公共合同保持可实现性，不提前开发第二平台。

用户已批准按本路线开始实施，原批准和历史证据保持原范围。下表每一行明确要写什么模块、先后依赖和用户可观察结果。已有功能不是一律重写：模块负责人先核当前实现，直接复用未受影响业务，只替换旧运行时接线；不以已存在文件或旧测试等同新合同通过。

| 顺序 / 任务 | 实现功能和主要模块 | 前置 | 本步完成后可用的结果 |
| --- | --- | --- | --- |
| 1 / gl-luo.1 | **公共SDK与Android插件构建**：plugin-devel/api、ui-api的最小合同；Operation/ExtensionPoint/Contribution业务声明、PluginContext、通用Container/Attack声明；薄声明及必要特殊形态适配、标准Bundle/声明目录/Feature/Repository产物，显式高级DS另行资格、Android DEX与发布集成；真实bundled Diagnose/独立Provider/KernelSnitch作为构建与消费输入 | 需求及本路线获实施授权 | API+两个独立贡献+聚合插件能从正常工程构建为Android可加载工件；Container先定对外合同，内部机制未锁；不制造JVM产品前置 |
| 2 / gl-luo.2先段 | **Android模块加载**：Android Connect后端、Felix启动、工件/资源定位、合同Class身份、私有依赖及多版本类空间 | 1 | Android进程能加载真实独立插件与资源，同名不同版本不串类；取代对应旧自研模块加载职责，不fork核心 |
| 3 / gl-luo.2后段 | **默认定义直连与开发者调用面**：精确Bundle定义入口、caller私有Koin、Contribution完整发布、普通class创建与必要factory适配、resolve、extensions、调用者持有的实例交付、完整集合聚合 | 2 | 在Android实际声明一个点、安装两项贡献、聚合并普通调用；新增贡献不改Host实现列表；对应旧holder/实例缓存/通用dispatcher退出 |
| 4 / gl-luo.6 | **插件管理与分发接线**：PluginManager、声明目录、builtin/外部导入、content URI、安装/启停/更新/卸载、Repository发现/下载/信任、原子store、设置/选择持久化 | 3；复核旧gl-c84.1–.3已有成果 | 能管理真实插件，显示声明而不必构造实例；失败不破坏当前安装/选择；标准分发接管旧专有通用包模型，保留Host业务事务 |
| 5 / gl-luo.3 | **选择、冻结与运行生命周期**：caller/domain/provider binding、实际完整贡献集合、执行快照、工件/配置与实例引用保留、实际运行任务和外部资源终结 | 4 | 不同caller可选不同实现；运行中更新/卸载不改变旧执行；已有对象继续有效、后续选择正确，引用归属及实际工作终结满足Android V3/V4 |
| 6 / gl-luo.7 | **PluginContext基础服务**：身份/locale、plugin i18n、logger门面、files、storage、DataStore、生命周期与资源访问接线；Host文案仍Compose Resources | 5；复核旧gl-c84.4–.5已有成果 | 插件在新运行时中使用自己的文件/配置/日志/语言服务，owner及scope正确；不重复实现已有业务存储 |
| 7 / gl-c84.6 | **数据与Provider业务**：ResourceLibrary、ArtifactStore、原始bytes与contract/codec、导入/显式转换、Provider准备/保存、copy-on-edit、Exporter、settings/resource/storage migration | 6及原业务前置 | 外部数据能进入资源库，被Provider准备和保存，产生可查询/导出的产物；失败/取消/迁移不破坏既有revision与选择；不等待完整Container才实现纯数据业务 |
| 8 / gl-luo.5 | **Android通用Container**：现有App UID carrier接通execute(lambda)、捕获/原结果映射、冻结context/服务重绑定、异常/取消、执行资源owner | 7；资格比较可在1后提前，但不据此关闭本任务 | Android真实不同PID执行普通方法、挂起lambda、函数值/方法引用/第三方来源，无Operation root/DTO/Serializable；返回原R；缺口具名保留，不以拒绝算支持；工具细节只在本任务内决定 |
| 9 / gl-c84.7 | **其他插件能力与外部开发体验**：data-only、Extractor普通binding、Custom本地调用接线、toolchain执行、SDK/contract发布、独立外部作者工程 | 8 | 各已声明插件类型使用同一Android运行时；外部工程可独立构建安装调用；不强制新选Custom语言引擎、不扩具体算法研发 |
| 10 / gl-c84.8 | **完整Android worker服务**：App UID/Shizuku双域、decision、bounded log writer/导出接线、stop/death/close、PFD/workspace、构建发布；复用carrier | 9 | 两个执行域都贯通通用Container；身份、资源、日志、取消与进程死亡有实际Android证据；原gl-bvj/gl-f47失败门不改判据 |
| 11 / gl-luo.4→gl-c84.9 | **native与非UI整体收口**：JNI/JNA加载/双版本/晚加载、真实Diagnose+独立Provider全链、资源回收、旧层删除清单、非UI全部业务审计 | 10及原物理门 | 原V1–V7在Android及适用主机测试范围完成；无legacy fallback/假adapter；全部非UI要求有直接证据；基础native smoke在2/8提前做，不把可行性风险留到末尾 |
| 12 / gl-75t | **完整Android Host UI与产品验收**：插件管理、导入/更新/选择、执行页、资源/Provider选择、进度/decision/日志/结果/导出等已定业务界面，Material/Miuix双主题 | 11；保留原非UI完成后再做UI要求 | 用户可在Android App完成安装→配置/准备→执行→停止/结果/导出；回归重启/升级/失败场景。已有UI工作保全、按新合同适配；这一行完成才表示本路线图Android功能完成 |
| 13 / gl-thq | **Desktop actual最后补齐**：平台files/storage/资源访问、JVM工件加载与运行平台、Desktop Container/进程、native定位、UI平台接线与端到端 | 12及Android完整非UI审计/运行时收口 | 复用稳定公共模块和同一作者体验，验证Desktop实际行为；只替换平台实现，缺口定点回合同，不用Android证据冒称Desktop支持 |

**主线顺序。** SDK/Android产物→Android loader→组件/扩展调用→管理分发→冻结生命周期→Context服务→数据/Provider→通用Container→其他插件类型/外部SDK→双域worker→native/非UI收口→Android UI/完整产品→Desktop actual。默认按此顺序交付，避免把功能都放进一个“Host接入”大箱子。成熟工具选择和无依赖的技术资格可以提前并行，但共享SDK/Gradle单writer、任务完成仍须满足表中消费者依赖，不靠资格demo越过后续产品接入。

**工具不驱动计划。** 默认factory的有限IR适配已获批准，不能据此扩张为Container闭包方案已定；Container的反射/打包字节码/IR与codec仍属于第8步选型。对外目标仍是最简普通方法/lambda执行、自动映射、无Serializable。第1步先固定该合同，资格失败只回第8步及实际受影响接口；若无法满足第三方函数值等目标，显式报告缺口，不偷改成literal-only。

**任务归属和恢复。** gl-luo.1负责1；.2内部依序负责2/3；新增.6负责4、.7负责6；.3负责5；c84.6负责7；.5负责8；c84.7/.8负责9/10；luo.4与c84.9负责11；gl-75t负责12；gl-thq负责13。移除c84.6对Container .5的等待，改为.7；.5改等c84.6，c84.7改等.5，形成正向业务链。原已完成c84.1–.5保留历史状态，由第4/6步核其当前适用性，不直接重开为全量重做。最终审计仍等待luo与原门；父任务不成为业务子任务的全局阻塞。所有受影响实施保持deferred，原blocked物理门保持blocked。

**平台验收取代范围。** 本次明确调整此前§9“两平台同时”的排期：Android实现、release与设备门在第1–12步完成；JVM上的单元/标准兼容测试仍按适用范围运行，但Desktop actual与独立产品进程门在第13步。gl-luo关闭表示本轮Android标准运行时及产品接入完成，不表示Desktop已实现；两平台能力的最终覆盖由Desktop后继补齐。此排期不降低任何Android原物理/native门，也不把Desktop NOT_RUN改成PASS。规范与目标图同步该边界。

**变更和估算。** 每步交付后删除已被真实消费者替代的对应层，不先清空旧工作树；需求改变只重开受影响合同/样例/验收。第1–3步及Container早期资格给出实际耗时后估算余下周期，当前不虚构日期/百分比。近期首先交付的是Android上能加载、贡献、聚合、普通调用的插件系统；Desktop不是它的前置条件。

### 11. 授权与证据入口

设计批准沿革归Beads gl-l4k，实施与本次差异审查证据归gl-luo/gl-luo.1。本次按最新用户方向细化业务声明/显式发布与薄适配边界，原已批准实施继续；未裁定细节不自动扩大实现。独立critic只审本次实质差异，当前实现图不提前删除生成器。

一手依据：[IDEA扩展点](https://plugins.jetbrains.com/docs/intellij/plugin-extension-points.html)、[VSCode贡献声明](https://code.visualstudio.com/api/references/contribution-points)、[OSGi Whiteboard](https://docs.osgi.org/whitepaper/whiteboard-pattern/Listeners-Considered-Harmful-The-Whiteboard-Pattern-201904.pdf)、[DS](https://docs.osgi.org/specification/osgi.cmpn/8.1.0/service.component.html)、[ConfigAdmin](https://docs.osgi.org/specification/osgi.cmpn/8.1.0/service.cm.html)、[Feature](https://docs.osgi.org/specification/osgi.cmpn/8.0.0/service.feature.html)、[Repository](https://docs.osgi.org/specification/osgi.cmpn/8.0.0/service.repository.html)、[Connect](https://docs.osgi.org/specification/osgi.core/8.0.0/framework.connect.html)、[ComponentPropertyType](https://docs.osgi.org/javadoc/osgi.cmpn/8.0.0/org/osgi/service/component/annotations/ComponentPropertyType.html)、[bnd组件](https://bnd.bndtools.org/chapters/200-components.html)、[bnd基线](https://bnd.bndtools.org/chapters/180-baselining.html)、[Eclipse Feature Runtime实现](https://github.com/eclipse-osgi-technology/feature-launcher)、[Aries Subsystems](https://aries.apache.org/documentation/modules/subsystems.html)。版本来源为Maven Central各工件的maven-metadata.xml，不把主分支SNAPSHOT写成稳定发行。

本轮Container一手来源：[KSP边界](https://kotlinlang.org/docs/ksp-overview.html)、[编译器插件](https://kotlinlang.org/docs/custom-compiler-plugins.html)、[Android lambda限制](https://developer.android.com/studio/write/java8-support)、[Kryo](https://github.com/EsotericSoftware/kryo)、[Fory固定1.7.8 Android合同](https://github.com/apache/fory/blob/v1.7.8/docs/object-serialization/java/android.md)、[Fory Android测试](https://github.com/apache/fory/blob/v1.7.8/integration_tests/android_tests/README.md)。Container部分仍为规范/源码核验，未运行跨进程项目资格；普通标准DS资格的范围见§4和gl-luo.1。
