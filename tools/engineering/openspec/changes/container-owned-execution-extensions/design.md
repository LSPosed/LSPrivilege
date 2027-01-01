## Context and scope

本设计采用 CDA EVOLUTION，按用户本轮讨论重新整理；原目录名只作稳定入口，不代表 Container 仍拥有环境插件扩展点。主任务 `gl-f3x`，原 A–D 任务原位修订，不新建另一套计划。用户授权本轮正式设计，不授权实现。此前未讨论即形成的草稿及其审查结论不适用于本次实质差异。

### 1. 已定边界与证据

用户已明确：

- 执行环境保持内建模块化，由 Container 统一查询、选择和管理；App/Shizuku 不是 Container 本身，不发布环境 EP。
- Attack 的环境由 Host 交给用户显式选择；其他工具可以为自己的执行自行选择，不改变 Attack 的用户选择。
- Payload/Finish 类型由独立插件提供，插件拥有配置解释及产物生成；公共层只负责组合和统一业务执行语义。
- 后端可支持多个产物合同，生成器按后端声明匹配。运行开始前完整生成，交后端执行；运行中不编译、不回调生成器。
- 同一份执行内容（可为 C++）根据下一层声明的目标，在准备阶段自动选择用户态或内核态适配并编译。合同保持最小，不构造通用运行时协议。
- su/Sui 依赖已有 root，不是本项目取得 root 前的环境候选；设备策略委托不因权限更多而加入。Shizuku 兼容服务优先复用同一接入，兼容性与实际执行条件分开验证。

当前只读基线：HEAD `0694b678` 加工作树，存在其他活动任务改动。`plugin-devel/api/.../AttackContracts.kt` 仍为 `Container.execute(block: suspend () -> R): R`；`PluginRuntimeContracts.kt` 的 ExtensionArea/Exact identity 机制复用。`plugin/host/PluginRunSnapshot.kt` 当前 generic Container 尚返回 unavailable，不冒称物理通路已完成。

已核对的旧耦合：`AndroidPrivilegeAdapter`/`PrivilegeState`/首页固定 APP/SHIZUKU；`ProductRootScriptPlanMapper`、`PreviewRootScriptPublisher`、`RootScriptExecutionPlan/Renderer` 固定业务类型。它们是替换范围，不是新合同来源。

上层共享约束：[现行插件/Container](../felix-connect-plugin-runtime/design.md)、[Payload/Finish 业务语义](../runtime-foundations/design.md)、[现有 toolchain 归属](../complete-plugin-host-non-ui/design.md)。Operation API 暂不改变，底层仍由其原任务维护；普通 Operation 不自动跨进程，Container execute(lambda) 不改成 rootRef/Q。

本次有意改变 runtime-foundations 的“所有产物只能组合成一份 shell 脚本”限制：它只适用于匹配到脚本合同的执行批次，不再作为所有后端的总合同。required、alwaysRun、severity、成功事实及 cleanup 不覆盖业务结果继续有效；具体脚本 GLR1 不强制成为机器码 ABI。

## Decisions

### 2. 所有权

|owner|职责|边界|
|---|---|---|
|Container 内建环境模块|查询可用环境、选择、绑定、本次执行连接/资源管理|不解释 Payload/Finish，不直接执行其产物|
|内建 Android Shizuku adapter|SDK、Provider/必要启动接入、授权与 binder/session 生命周期|不做插件动态 Provider 方案；不新增 su/Sui 前置|
|Payload/Finish 公共模块|分别定义类型 EP、持有条目外层策略、匹配目标、准备/组合和结果规则|不按业务类型分支、不认识 LLVM 编译细节|
|类型插件|版本化配置解释、校验、共享执行内容、按匹配目标生成完整产物、类型专属完成判据|不更改其他条目顺序/策略，不在运行中编译|
|共享执行合同模块|格式、目标规格、入口与完成方式的最小约定及对应编译适配|不定义独立运行时、反射协议或通用符号服务|
|LLVM 工具链插件|接收明确编译输入/目标并产出工件或诊断|不认识 Payload/Finish 的策略和执行结果|
|后端插件|声明支持的合同/目标，验证并消费产物，在实际执行位置装载/调用并报告事实|不解释类型私有配置、不补编译、不静默换产物|
|Host UI/应用组合根|用户配置与选择入口、准备状态和结果展示|不持第二份权限或生成权威|

