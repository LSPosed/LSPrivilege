## Context and scope

<a id="scope"></a>

本版为从零选择底层实现的架构设计（CDA GREENFIELD，以现有SDK合同为约束），不是兼容迁移。用户已选择Felix+DS+Android Connect方向；设计交付后已明确批准按本设计实施，并要求先暂停受影响上层任务。设计/审查/授权记录为Beads `gl-l4k`，实施主任务为 `gl-luo`，执行状态与依赖以Beads为准。本设计不改Shizuku原物理退出门，原证据继续归原任务。

§1/2/5的工具生成精确私有Require-Bundle例外及§9对应验收已完成独立审查，用户明确批准该修订并要求继续实施、调用者体验保持不变。作者提供的任意Require-Bundle仍禁止；具体合同抽取和Android承接仍须通过适用验收。原批准版本、本次修订与批准来源由关联Beads保留。

唯一共享合同：[SDK设计§1–8](../plugin-sdk-exact-design/design.md)、[Host runtime specs](../host-integration-exact-design/specs/host-runtime-loading/spec.md)。本文只规定如何承接，不复制完整API。若父设计更新了调用合同，本设计需定点复核，不按旧实验反推需求。

| 事实与约束 | 证据分类 | 设计影响 |
| --- | --- | --- |
| 调用者体验不变，不考虑迁移成本；设计交付后已批准实施 | USER-STATED | 保留SDK门面；删除旧机制而非双轨；先暂停受影响上层任务 |
| 普通/suspend本地调用；只有显式Container root有wire | VERIFIED：SDK§2/5及ScopedOperations/GeneratedOperationRoute | DS不替代Operation合同，不引入透明RPC |
| 原生Connect APK 24项观察，含native DT_NEEDED；JVM18项 | VERIFIED：26dafee8及tools/tests/osgi-qualification/README.md | 公开SPI接入可行；不是完整Host验收 |
| 产品minSdk31/targetSdk37；实验API/target35 | VERIFIED：当前androidApp/shared构建配置 | 产品配置必须重验，禁止把35结果外推37 |
| 真实KSP调用链、完整资源委派、产品JNI/JNA尚未验收 | UNKNOWN / REQUIRES-MEASUREMENT | 下文验证门，不能先删除生产实现 |
| 每domain/run独立framework的常驻/启动代价 | REQUIRES-MEASUREMENT | 记录启动与内存趋势；不虚构性能预算或以共享可变runtime掩盖 |

目标：把通用解析/wiring、JVM加载、服务注册与组件装配交给Felix/DS；Android后端仅执行平台加载。保留Host选择、准入、冻结、调用终结与物理运行职责。不实现完整OSGi发行平台、插件市场、热刷新、远程服务、不可信代码沙箱或新的控制协议。

## Decisions

<a id="capabilities"></a>

### 1. 支持的插件模型

