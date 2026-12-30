# Android Host 页面与插件入口统一设计

<a id="scope"></a>

## 范围与授权

承接步骤12／gl-75t及用户本轮完整需求：插件页交互、正常详情页、工具／设置 Compose 页面、Attack Action、执行页选择器、仓库／更新控制器、首页状态与处理器、设置清理和 Miuix 图标。当前仅授权更新设计、Beads、预览及独立设计审查；暂停此前生产实施。此前未提交详情页与乐观开关只是工作树草稿，不是本设计验收证据。历史通过结果保留所属输入，不复写成新设计 PASS。

模式为 CDA EVOLUTION、Impeccable Operate。保留 KernelSU 的大状态卡＋图标、模块卡片、工具入口及更新交互；保留现有 Material/Miuix 各自组件风格，统一信息和行为。Android 优先，Desktop actual仍在步骤13。本页不设计执行攻击算法、服务器、第三方商店协议、后台自动升级、迁移或新的实例管理层。完整原步骤12的日志、结果和导出责任继续保留，不因本轮页面设计自动关单。

共享 SDK 合同唯一正文在 [运行时设计](../felix-connect-plugin-runtime/design.md#host-ui-contracts)；冲突选择细节仍在 [原子设计](operation-choice-ui.md)，不另造同义选择流程。OpenSpec保存目标与验收，Beads保存顺序、依赖、批准、审查和结果；预览不是实现证据。

## 已知事实与最简方案

- 实际入口是 `LSPrivilegeAppRoot → MainScreen` 的首页／执行／插件／设置。现有 `PluginRunPanel` 实现在 AppContainer，当前共享页面没有调用它；不能仅增加跳转就宣称执行页已接通。
- `AppContainer.selectAttack` 只接受 NoAttackSelected，现 `reloadAfterActivationChange` 关闭 runtime；必须先处理准备 handle 与运行 owner，不能简单开放 Ready 切换而取消正在执行的任务。
- 静态包只有唯一 plugin.conf；生成器、Host严格解析器与Context目标视图必须同批接线。当前没有真实 author 或更新地址；`vendor = groupId` 不能当作者。
- 当前 `actionAvailable` 同时匹配 attack／attackUiProfile，有误；Action只认真实 AttackDefinition，“打开”只认新 PluginUi。
- 原 PluginManager 已有远程 catalog、精确下载票据、安装与更新流程。本轮接控制器和页面，不再写下载器、安装器、版本求解器或回收器。
- Miuix 0.9.5-rc07 的旋转点等待回弹动画结束才出现；不能把传入刷新状态当成已解决延迟。当前 GlassMenuHost 未接到页面，局部弹出层与window坐标不一致，菜单需用原全屏host。

选择现有 AppContainer／UiCompositionOwner／MainScreenViewModel／导航／component 扩展，而不复制控制器；不把整个页面塞入 component。普通插件 Compose 可用自己的控件；双主题等价约束适用于Host外壳、入口与选择菜单，不强迫第三方同时写两套内容。

<a id="navigation"></a>

## 页面层级与入口

```text
主导航：主页 / 执行 / 插件 / 设置
主页：大状态卡 → 执行页（选择器一直存在）
插件：卡片主体 → 插件详情（正常导航子页）
      Action → 一个定义直达执行页；多个定义弹菜单 → 执行页选中该精确定义
      打开 → 一个PluginUi直达插件页面；多个入口弹菜单 → 对应Compose页面
      仓库按钮 → 插件仓库 → 发行详情 → 下载／安装或更新
      依赖与实现 → 既定contract总览 → 单项候选 → 总览统一保存
设置：仅保留已有真实消费者的Host选项；插件设置通过它的“打开”入口
```

卡片主体点击、开关和按钮各自消费事件，点击开关不得跳详情。Action只选择并导航，不自动执行。没有对应贡献的按钮彻底隐藏；有贡献但插件停用时不自动启用，详情显示“启用插件后可使用”，卡片不放假可用入口。AttackUiProfile自身不产生Action，Operation本身不产生“打开”。一个插件可以同时有两类入口，每类也可多项，不能按发现顺序取第一。

多项菜单只显示实际定义／页面名称（未准备的工具页面先用声明ID，不能为标题构造全部页面），名称为空回退原ID，同名补最短publication标识。条目绑定精确安装＋module＋publication；不是插件ID或标题字符串。菜单和导航使用同一份已捕获集合，失效时提示返回刷新，不能替换成新版同名对象。

<a id="management"></a>

## 插件列表与交互

- 卡片：图标、名称、版本名、完整包标识、已声明作者；作者为 manifest 必填声明，不从包名推断。版本号在详情固定显示。简介保留简短内容，完整内容进详情。列表不把platform字符串当简介。
- 开关立即反馈期望状态并保持正常颜色；沿现有控制器串行提交。快速反向切换保留最后意图，旧完成不得覆盖新意图；失败回到实际状态并给单项错误，取消不是成功。卸载／刷新不得与该项未完成写入争写；页导航不能丢弃已接受的命令。仅首屏无数据时显示加载态，不为单项命令整页loading。
- 排序是互斥三选一：按名称／按状态／按可操作。名称为缺省；状态为已启用优先；可操作为有可用Action或“打开”优先，同组按名称再按精确key稳定排序。开关完成不移动卡片；用户改变排序或显式刷新时才重新排。搜索不重置顺序。
- 菜单锚在排序按钮，借原 GlassMenuHost全屏层；Material也使用按钮外Box作为菜单锚。横竖屏、刘海和大字下不裁切。
- 下拉一开始即有可见反馈，网络开始立即进入刷新反馈。先用PullToRefresh官方topAppBarScrollBehavior协调滚动，移除重复nestedScroll接管；上游延迟不冒充本地状态bug。若rc07仍不能达到反馈时机，原位在component中用同库的现成指示器随已有pull progress/isRefreshing展示，复用原刷新手势与状态，不fork库、不新增第二刷新状态机、不加延时；实施时只比较这一差异。
- 卸载成功即从可用列表移除；后台材料回收沿原冻结责任。失败保留卡片。撤出不等于立即删除仍被引用的类、资源或native材料。

<a id="details"></a>

## 插件详情：信息页，不是原始对象转储

正常二级页面，有返回栏；不弹大对话框，不另加主Tab。上方名称／图标与两种实际入口，中部完整简介，下方分组信息行。列表与详情共用Manifest投影，不分别求值或缓存作者。

| 页面字段 | 权威与默认值 | i18n |
|---|---|---|
| ID／完整包标识 | plugin.conf的release.artifact、group:artifact；可复制 | 不翻译 |
| 名称 | 统一displayName：插件动态值→可选静态值→artifact；不另存name | 插件自己的i18n |
| 版本名 | 可选versionName→精确release.version | 原样显示，不随语言切换 |
| 版本号 | manifest 必填 versionCode: Long；唯一升降级比较值，不从版本名推算 | 数值不翻译 |
| 作者 | manifest 必填非空白 author，不用 group 代替 | 人名／组织署名默认不翻译 |
| 描述 | manifest 必填 description；有 PluginInfo 时使用其本地化展示文本 | 插件自己的i18n |
| 更新检查URL | 可选静态updateUrl；为空整行不展示 | 不翻译 |
| 平台／公开能力 | 同一包target、模块、Operation／contribution声明 | Host标签翻译，标识原样 |

versionCode 按用户最新裁定为必填 Long，统一决定升级／降级，versionName 只展示；不参与 contract 兼容判定。PluginManifest 改名 PluginInfo，仅提供 i18n；实现存在时 UI 用其展示文本，没有实现才用 manifest 静态信息。SDK 共享合同见[父合同](../felix-connect-plugin-runtime/design.md#host-ui-contracts)，不保留可选字段及 release.version 排序旧规则。

“运行环境”组展示当前Host范围、执行域、locale及是否已有精确Context。仅有静态信息时明确“尚未准备运行环境”，不为看详情创建AttackSession、不枚举业务实例、不触发冲突。已有Context时显示其实际绑定版本与可用服务名称；Settings／Storage正文、用户文件、密钥不展示；调试摘要放展开项，不默认显示内部图或路径。不新增隔离域Tab。

<a id="tool-ui"></a>

## 工具／设置页面

一个MULTIPLE的PluginUi扩展点即可覆盖任意Compose页面；工具、设置由作者命名，不新增两套注册框架。作者只用既有@Contribution、构造注入PluginContext、title及Content。一个入口直达，多个入口用“打开”菜单选择；未实现完全不出现按钮。

先查静态声明，再在用户点击后经原精确capture／factory准备UI入口。新增“本次入口”参数复用原prepare，不修改持久化Attack caller，不要求先选Attack。需要Operation选择时走已有Host选择页，选择取消即取消本次打开，不阻塞其他插件。

页面owner随现有导航条目保存选中实例与捕获材料；重组／配置重建复用，退出只结束Compose effect并释放本页引用。已被普通对象持有的Context／Operation／资源仍按原冻结规则继续有效；更新／停用／撤出不令旧页或对象重新选当前版本。进程死亡不承诺恢复旧JVM对象；重开缺失的精确入口显示不可用。SDK和真实Diagnose新增一个工具页、一个设置页验证，不建示例工程。

<a id="installation"></a>

## 统一安装助理（用户需求已记录，以下细化待审查与批准）

用户裁定：插件安装要有页面／弹窗；安装同包名时提示升级、降级、替换或同时保留；APK 升级后首次启动安装内置插件也走同一个助理。默认启用全部 bundled 插件。此节替代“启动直接导入后启用”的未实施细化；新需求不撤回已验证的页面／运行 owner 行为。

- **同一入口**：文件选择、仓库已下载产物及 APK 内置材料进入原 AppContainer 的安装流程，页面只呈现候选和用户选择。复用既有 archive 暂存／plugin.conf 读取／精确摘要校验／installDistribution／replaceFeatureInstallation，不新增 InstallManager 或另一条 installer。预览候选不能提前发布、撤出旧版或执行业务 factory。
- **页面**：优先用正常子页承载多插件批次，单项也用同一内容；名称、完整包标识、当前与待安装版本默认可见。无旧版显示“安装”；有旧版显示本次为“升级”“降级”或“替换同版本”，并可改选“同时保留”。存在多个旧版本时先明确本次要替换的精确安装，不能默认取第一个、批量撤出全部。相同精确材料显示“已安装”，不伪造一次升级。底部统一确认，逐项给出结果；批次不是全有或全无事务，某项失败不得宣称全部成功。
- **身份与比较**：“同包名”按原 group:artifact 识别，平台／variant 仍参与实际替换资格；展示名不用于匹配。安装助理与仓库统一按 manifest 必填 Long 型 versionCode 判定升降，相等且内容不同为同版本替换；versionName 只展示，不参与判定。同名不同平台不能静默替换。包内包含多个 Feature 时必须披露实际影响，不能按文件名猜主插件或暗中替换随包依赖。
- **提交**：升级／降级／替换沿原精确替换命令，继承被替换安装的启停状态；同时保留不撤出旧安装。bundled 新安装默认启用，默认 App 使用范围随已确认安装接线；不自动选择 Attack 或兼容 Operation。已有捕获图、普通对象、资源与 native 材料不随替换重选。确认时重新核对展示的精确旧版仍存在，变化后返回更新候选，不能偷偷换目标。
- **APK 内置来源**：首次安装和 APK 升级后的待安装内置材料共用上述助理，集中展示多个条目，不连续弹出多个独立确认。相同已安装材料不重复询问；用户已关闭的安装不因重启重开，已撤出的同一材料不被静默恢复。取消／稍后不影响已有插件使用；新候选尚未确认时不参与 Action／准备候选。内置发现不取代用户确认的同包名安装选择。

**作者推荐的接线细化（待审查／批准，不冒充现有能力）：**

1. **发现与提示**：原 `AndroidPluginHostBootstrap.importBundled` 的启动消费者改为发现待处理材料；手动文件入口也先准备候选。复用原归档暂存对象持有确认期间的精确 bytes，原安装内容解析拆出同源的只读准备入口，不复制 plugin.conf 解码器。确认前取消释放本次暂存引用；确认后的提交由原 AppContainer 持有，离页不丢弃已接受命令，显式取消沿原取消机制收尾后才释放材料；进程死亡后重新打开来源，不新增持久安装会话或恢复账本。APK 首次启动／升级发现待安装项时显示助理，用户可“稍后”；插件页菜单保留“安装内置插件”入口。仅在已有 UI Preferences 中记录已展示的 APK versionCode，含义只是不重复自动弹窗，不是安装成功证明；实际已安装与撤出状态始终查询原 PluginManager。新 APK 再发现，材料完全相同则无需弹窗。已撤出的材料不默认勾选恢复，用户在助理显式选择安装才能恢复。
2. **新安装与并存**：每项显示“安装后启用”；bundled 新安装默认勾选，普通文件安装保留原默认未启用，用户可更改。替换默认沿用旧项启停；同时保留的新项沿同来源默认值，旧项保持原状。已确认的新装／并存项加入默认 App 使用范围，是否成为新准备候选仍由原 enabled/withdrawn 交集决定。并存不自动决定任何 Operation 冲突，仍在实际入口准备时走既有 Host 选择。
3. **默认域**：确认第一批安装时在原管理锁内创建缺失的 `default-app-uid`，executionDomain 为 APP_UID、caller 空。后续新装／并存只增加对应精确成员；替换仅当旧成员在默认域中时换成新成员，不因替换扩大已有独立范围。移除旧成员时，仅当持久 caller 引用该旧身份才将它置空；删除所有 caller 或 implementation 任一侧引用该旧身份的 StandardCallerSelection，覆盖 operation 与 extension-point，两侧及种类均不能遗漏；同时移除键属于该旧身份的版本专属 configuration。其它 caller、选择及配置保持原状，不能按名字把旧精确引用迁到新材料。用户需为新版重新选择入口／配置；不删除插件的 Settings／Storage／Resource 数据，不新增数据迁移。替换不自动切换当前已捕获的 session，当前运行继续旧材料；下一次明确选取才准备新版。其它独立域不由此修改，旧域引用撤出版本时按现有不可用结果呈现，不偷偷扩大其可见范围。
4. **提交结果**：复用既有管理锁、启停文件和域 revision 检查；不声称锁等于跨文件崩溃事务。内容安装、启停或默认域任一阶段失败，界面从权威存储重读并明确“未完成”及已完成部分，不报告成功或回滚用户数据。对同一候选再次确认时，精确已安装内容不重复发布，但允许完成尚缺的启停／默认域接线；自动启动不会把这种补齐变成重新开启用户已关闭的项。无需新增失败恢复管理层。
5. **多插件归档**：归档内全部 Feature 都披露，允许按既有 SDK 合同选择子集；每个选中的同包名项可独立指定旧安装或同时保留。上一版“必须整包安装”的作者建议撤回：当前安装器一次暴露包内全部 release 的实现不能成为新的用户限制。原安装命令需按已确认精确集合处理安装可见性、替换、启用与撤出恢复，物理归档为共享依赖保存的材料不等于每个 Feature 都被用户安装。未选项不得因 `installDistribution` 当前恢复全部 withdrawn 的副作用重新出现；已撤出项必须显式选择恢复。具体接线复用现有 FeatureManagementState.withdrawn 与原管理锁，不在 origin.json 或另一文件再加安装成员清单。物理 distribution inventory 仍列材料，用户可用列表、可访问插件与准备候选继续使用原逻辑启停／withdrawn 过滤。确认前只暂存并解析，取消不写管理状态；确认提交新归档时，先在原管理记录中将该归档全部新成员加入 withdrawn 并从 enabled 移除，保持两者不相交，再发布物理材料，发布成功后仅恢复用户选中的精确成员并按选项启用。这样进程在发布与后续更新之间结束时，未选项也不会短暂变成可用插件；不新增恢复账本。相同归档后续安装另一子集时，原已安装及已撤出而未选的成员保持原状，只处理本次选中成员；不以本次子集覆盖此前已安装子集。旧归档没有新增格式字段，继续沿原 inventory 与管理记录解释。确认后失败按第4条回读实际结果，遗留材料保持不可用，可由原安装命令重试；物理回收沿已有能力与材料 owner 约束，不宣称本批新增或已具备自动回收，不通过事后回滚消除已发生事实。实现必须逐项核对管理列表、依赖候选、Context 可访问目录与回收消费者，不能只缩小返回列表或 enabled 集合冒充子集安装。

两主题用 ui/component 组合相同页面与动作，不在页面重复安装业务。必要验证放真实 Diagnose：首次 bundled 安装可选择定义、同包名四种结果、取消无发布、APK 内置来源复用助理、重启不重置启停；复用原冻结证据，只有实际改到相关路径才增测。

<a id="run-home"></a>

## Action、执行页与首页共用状态

**默认入口**：用户已裁定默认启用所有 bundled 插件，实际安装及 APK 升级后的内置插件处理统一走[安装助理](#installation)，不再采用启动时直接导入再统一启用的方案。作者建议助理提交后接入原默认 App 域，首次建域时 caller 留空供用户选择；已有域仅在 caller 引用被替换旧身份时清空，其余保留；这部分新默认域行为与上节细化一起待批准，不能混标为用户已定。已有启停、撤出选择和冻结运行不被启动重置。

Action与“打开”是不同按钮。Action菜单列本插件所有实际AttackDefinition，单项直达执行页。执行页顶部永久保留Definition选择器（空态也可选），选中项显示定义名、插件名、完整包标识和版本；还需UiProfile时在下一行选，不能用UiProfile代替Definition。后端／执行域沿原选择入口，文案明确区分Definition和App UID／Shizuku。

运行操作区固定在执行页底部、主导航栏上方，不属于配置／结果正文的滚动容器。两主题使用同一 component 动作栏及原 controller；正文可滚动到末尾且不被动作栏遮挡。底部避让复用外层传入的导航占用高度，不另写一份导航栏高度，也不新增运行／取消业务。

`AppContainer`原位持有当前准备handle与选择状态，经`UiCompositionOwner`投影给首页和执行页；移走执行panel组合内关闭handle的责任，不新增RunManager。卡片Action和执行选择器调用同一个精确select命令，成功后MainScreenViewModel选执行页。选择失败留原选择与实际错误，不能导航成功但仍选旧定义。Running时唯一owner原子拒绝切换并提示“结束后再切换”，不自动取消、不排队；离开执行页不结束运行。Idle切换先保留旧handle/session及配置，再沿原准备链构造候选；失败、取消、需用户选择时旧项继续有效。新准备成功后，在现有owner中与运行启动共用同一提交裁定点，重核旧owner身份、请求代次和运行状态；仅仍可切换才提交新选择，然后释放旧准备引用。准备期间旧项已Running或请求过期时，不替换或关闭它，只释放本次未交付准备引用并报告Busy/已过期。候选准备不提前持久化覆盖当前caller；确需持久化的选择只在该成功提交边界写入。旧普通对象不强制失效。

首页恢复大状态卡＋状态图标，紧接当前定义及插件，再是设备信息（处理器、设备、Android／内核）。状态权威为同一个AttackSession的只读状态流：定义创建session，session随配置和资源选择报告受支持、缺少配置、不支持或未知；插件可给自己的本地化标题／说明。Host只提供未选择、正在准备、准备失败／缺少UI配置的外层状态，不能把Host Ready、GKI、已授权或库加载成功当受支持。状态不隐含自动执行，也不成为第二套执行准入规则。

不在首页再open session，不执行探测攻击，不定时轮询；两页订阅同一owner及session。未报告显示“状态未知”，不是默认受支持。错误标题和图标使用相同语义映射但双主题各自绘制。

Android处理器优先Build.SOC_MANUFACTURER／SOC_MODEL（项目minSdk31），缺失显示可读fallback或“未知”；不把设备机型当SoC，不造硬件数据库。Miuix对齐实际已用0.9.5-rc07官方图标API，原位更新Icons配对／适配及页面映射，不只改依赖号。全量图标目录仍归gl-72l，当前页面必需图标不等待无关图标百科完成。

<a id="repository"></a>

## 仓库、检查更新与无服务器场景

仓库页面视觉沿本轮固定的 KernelSU 上游仓库页移植，复用其搜索、列表、空态与工具栏布局，经现有 component 保持 Material／Miuix 功能一致。不能用一组大提示卡、大操作按钮和配置表单替代仓库浏览页；来源配置留在次级入口，网络暂缓提示保持简短，不占据主视觉。保留现有本地控制器和真实数据字段，不为模仿上游虚构分类、评分或远程状态。

插件页仓库按钮进入正常子页：搜索、可安装发行列表、已安装／有更新标识；发行详情显示来源、目标平台、版本和真实可用的更新说明，再执行安装／更新。安装和更新按钮按精确release／variant／archive身份工作，不按展示名匹配。

复用原远程catalog、签名校验、下载票据、下载安装和replaceFrom流程。原AppContainer增加仓库状态和命令，再从UiCompositionOwner供两个主题调用；页面只呈现，无第二仓库管理器。updateUrl只指向同一既有catalog合同的检查入口，筛选本插件group:artifact，不引入KernelSU updateJson解码器或第二版本判断。作者不提供updateUrl时，已有catalog来源仍可检查；两者均无则详情不展示检查动作。URL自身不构成完整可信repository配置；缺少原repositoryId/key等配置时显示“更新来源尚未配置”，提供配置入口，不请求占位key或裸ZIP。对指定updateUrl的失败不静默换另一来源。签名catalog由SDK从同一plugin.conf投影静态名称／作者／描述／版本号，安装前与实际描述核对，不另维护metadata表。

无服务器不等于空控制器：未配置来源显示“尚未配置插件仓库”，可配置来源或从文件安装；有配置但失败显示“无法连接仓库／重试”，已有列表保留且标记非最新；本地已安装插件不受影响。控制器具备未配置、加载、可用、刷新、单项下载／安装、失败、取消的可观察状态。测试给原transport输入固定catalog响应，不能把测试数据偷偷内置成线上仓库。

来源配置只连接原catalog/source及现有可信key入口，不硬编码虚构URL；不引入账号、服务器API、后台服务或定时检查。用户显式检查／下载；浏览失败只影响仓库，取消沿原协程／传输传播。下载后仍执行原精确身份与摘要／签名验证；更新成功才刷新管理列表，失败保留旧安装与已有运行图。旧视图不因更新重选；没有复用原消费链的Map demo不算仓库接线。

KernelSU参考依据与选取边界见文末。借它的repo入口、版本信息、检查／下载反馈及可选更新地址，不照搬shell action、WebView或另起updateJson机制。

<a id="network-services"></a>

## 共用HTTP基础设施，业务状态彼此独立

**当前实施边界（用户最新裁定）**：本轮先完成接口、结果类型和现有控制器接线，具体网络行为留 TODO。新 UI 的插件更新、本体更新检查暂时统一返回“无更新”，不发起 HTTP 请求；这是明确的临时占位结果，不作为已联网或已核对远端的验收证据。日志上传只保留接口及未配置／未实现状态，不生成成功回执。下述真实 HTTP、GitHub Releases、上传与下载行为保留为后续 TODO，不是当前批次完成前提；现有仓库底层实现不另开一套、不因本次占位而删除。

用户通过旁支追加的设计决定：复用现有控制器，共用HTTP客户端；仓库、日志直传和本体更新各自保留状态。推荐应用级OkHttpClient（Android/JVM共享代码可用），各原adapter注入同一客户端或newBuilder共享连接池基础配置的派生客户端。原UrlConnectionPluginRepositoryTransport内部原位替换，保留超时、取消、响应关闭与原catalog/下载合同，不并行保留第二下载链；不新增ServerManager、下载管理器或纯转发控制器。

三项业务共享连接能力而不共享loading/error/Job：取消一个请求只cancel对应Call，不调用cancelAll。通用User-Agent、语言及现有超时在基础客户端配置；来源URL、认证头与业务缓存策略归各请求，不把上传凭据发给GitHub或其他仓库。HTTP库透明连接恢复与业务提交重试分开，不能用全局拦截器重试所有POST。上传adapter还需禁止提交正文在结果不确定时由HTTP库透明重放（含重定向／认证挑战后的重放）；采用对应成熟客户端的一次性流请求能力和明确请求选项，不自造重试协调器。

**日志直传。** 原生成报告→保存／系统分享保留，新增“上传”动作是真正向配置服务器提交报告文件，带该次报告的流式正文、进度、取消和服务端回执；ACTION_SEND不是上传。未配置服务时显示“尚未配置上传服务”，仍可保存／分享。Host上传port接收本次已生成报告及目标配置，返回提交回执（可含报告ID／查看URL）；服务端协议适配独立在原data层，没有真实服务时先完成接口、控制器和未配置路径。拟议最小HTTP约定为multipart单个report文件、服务端2xx后解析回执；选定服务如协议不同只换adapter，不改页面。请求可能已提交但响应丢失时显示“提交结果未确认”，不自动重发；用户可显式重试并提示可能重复，不能将取消描述为服务器撤销。只读更新检查的重试策略不复用到上传。

**本体更新。** 沿原CheckAppUpdateUseCase/AppUpdatePort原位替换DisabledAppUpdateAdapter，首个来源GitHub Releases（LSPosed/LSPrivilege）。显式检查latest稳定发行；区分无适用发行/已是最新、API限流、网络失败、检查中和有更新，不再用空AppUpdateInfo把所有情况压成“无更新”。匹配当前应用／平台／ABI的正式APK asset；不以模糊文件名命中第一个或擅自选debug包。下载使用共用HTTP客户端，安装走Android系统APK安装入口，平台验证应用包名、签名和版本，不交给插件installer。未授予安装权限时引导系统授权，下载完成不等于已安装。版本决策复用应用buildInfo/发行版本合同，标签无法确定新旧时只给发行页信息，不猜版本号。GitHub首次接线无需等待自建服务器；不新增后台轮询或自动升级。

页面：设置保留“检查更新”（接真实本体检查）、“诊断报告”进入保存／分享／上传；仓库仍在插件页。三个入口各有独立进度／错误／取消，离开页面保留原owner已接收的作业语义；一个失败不让其他页或插件列表进入错误状态。日志内容由用户生成并显式提交，不默认后台上传；本轮不建设服务端。

<a id="settings"></a>

## 设置与视觉边界

删除没有真实业务消费者的“重新执行警告”“开机自动”及对应空setter、默认值、无用资源；逐项沿Settings UI→action→持久化→消费者核对。仅保存但从未读取也算未接线。删除不相关的真实功能不在授权内，旧持久字段不需迁移框架，停止读写即可。主题、语言、字体、手势等已有实际消费者保持。

Host新增页只组合component双主题入口；标题、正文、次级标识跟随主题typography，不逐页写一套字号。可复制长ID换行，按钮触达面积与字体缩放兼容，排序popup在窗口内定位。所有页面有返回、空态、失败及取消；不发明功能分类、作者署名或插件兼容性说明。预览中的拟议能力必须标注示例，不宣称Diagnose已经发布。

<a id="implementation"></a>

## 实施依赖与删除清单

以下是结果顺序，不是本轮实施批准。每项实际状态和依赖由gl-75t子任务维护。

1. **身份与详情**：唯一SDK输入→plugin.conf→原严格解析→context.manifest及管理投影→正常详情；删除vendor当作者、description拼coordinate/platform、详情重复快照。
2. **列表交互／设置／图标**：原控制器命令反馈与稳定顺序、三选一排序、全屏菜单与下拉提示；删除两个排序布尔量、单项全屏loading、空设置及旧图标映射。可独立于新扩展点收口。
3. **Action／执行／主页**：实际挂载PluginRunPanel、收回准备handle的owner、统一精确选择与session状态；删除只在NoAttackSelected显示选择器、导航离开就关run及Host硬猜支持状态。消费身份与详情的展示投影。
4. **PluginUi**：SDK点／唯一生成目录→原prepare的显式入口→现有导航页面owner→“打开”；删除attackUiProfile推断工具可用与灰色占位。消费身份与精确入口接线；不能修改运行Attack的caller。
5. **仓库与更新**：原catalog／下载／install控制器出口→仓库／发行详情→已安装更新提示，消费唯一静态元信息；删除null仓库动作、恒false更新占位，不另起更新层。
6. **联网出口**：本轮完成现有控制器所需接口与结果类型，插件／本体更新暂时返回无更新，不发起请求；上传明确未配置／未实现。具体 HTTP、GitHub、直传与下载留 TODO，不建 ServerManager 或平行链，也不声称真实联网已完成。
7. **步骤12局部收口**：真实Diagnose所需增量验证，既定冲突UI和原日志／资源／结果流程仍按其已有任务完成；本轮子任务完成不等于步骤12全部完成。

<a id="acceptance"></a>

## 必要验收（结果与证据见 Beads，不以设计正文宣称 PASS）

| 结果 | 能区分错误接线的最小真实检查 |
|---|---|
| 列表反馈 | Diagnose快速开关最终与Host一致、不灰整页、不改变行位置；失败回到真实状态；卸载移出可用列表，已有冻结证据仅在影响时补测 |
| 菜单／刷新 | A301SO或用户指定的AVD确认三项互斥排序与锚点，短拉即可见反馈；只改topAppBar接线不能直接记小点时序PASS |
| 详情 | 无作者不显示域名作作者；完整ID／版本名／版本号分列；无Context仍可看静态资料；语言切换不改变身份 |
| Action／执行 | 同一插件两个真实Attack贡献，菜单选B后执行页显示B，选择器仍可换A；Running切换不取消run，离开页面再回仍原运行 |
| 运行切换 | 新入口准备失败／取消保持旧session和配置；准备期间旧项启动时，新结果不得替换或关闭它 |
| 首页 | 同一session从未知→缺配置→受支持，首页与执行页一致；无session不伪报；SoC真实来源可追溯 |
| PluginUi | 无Attack也可打开；两Compose入口完整显示；上下文／配置读写沿原链；更新后旧页晚访问仍原材料，返回不全体失效 |
| 仓库 | 无服务器可呈现未配置；固定响应经原catalog验证与ticket安装／更新，失败取消只影响该项；不新造资格工程 |
| 联网出口（本轮） | 接口／控制器可接线；插件和本体更新不请求网络且返回无更新；上传不会伪报成功，保存／分享保留；真实 HTTP 行为明确为后续 TODO |
| 双主题／设置 | 两主题动作和状态一致；未接线设置不出现；只测新增交互，不重跑已过基础Operation／Container／native门 |

用户已批准实施；按实际改动运行必要构建与设备验证，测试用途只进真实Diagnose。用户已明确本批不依赖物理硬件的UI与运行owner验证可使用AVD，不因A301SO锁屏停止推进；这不替代攻击关键路径的物理设备证据。

## 来源

- KernelSU仓库与缓存：[ModuleRepoRepositoryImpl](https://github.com/tiann/KernelSU/blob/747fc27a73651f152578496f953ee0efb6787919/manager/app/src/main/java/me/weishu/kernelsu/data/repository/ModuleRepoRepositoryImpl.kt)；独立updateJson检查：[ModuleRepositoryImpl](https://github.com/tiann/KernelSU/blob/747fc27a73651f152578496f953ee0efb6787919/manager/app/src/main/java/me/weishu/kernelsu/data/repository/ModuleRepositoryImpl.kt)。当前官方同时有两条路径，本项目复用已有catalog一条链。
- KernelSU官方模块信息和更新声明：[Module guide](https://kernelsu.org/guide/module.html)。
- KernelSU页面来源锁定：[tiann/KernelSU@747fc27a](https://github.com/tiann/KernelSU/tree/747fc27a73651f152578496f953ee0efb6787919/manager)。仓库／updateJson是参考，不声称项目兼容该协议。
- Miuix当前核对：[v0.9.5-rc07](https://github.com/compose-miuix-ui/miuix/releases/tag/v0.9.5-rc07)。实际图标映射和刷新时序核对缓存同版本源码；预览不等于Compose像素或时序验收。

- 共用客户端依据：[OkHttp Calls](https://square.github.io/okhttp/features/calls/)；本体来源合同：[GitHub latest release](https://docs.github.com/en/rest/releases/releases#get-the-latest-release)。项目现有DisabledAppUpdateAdapter未联网，ReportTransfer.android仅ACTION_SEND，均不算新能力完成。