公共编排规则只有一份。后端内部资源回收仍是后端职责，用户 Finish 不能替代必须执行的后端 cleanup。

### 3. 内建环境选择

保留现有 public execute(lambda) 签名。Container 模块提供具名的环境枚举、状态观察和选择/绑定入口；实际载体可以是 Container 工厂/管理入口，不能要求调用者手动操作 Shizuku。无需为增加选择能力改 Operation API、扩张 PluginContext 或引入公开环境 EP。

环境描述区分选中值、可用性、授权和实际执行事实。Attack 使用 Host 用户选择构造绑定 Container；工具通过同一模块显式选择自己使用的环境。工具选择只影响自身执行，应用持久化仅保存用户的 Attack 选择，不建立全局可变“当前环境”供所有 Container 共用。

每次执行开始前复核条件，开始后冻结环境；授权丢失/连接死亡明确失败，不悄悄降级 App、不自动重放。查询状态不自动请求授权。共享 binder 的应用寿命和每次 session 的寿命分开；释放已取得的资源，部分启动失败也要终结。用户选择可沿用现有 APP/SHIZUKU 持久化值，不迁移成插件 exact ref。

环境是否适用看真实执行线程及后端要求，不能以 UID、SDK 品牌或“已授权”替代 seccomp 等条件。此处不新增环境探测框架或 seccomp 修改功能。实际双域执行仍依赖原 `gl-luo.5`/`gl-c84.8` 证据。

### 4. 类型扩展点与配置

只新增两个普通 MULTIPLE EP：`lsprivilege.payload.type` 和 `lsprivilege.finish.type`，分别由 Payload、Finish 公共模块定义和消费，沿现有 Contribution/ExtensionArea 机制。一个条目选定一个 exact 类型贡献；同一类型可针对多个执行合同生成。Host 内部沿声明关联 exact ref 和实例，不改 ExtensionArea 的 List<T> API，不按类名/排名猜选。

每个条目包括公共外层和插件私有配置：

- 公共外层：itemId、类型 exact ref、顺序/启用，以及 Payload.required 或 Finish.alwaysRun/severity。
- 私有部分：配置 contract/version、完整配置值、资源引用，由类型插件解释和迁移。

保存仍复用现有 Resource/typed data 持久化机制。未知或缺失类型保留原始配置并显示不可用，禁止静默删除或换版本。配置 UI 接入既有插件 UI 机制；Host 不重新硬编码各类型字段。内建旧类型成为真实 bundled 类型贡献，测试类型只进入 bundled-plugins/diagnose，不新增 examples。

生成器语义入口为“检查配置/目标是否支持”和“根据冻结配置、输入及选中目标生成完整产物”。不在此固定不必要的接口层级。检查不执行业务动作；生成可启动编译工具进程，但不能执行生成出来的 Payload/Finish，也不为后端获取权限。

### 5. 最小执行合同及匹配

共享合同定义于独立 API package/module（首批可在 plugin-devel/api 内分包），由生产端和消费端共同引用。后端专有合同可由其作者提供独立合同工件，不要求所有合同进入核心。公共层只认识合同身份和基本交付结构，不依赖具体后端实现。

一个合同只规定三类必要信息：

1. **身份与格式**：稳定合同标识/兼容版本、产物形式及必要的内容结构。
2. **目标规格**：架构、用户态/内核态执行位置，以及该合同确实需要的 ABI/构建条件。
3. **交付与完成**：入口、必要输入约定、何时返回/退出或如何确认完成；使用期间由后端持有产物，终结后公共产物 owner 才释放。