| 能力 | 本设计决定 | 消费者及拒绝/限制 |
| --- | --- | --- |
| Kotlin/Java Operation，普通/suspend、重载、顶层/static/object/companion、实例/factory | 支持原SDK形态，生成桥接；作者不写OSGi API | 仅@Operation不隐式构造实例；原参数/返回/异常形态不变 |
| 普通EP SINGLE/MULTIPLE，Attack/UI profile/Provider/codec等 | 支持，DS管理声明的贡献实例，Host保留基数和选择政策 | SINGLE歧义activation失败；MULTIPLE按现行确定顺序，非service ranking |
| 同插件多个精确安装版本共存 | 支持，版本身份是精确安装身份；合同兼容看ID/shape | 不按OSGi最高版本自动选业务实现 |
| 插件间能力调用 | 通过公开合同与Operation/EP；支持现有声明依赖 | 不支持绕过SDK直接访问其他插件私有实现 |
| JAR/DEX/multidex、多个code roots、构建期AAR展开 | 支持原包能力；工具规范化为每runtime module一个有效代码视图 | 不把多code roots静默当成单文件；重复类在准入拒绝 |
| 平铺资源/i18n、PluginFiles、插件私有库 | 支持原manifest用途；ClassLoader资源遵循本文规则 | UI只共享Host实际提供包，不封禁整个androidx.* |
| native-search、JNI/System.loadLibrary/System.load、共享或私有/relocated JNA | 支持原SDK边界，见§6 | 不从原始指针自动生成wire；Host不绑定业务symbols |
| 新安装影响新activation，旧运行冻结 | 支持新建runtime，旧runtime保留至终结 | 不执行运行中的bundle update/refresh |
| OSGi package Import/Export、uses约束 | 内部生成并由Felix解析；exact选择约束见§2 | 外部作者不手写第二份OSGi依赖真相 |
| 工具生成的canonical合同Require-Bundle | 仅同包合同与实现需要split package时，生成精确版本、private visibility的合同依赖；不允许业务bundle reexport | 作者源码/原始JAR不得提供任意Require-Bundle；安装核对生成依赖和canonical owner，见§2 |
| 作者提供的Require-Bundle、Fragment-Host、DynamicImport、weaving、lazy activation、嵌套Bundle-ClassPath | 插件发行物首版不开放 | 构建/准入给出具体不支持项，不到运行期降级；构建期flatten不改变发布合同 |
| 第三方OSGi基础库 | 受控基础bundle白名单，与业务插件profile分开 | SCR自身optional/dynamic管理依赖必须固定预装或显式禁用；不能假设插件禁令等于SCR已满足 |
| arbitrary APK Activity/Service/Resources注入、跨进程透明Operation、热升级native、不可信sandbox | 不支持本轮扩展 | 原有Compose/UI与显式Container保持；不是删除已承诺能力 |

插件profile约束的是内部发行模型，不改变HOCON files[]未知usage保留、可选hash、完整ABI安装等原规则。原包依赖坐标和native-search继续有效；不要求作者改写为OSGi DSL。无法规范化的已支持能力不得以“新profile不支持”跳过，要修正生成/后端设计后再实施。

### 2. 唯一选择权威、打包与合同Class身份

Host保留global/domain enable与caller→exact contribution的权威。activation先按原规则消歧，得到精确安装/模块闭包；Felix resolver接收这组模块及生成的约束，完成package/uses一致性连接，不再另跑旧自研模块wiring算法。Host选择业务身份，不另实现OSGi版本范围求解。

每个代码module形成一个bundle；bundle identity与revision关联安装身份、module及平台产物身份，versionCode通过可逆生成映射形成内部版本，不推断语义兼容。位置使用不可变artifact身份，不覆盖已加载内容。HOCON+源码合同是唯一输入；MANIFEST.MF、DS XML、导入导出、class/resource ownership索引由打包/KSP生成，安装时验证与原manifest一致。不增加人工维护的第二份注册表。

同runtime中，每个公开合同包只有一个canonical提供者。合同ID/shape先核验，冲突在构造业务对象前失败；相同ID/shape的重复声明归并到冻结记录中的canonical contracts产物，调用者/provider引用canonical合同，不在实现DEX内重复定义。纯合同包使用Import-Package；若现有合同与实现/生成holder位于同一包，provider对canonical合同bundle使用工具生成的精确私有Require-Bundle，并且不再Import-Package同一混合包。canonical bundle仅export合同及其共享类型包，业务实现bundle不export私有实现包；普通外部consumer仍只import合同包。SDK与Host提供的Kotlin/coroutines/Compose/Log4j/JNA等实际共享包通过受控system exports映射到Host已有ClassLoader；不使用全局boot-delegation通配。插件自带且未共享的库保留模块私有身份。私有/relocated JNA与共享JNA不能混用对象类型。

canonical选择只决定类字节来源，不选择业务provider：优先显式合同owner，等价副本按稳定完整artifact身份排序固定；产物集合、owner及shape随snapshot保存。若两个合同的DTO引用需共享同一个外部类型，生成uses/import约束把该类型的canonical owner一并固定；无法形成一致类空间则activation失败。Host直接编译依赖的合同只能来自Host明确提供的合同工件并作为system export；禁止再装第二份同名合同类。

实际Diagnose及KSP生成器把接口、实现和holder放在同包；按OSGi包导入规则，Import-Package会遮蔽本地整个包，即使canonical缺少实现类也不能回退。因此纯Import-Package不能承接当前用法。选择标准Require-Bundle的split-package语义，保留源码和JVM/JNI类名；不自动重定位实现，不要求作者拆包，不写类级JVM解析器。该例外只改变内部连接方式，不开放跨插件私有访问。

Require-Bundle由规范化器从canonical owner生成，版本使用闭区间精确值，visibility为private；同名同版本仍以不可变artifact/revision身份校验，不能只比较字符串。canonical bundle不得再导出业务实现或形成required-bundle转发链；同一provider同一包只允许一个canonical owner。导入/required wires不能重叠争夺同一包；多canonical工件之间的DTO/shared类型引用仍由uses/import保持一致。合同抽取须覆盖实际字节码引用、签名、默认实现及编译器生成辅助类，不能只复制interface.class。若抽取导致原有包私有访问失效、共享类型闭包混入版本私有业务实现或无法保持现有行为，不能靠拒绝已支持源码形态关闭V1；停止受影响拆分并回本设计解决。

Host exact依赖不能被resolver改选：生成import/require的provider约束，并用公开ResolverHookFactory按requirer revision的冻结owner允许集过滤package和bundle两类候选；对最终BundleWiring复核两类wire的所有provider身份。hook只过滤候选，不写解析器。不同caller选择不同服务实现但共享同一合同，不要求同一ClassLoader随调用切换私有依赖。一个module需要两份同包私有库时必须构建期relocate或拆为独立module，不能按调用现场改变类身份。

### 3. runtime owner与冻结

每个Host isolation domain拥有独立Felix framework、DS、上下文与贡献实例；同域多个caller可以共享按原身份规则确定的贡献实例。每个Container physical run在目标进程创建独立framework，并从冻结snapshot装配本地闭包；JVM使用Felix原生loader，Android使用Connect。管理环境不是所有域共用的可变全局容器。

准备顺序：校验声明/平台工件 → 冻结exact选择与canonical owner → 获得安装/资源lease → 创建framework并装入基础bundles → resolve并核对wires → 发布Host scoped context → 实例化必要DS工厂组件 → 验证全部必需绑定 → 对外发布Ready。任何一步失败不发布半成品；按已建立的owner反序收尾，保留首因与cleanup事实。

snapshot记录root、完整exact binding闭包、canonical合同/平台产物身份、原定义的配置快照及引用sidecar。运行开始只消费已激活选择，不重新按ranking搜索。管理侧禁用/卸载只影响新activation；有lease的产物不得物理删除，旧runtime继续执行。跨进程用已有Container/PFD/workspace机制复制或交付这些精确工件，worker不得回读实时全局Registry改变选择。

OPEN → CLOSING → CLOSED为Host接纳状态。关闭先禁止新外部调用，已有调用及其后续嵌套调用持有同一运行许可直至返回；取消按原协程/Container cooperative stop传播，finally释放许可。等待既有调用/后台工作按原owner退出后，执行贡献已有释放约定、dispose DS组件、stop framework并确认停止，最后释放classpath/native/workspace及安装lease。不是所有Operation都强制AutoCloseable，不给普通EP增加新close接口。插件后台任务必须归属于声明的生命周期，未退出时不得把runtime标为已完整回收。没有证据的native卸载不计成功；原进程死亡/退出协议仍由RunHost负责，不新建watchdog或默认强杀。

```mermaid
stateDiagram-v2
  [*] --> OPEN: 装配成功后发布Ready
  OPEN --> CLOSING: 停止接纳新外部调用
  CLOSING --> CLOSING: 既有调用/工作未终结，保留owner和lease
  CLOSING --> CLOSED: 业务排空、组件释放、framework停止及适用lease释放
  CLOSED --> [*]
```

### 4. DS桥接与真实调用链