不先建立通用 RPC、运行时链接协议、任意地址修补服务或完整 JIT。后端支持多个合同，并为每个可用目标给出运行前确定的 TargetSpec；生成器给出可支持的合同及显式偏好顺序。公共层求兼容交集、检查本条配置和后端限制，按生成器明确偏好确定一个目标；偏好仍有歧义则准备失败，禁止靠发现顺序选择。破坏语义的版本不因数字更大而兼容。

本次选定 contract/TargetSpec、配置/源内容及生成器/工具身份和产物 digest 随准备结果固定。切换后端或影响目标的配置变化使准备结果失效，运行前重新生成。后端执行前仅核验，不能临场选择另一合同、补生成或自动重试副作用。

“下一层动态识别”就是准备阶段读取后端声明并选择匹配目标，不按名字猜内核态，不在产物执行时重新识别环境。

### 6. 同一份内容，按用户态/内核态目标编译

类型插件持有一份业务执行内容及一份配置解释；公共层不要求插件作者分别维护两份业务算法。该内容可为 C++，也可为其它已支持的源输入。选中合同决定目标适配和编译输入，再调用 LLVM 工具链插件，输出本次唯一匹配的完整产物。

这里将用户所称“用户态或内核态 syscall ABI”精确表述为：**共享内容依据后端声明，选择用户态 syscall 约定或内核态执行/调用约定**。内核态不等于换一个 syscall 指令或 LLVM triple；不能承诺任意依赖 libc/C++ runtime 的代码只改参数即可在内核执行。

最小实现是同一源内容配合合同所属的编译期目标适配（必要的头文件/实现/构建条件）。共同内容只使用这份合同允许的操作；用户态实现映射到该目标支持的调用，内核态实现满足后端声明的内核执行约定。适配属于合同实现，LLVM 只编译，不猜测业务或内核语义。不引入通用 syscall 翻译器；遇到没有等价实现的操作在准备期明确拒绝，不偷偷删减动作。

C++ 可用于不依赖宿主 runtime 的共享内容，但其可用语言/runtime 子集由真实目标合同限制。内核目标所需构建信息、入口和依赖必须在准备时已知；若需要运行中才能获取的信息才能生成，则该后端/类型组合本批不支持，而不是回调编译。按合同装载完整产物属于执行，修改/补编译内容不属于执行。

LLVM 接入复用现有 toolchain/exact binding 与 provenance 方向，见 complete-plugin-host-non-ui 的 toolchain 段。当前未找到已落地的 LLVM 专有公共 API；`llvm-runtime-toolchain` 目录暂无可读设计正文，不将其当已批准/实现前置。执行者在 C 批接入前核对实际工具插件接口：编译输入、目标和依赖、输出、错误/取消、工具身份；缺失时作为具名依赖报告，不在 Host 临时调用 PATH 中的 clang 顶替。