DS拥有生成的贡献holder组件，Host持有ComponentInstance句柄及exact绑定索引，不再维护第二套业务对象构造/缓存容器。组件factory的键为(runtime/domain, exact contribution)，同键的并发首次激活必须单一发布；撤销半成品不留下可调用句柄。不同caller相同contract可指向不同holder；provider内部resolve时使用provider自己的exact caller身份，不能继承根caller。

KSP为现有GeneratedOperationContribution/EP factory生成内部DS holder：绑定精确Host construction-context service（target由Host生成、转义），activate调用原生成工厂/允许的PluginContext构造；object/static/companion用原生成语义取得目标。holder只在构造完成后发布有效target。插件作者不新增无参构造器、不手写LDAP/DS XML、不强制用DS注解。构造期间允许取得按冻结binding创建的typed proxy，也允许调用已就绪目标；调用未就绪目标或出现A→B→A循环构造时，报告带exact contribution路径的activation失败，不无限等待、不提前暴露target。生命周期释放沿用原contribution约定；生成holder的deactivate把异常写入Host本次关闭的收集器，不能因DS仅记录日志而丢失cleanup失败，也不能把它改写为业务Outcome。

普通调用链：

```mermaid
sequenceDiagram
  participant C as 原调用者
  participant O as ScopedOperations/生成proxy
  participant H as Host exact route和运行许可
  participant D as DS贡献holder
  participant P as 生成localDispatcher/实现
  C->>O: resolve<T>() / 原签名方法
  O->>H: caller + contract + domain
  H->>H: requireOpen或沿用既有调用许可
  H->>D: 已冻结exact句柄
  D-->>H: 本地typed target
  H->>P: invokeBlocking或suspend invoke
  P-->>C: 原返回值/异常/取消
```

无JSON/OperationValue往返，无隐式Container或NESTED_OPERATION。普通函数不改成suspend，suspend不以runBlocking包装，不新增调度线程；生成dispatcher继续保留方法形态。holder与dispatcher必须由同一runtime的合同Class空间装配，反射仅限基础装配，不替代生成调用路径。

真实Container链保持：Host Ready exact Attack → AttackSession.execute(bound Container) → Container.execute(root,Q) → 冻结root sidecar与产物 → 目标worker启动Felix/DS闭包 → worker本地生成proxy/dispatcher调用root及provider → Outcome或RunInfrastructureFailure。普通调用不创建物理run；forwarding implementation仍由声明者显式提供。Outcome、RunInfrastructureFailure、onResult、取消行为以父合同为准。

### 5. Android Connect后端的完整职责边界

使用公开ConnectContent/ModuleConnector/BundleWiring/ResolverHook与Android公开ClassLoader API，不引用Felix impl类或patch。ConnectContent按revision持有可重开的只读工件，open/close平衡；loader绑定已resolve的不可变revision/wires，不按当前Bundle重新查可变wiring。首版不允许update/refresh，版本切换新建framework；重复refresh请求在Host内部管理入口拒绝。

生产loader不能直接沿用实验的“parent CNFE后Dex自动本地fallback”：实现明确顺序——已加载类；声明的共享系统包；已绑定import包仅向exact provider委派（缺类直接失败）；已绑定required canonical bundle实际export包中的合同类；本module ownership范围的DEX查找；否则CNFE。required分支仅在没有同包import时使用，canonical不存在该类时才继续本地查找；链接/校验失败不得伪装成类不存在后回退。此标准split-package分支不放宽import缺类即失败的规则；不能按任意邻接bundle扫描择首个成功者。canonical ownership索引与resolved bundle wire共同确定该分支，不另建依赖求解器。包内部导入/导出替代、uses约束与重复定义在准入和Felix解析时处理，未通过不启动DS。类加载并发/循环不得持有跨loader全局锁；用Android支持的加载同步规则并通过互相引用与并发测试验证。

资源规则区分：PluginFiles按manifest精确访问自身产物；Bundle entry使用ConnectContent自身entry；ClassLoader.getResource(s)对包内资源按共享/import/required canonical/local包可见性委派，无包前缀的资源仅本module（除显式Host共享资源入口），required canonical仅暴露其export包，getResource取首个可见条目，getResources按canonical再本地顺序枚举并按实际资源身份去重；有import的包仍不本地回退。枚举顺序稳定且去重。META-INF/services如有消费，按同一可见性生成索引，不全局扫描。多code roots/multidex由打包器保留索引并规范化，DEX只读在写入前设定；entry路径规范化且不得越过产物根。安装后的模块不能通过内容变化替换revision。

标准JVM不复制Android实现，使用原生Felix；两端共用profile准入和exact身份/wiring验收。OSGi capability只声明实际平台能力，不能伪造JavaSE兼容来过resolver。受控SCR等基础bundle的Android EE转换与平台包exports由构建工具生成并逐版本验证。

### 6. native与JNA路径

安装保留原manifest声明的所有ABI；runtime按当前target选择native-search目录及依赖module可见的精确native集合。同一module的native搜索视图内basename冲突且无法唯一归属时activation拒绝，不按安装/遍历顺序选择。每个framework/module/revision使用独立不可变目录，包含所需DT_NEEDED closure；系统库走平台系统路径。Host不根据symbols猜业务依赖，不在APP进程提前加载只属于worker的DSO。

System.loadLibrary通过所属loader的findLibrary/native路径；PluginFiles/Storage materialize提供本runtime精确路径供System.load/FFI使用，不用可被升级覆盖的全局临时目录。共享JNA/jnidispatch由Host runtime提供固定owner；插件自带JNA需符合原共享/私有包约束。JNA加载同名业务库的全局缓存/namespace行为不能用JNI实验证明，必须单独验证。私有/relocated JNA是需独立验证的实现选择，不是已验证的通用补救；独立physical run仅指原本就存在的显式Container或作者声明的forwarding边界，Host不得为修复隔离而透明改路由。若既定支持范围在平台/JNA验证中不能成立，该能力保持未通过并按§8回到设计，不能静默复用错误handle或以拒绝加载代替多版本支持。

native搜索、提取、内容身份、只读、ABI/页尺寸、依赖闭包和lease属于自研平台后端。OSGi Bundle-NativeCode不直接用于业务插件解包，避免框架生成可写DEX/native缓存；从原native-search生成我们的runtime布局。native文件不得在业务调用/本地句柄仍可能访问时删除；System.load没有确定卸载承诺，进程内runtime停止只代表组件停止，native资源最终释放以插件约定或物理进程终结证据为准。

### 7. 删除、保留与新增映射

以下是实现获准并通过相关验证后的目标，不是本批删除清单。路径均以仓库根为基准。

| 现有层/路径 | 目标动作与承接者 | 删除前必要证据 |
| --- | --- | --- |
| shared/src/jvmMain/kotlin/org/lsposed/lsprivilege/plugin/host/JvmModuleClassLoaderFactory.kt | 删除自研JVM加载实现；Felix原生loader | V2/V3 JVM |
| shared/src/androidMain/kotlin/org/lsposed/lsprivilege/plugin/host/AndroidModuleClassLoaderFactory.kt | 替换为Connect后端，删除旧邻接扫描与旧加载器工厂接口的无消费者部分 | V2/V5/V6 Android |
| shared/src/jvmSharedMain/kotlin/org/lsposed/lsprivilege/plugin/host/PluginModuleRuntime.kt | 删除通用loader图/手写wiring；保留/迁出产物owner与准入；Felix resolver唯一连接权威 | V1/V2/V4 |
| shared/src/jvmSharedMain/kotlin/org/lsposed/lsprivilege/plugin/host/ExtensionAreaImpl.kt | 删除通用构造缓存与反射装配；DS holder承接；保留EP声明/基数/顺序/失败政策 | V3/V4及实际Provider/codec |
| 同目录OperationRuntimeAdmission.kt、OperationRegistryImpl.kt | 保留合同/shape/owner准入与typed dispatch；移除重复实例容器与构造所有权 | V3/V4 |
| 同目录ScopedOperations.kt、OperationBindingPlan.kt | 保留调用者门面、exact选择与生成route；后端绑定改为DS句柄 | V3，包括nested caller |
| 同目录PluginRuntimeSet.kt、PluginRunRuntime.kt、PluginRuntimeContext.kt | 缩为业务runtime owner、snapshot/context/lease与framework生命周期；不删业务资源服务 | V4/V5 |
| plugin-devel/operation-ksp | 保留proxy/localDispatcher/shape；新增内部holder生成；仅显式root生成bootstrap metadata | V1/V3 |
| plugin-devel/package-gradle-plugin | 生成bundle/DS/ownership/platform元数据与只读工件；HOCON单一输入 | V1/V2 |
| Container/PhysicalRunCarrier/RunHost及资源/数据迁移/安装模块 | 保留；只替换worker内runtime装配 | V5及原物理门 |
| 新增Android Connect adapter、runtime framework owner、DS generated holder桥接 | 必须自研；不新增公共ServiceContainer或插件可见OSGi API | 所有适用门 |