外部可行性依据：[Clang cross compilation](https://clang.llvm.org/docs/CrossCompilation.html)说明 target 之外仍需匹配工具/头文件/库；[Linux 编程语言约束](https://docs.kernel.org/process/programming-language.html)不提供任意 C++ 用户程序可直接入内核的保证。源码与合同适配的双目标编译/真实执行仍须验证，不因 LLVM 支持架构就标支持。

### 7. 准备、组合与后端执行

固定流程：选择后端/环境 → 冻结条目配置和目标事实 → 匹配合同 → 类型插件生成完整产物 → 公共层检查并发布准备包 → 后端运行 → 后端在自己的执行条件成立时执行包 → 汇报逐项事实与业务结果 → 终结资源。

准备包包含有序条目及其策略、合同/目标身份、不可变产物引用和所需输入。后端可声明自己能够组合消费的目标集合；如果多个条目不能在该后端的一次执行中组合，准备阶段拒绝，不能直到运行中才发现无法衔接。

公共层定义并提供唯一的组合规则：Payload 在前、Finish 在后；required 失败终止后续依赖 Payload；Finish 按 alwaysRun 和 severity 处理。后端负责在其执行位置落实公共编排，不为每个业务类型重写政策。脚本合同可复用一个 writer 合成完整脚本；机器码合同需要在准备阶段将同一公共规则的目标实现组合为可执行包，或由后端按公共规则调用完整条目。两种承载都必须通过相同业务场景，不能用脚本解释器代替内核目标支持。

后端能力声明须表明可以履行哪些组合/完成约定；不支持正常返回的终结效果应由合同显式表达，并在准备期校验其位置、结果交付要求。reboot 类既有末项/alwaysRun/handoff 语义保留，不要求所有合同都有 reboot 能力。

后端报告的“接收、装载、开始”不等于类型成功。类型完成检查随产物生成；后端依据合同收集事实，公共层应用业务判据。脚本 GLR1 可保留为其编码，非脚本合同映射到同一业务结果，不强制文本文件协议。ACK 缺失/worker 死亡/执行条件未达分别保留 Unknown/未完成/NotRun，日志和 cleanup 不补造成功。

运行期间不能再次访问生成器、LLVM 或 live 配置。所有 required Finish 的代码与输入也在运行前固定。后端失去执行能力时 alwaysRun 不意味着跨死亡保证，明确报告未完成；后端 cleanup 仍独立负责自身资源。不会把产物交回 Container 自动另开权限环境执行。

预览复用同一准备入口，但不启动后端；脚本显示文本，机器码显示产物信息/编译诊断，不伪装为脚本文本。缺目标或输入时返回准备诊断，不虚构平台参数。编译通过不等于真机执行通过。

### 8. 替换范围与退役条件

路径前缀为 shared 对应 source set 下 org/lsposed/lsprivilege；执行者仅定点核对现行 caller 漂移。

|现有位置|处理/承接|退役条件|
|---|---|---|
|AndroidPrivilegeAdapter；PrivilegeState/Port/UseCases；RunAdmissionPolicy|收敛到 Container 内建环境模块和 Android adapter；保留必要环境 ID|UI/工具均经统一入口，旧独立权限权威和静默显示 App 的路径退出|
|AppSelection/DataStoreAppSelectionRepository|保留用户 Attack 环境选择，不改为插件 ref|工具选择不写该值；配置恢复/授权失效展示一致|
|AppContainer/HomeViewModel/HomeScreen/PrivilegeDialog|调用 Container 管理入口；双主题一致|UI 不直接管理 Shizuku 连接；原两域行为覆盖保持|
|domain/payload、domain/finish 及各 DataStore repository/UI|公共外层保留，类型配置/编辑/解释迁入贡献|旧配置一次迁移为类型 ref/version/value；未知配置不丢；无双写|
|ProductRootScriptPlanMapper、PreviewRootScriptPublisher|由目标匹配/产物准备替代业务分支；preview 保留工作区职责|实际运行和预览唯一准备入口，无旧 mapper fallback|
|RootScriptExecutionPlan/Renderer|脚本合同专属实现；业务 kind 分支迁入类型插件|添加类型不用改核心 enum；不能删除未迁移的业务能力|
|RootScriptArtifactPublisher、Result/Codec|复用产物身份和脚本结果承载；公共结果语义可由非脚本合同映射|GLR1 不作为所有产物强制 ABI；原结果覆盖迁移后才删旧实现|
|plugin-devel/api|Payload/Finish 类型合同与小型共享产物合同；环境选择接口归 Container 模块|Operation/ExtensionArea/execute 签名不受影响|
|bundled-plugins 的实际类型/工具插件；后端实现|生成与消费接线；LLVM 走已声明插件依赖|真实安装/绑定链验收，不用 examples 或 PATH 工具旁路|
|物理 carrier、RunHost、日志/PFD/workspace|沿原 owner 复用|不因改名清除仍有消费者的设施，不重写正在调整的 Operation 底层|

旧用户配置迁移由固定的旧格式 reader 转交对应类型配置，不在运行时保留两条读取路径。单个类型禁用或缺失保留用户数据并阻断本次准备，不自动跳过必需项。现有类型只在匹配目标下提供支持，不要求脚本类型自动变成内核机器码；共享 C++ 类型的双目标支持则必须使用同一份业务源内容证明，不能交两份无关联实现。

### 9. 原任务修订与依赖

实时状态/审批/证据在 Beads；所有执行批次保持 deferred，本轮只整理设计。表为稳定交付边界，不是第二进度表。

|原任务|新交付|前置与界限|
|---|---|---|
|gl-f3x.1 / A|类型 EP、最小产物合同、共享内容的目标适配、配置数据边界|用户认可本版；协调 SDK writer；只定义真实首批目标，禁止另造通用运行时|
|gl-f3x.2 / B|Container 内建 App/Shizuku 模块化、Attack/工具独立选择|不依赖 A 的产物 API；复用 gl-luo.5/gl-c84.8 的适用物理能力；不实现环境插件|
|gl-f3x.3 / C|类型贡献、LLVM 依赖接线、同源目标编译、公共组合与后端消费|A、既有资源/产物服务 gl-c84.6；LLVM 实际合同与工具可用是编译路径的明确前置；真机纵切需 B 的执行能力|
|gl-f3x.4 / D|产品入口/预览、旧配置迁移及旧入口退役|B、C 和原 UI 阶段准入；不能以 C 的编译证据关闭真实执行与迁移|

保留原物理任务状态，不重开或替代其实现。C 可先做无副作用编译验证，不据此声称内核执行支持。首批内核执行合同需选定一个真实后端能够在运行前声明的目标，未具名/未验证时该部分保持待接线，不伪造统一“kernel syscall ABI”。不新增利用算法、通用内核执行器或内核符号发现功能。

## Verification and authorization

### 10. 验证与作者自检

|验收|必须观察到什么|
|---|---|
|环境所有权|Attack 使用用户选择；工具选择不改变 Attack 持久值；授权失效不降级；真实 App/Shizuku worker 行为沿原门|
|类型开放|真实 bundled Diagnose 新增类型而 Host 无新增 kind 分支；多版本 exact 绑定、缺失配置保留|
|多合同匹配|后端支持多形式；匹配按显式偏好；无交集/歧义/不兼容版本运行前拒绝|
|同源双目标|同一配置和同一份业务源内容，根据后端声明生成用户态与内核态目标；目标适配可不同，业务源身份相同；检测不支持操作与缺依赖|
|产物完整|启动后编译器和生成器调用数为零；无临时源码补编译；缺工具、取消、编译失败不会启动后端|
|目标身份|切换后端/架构/执行位置/配置使旧产物不可运行；后端拒绝错目标或损坏产物|
|组合语义|脚本和非脚本路径均覆盖 required/optional、alwaysRun、severity、结果未知、终结效果；公共规则一致|
|实际执行|具名后端执行准备产物并产生真实完成事实；编译/反汇编/模拟或普通返回不能代证目标效果；内核目标须原真机条件|
|资源/失败|部分准备失败释放临时产物；运行所需产物保持到后端终结；后端 cleanup 不被用户 Finish 替代，不改写已交付结果|
|产品退役|旧数据重启恢复、双主题一致；旧生成/权限权威无产品 caller；既有行为测试不因迁出丢失|

自检反例：同源只改 triple 仍调用用户态 runtime；compile PASS 但后端不支持产物；用户工具切环境覆盖 Attack；Payload 失败后才编译 Finish；每项单独支持但不能组合；旧“单脚本”约束迫使内核目标经 shell；装载成功被算业务成功。以上通过目标适配、准备检查、独立选择、完整预生成、组合准入、格式独立结果规则和真实验收约束处理。

尚需实施时确定的内容仅是首批真实后端的最小具体 ABI 与 LLVM 插件接口/资格；没有这些产出不能开始相应机器码接线，不要求本轮设计制造真实执行 PASS。若实际后端只能运行中确定生成必需信息，该组合不满足本版前提，应报告差异，不能自行放宽为运行中编译。

本轮仅 OpenSpec strict、链接/差异检查及非作者差异审查，不运行产品/真机门。新审查记录回 gl-f3x，原稿阻断0不继承成本版通过。正式设计完成不授权执行者自动实施。