完整文件路径可由上述明确source set + plugin/host定位；实现前按实际消费者拆分，不以无搜索命中代替职责验收。现有重复transport/OperationValue的退役按父设计既有决定执行，不把它算作采用OSGi新增收益。

### 8. 取舍与推翻条件

选当前Felix+DS而非旧KF以避开旧API/SCR锁定；直接Connect而非增加Atomos层。Koin仍为可回到的设计备选，但不在产品实现中保留双轨。若为满足现有调用合同必须依赖Felix私有类，或Android后端无法在受限profile下正确保持类身份/native/生命周期，则停止相应实施批，回本设计调整，不绕过验收或静默减少已支持插件能力。

运行时间/内存/线程/文件句柄在真实domain与worker创建/销毁中测量，记录与当前实现同输入基线及增长趋势。产品无既定数值SLO时不伪造预算；性能数据若改变framework粒度须作为实质设计差异重审，不能未经设计共享跨域业务实例。

## Verification and authorization

<a id="verification"></a>

### 9. 验证矩阵与真实消费者

| 门 | 操作与消费者 | 成功判据及反例 | 环境/证明范围 |
| --- | --- | --- | --- |
| V1 生成与准入 | 使用现有plugin-devel API/KSP/package插件构建真实Diagnose及外部插件；涵盖全部原支持方法形态 | 调用者源码无改动，生成代码编译；OSGi描述同源；重复合同/不同shape/重复类/禁止headers在构造器前失败；工具生成require与canonical identity一致，作者require仍拒绝；同包接口/DTO/默认实现及辅助类抽取不改变实际可访问性；unknown usage和可选hash保持 | JVM构建+最终Android发行物检查，禁止手写Java consumer替代KSP |
| V2 类与资源连接 | 同名且业务内容不同的实现v1/v2、同包共享合同+DTO+生成holder、私有库/资源、多个code roots/multidex；consumer导入包缺目标类但本地故意重复 | exact package/bundle wires；合同Class唯一且实现Class分离；consumer不能加载私有实现；required canonical缺少实现类时provider可加载自身实现，import缺类仍不能fallback本地；同名候选/错误版本/错误artifact不能替换冻结owner；getResource(s)与PluginFiles各自语义正确；并发/循环解析无死锁；platform exports无全包泄漏 | JVM原生Felix与Android Connect同一合同；API31及当前target/runtime37为最低/当前边界，API35仅既有实验 |
| V3 真实Operation | 现有ScopedOperations → KSP生成proxy → exact DS holder → GeneratedOperationLocalDispatcher → Diagnose/root与Provider/Tool实现 | 普通/suspend、重载、static/object/companion/factory都保持签名；DTO/原生引用本地不编码；A/B调用者不同provider，provider再调用依赖使用其自身caller；未选多候选activation失败，不选ranking最高者 | JVM回归+Android真实SDK插件；记录完整调用链和构造计数，不能只测ServiceReference |
| V4 生命周期/冻结 | 两域、同域并发首激活、构造失败与循环构造、活跃调用中关闭、嵌套调用、cancel、deactivate失败、管理禁用/卸载后旧运行继续 | 每键唯一实例；无半成品Ready；新调用拒绝、既有链可收尾；close/dispose顺序正确，业务Outcome不被cleanup覆盖；旧版本晚加载资源/native仍成功且源产物lease保持；最终lease/句柄释放 | JVM与Android；断言资源事件顺序，不以framework STOPPED代表所有业务/native已退出 |
| V5 Container产品纵切 | 真实bundled Diagnose+独立Provider构造Q/ResourceRef → Host Run → APP_UID/SHIZUKU_SHELL worker → worker本地root/provider → session结果/UI观察 | 显式root只创建预期physical run；普通resolve不嵌套run；实际PID/UID、安装身份、wires、snapshot引用与结果一致；bootstrap/ref/death失败仅RunInfrastructureFailure，onResult不接假Outcome；取消/PFD/workspace/进程退出遵守原门 | AVD资格+适用真机；Shizuku gl-bvj原PID-absence失败不得用OSGi成功覆盖；本设计不运行攻击payload |
| V6 产品native | Diagnose真实JNI/JNA路径+安全kernel-snitch只读能力（仅其现有授权/设备条件）；合成同名双层DSO用于特定反例 | 同版本跨runtime、异版本同SONAME/DT_NEEDED、私有和共享JNA、System.load绝对路径各有正确结果；/proc maps路径/UID归属正确；缺库/错ABI报原加载异常而非fallback；旧运行lease保持；native logger仍走原桥接 | Android实际支持ABI/31与当前37、4KiB/16KiB适用组合；真机必需；无自然产品JNI/JNA用法的能力由外部SDKfixture验证，明确不等于产品覆盖 |
| V7 回收与诊断 | 连续创建/关闭domain与physical run，注入DS/loader/native提取失败 | 首因+cleanup事实可定位到exact身份；没有新增不可归属线程/FD/lease增长；记录RSS/加载时延趋势；无法回收不得标完整退出 | JVM/AVD/真机分列，记录设备与产物身份；性能门槛按已有要求或后续实测裁定 |

同包Require-Bundle候选资格用例位于ManagedOperationGenerationTest：真实KSP产物拆出canonical接口，验证纯import遮蔽实现的反例、精确private require、外部consumer私有类不可见、DS调用/清理和两版实现Class分离。该用例两版使用相同业务字节码，且只有接口抽取，不证明完整DTO闭包、不同内容多版本、Host冻结或Android后端；这些仍由上表V1–V4验收。标准语义依据为[OSGi Core 8 §3.9/§3.13](https://docs.osgi.org/specification/osgi.core/8.0.0/framework.module.html)。

新增V1–V7为实施验收判据；实际执行结果归实施Beads，不以设计正文宣称通过。既有24项实验只支撑SPI/native基本可行性，不关闭任一完整产品门。设备资源不足或Shizuku上游条件缺失时如实NOT_RUN/BLOCKED，不能降低目标宣称全平台通过。Desktop完整产品仍远期；标准JVM的框架/合同验证不宣称Desktop UI/Container支持。

### 10. 实施顺序与删除条件

实施已获准，以可验收结果分批：先同源bundle/DS生成和profile准入（V1）；再Felix/Android后端类资源连接（V2）；接真实Operation/EP与DS holder（V3/V4）；最后接Container及产品native并完成原设备门（V5/V6/V7）。这是依赖顺序；当前执行任务清单、暂停与恢复条件只在Beads维护。

最终切换不保留长期legacy runtime或fallback。为形成可审查差异，可先在测试/专用装配入口完成验证；删除生产旧层必须同批接上对应最终消费者并过上表适用门，失败不能靠旧runtime悄悄继续运行。迁移成本不参与选型，但源码/数据/他人工作树保全仍是执行约束。

### 11. 授权与证据入口

用户已在设计交付后明确授权实施。作者自检、独立审查结果、授权原话和验证命令写关联Beads；设计审查与本地提交不代表产品PASS。目标图仅链接本文，不形成第二份可编辑合同。
