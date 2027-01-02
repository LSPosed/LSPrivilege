# Android Host 页面与插件入口统一设计

> 最新首页展示：大状态卡、状态标题、状态图标及点击行为保留。component 分段 Badge（可选图标＋类型＋文字）只替换卡片中的后端／来源插件身份文字，分别展示“后端 | 后端名”“插件 | 插件名”；不将状态本身改为 Badge。

> 最新展示裁定：包名只在详情页展示；其它页面此前默认展示包名的条款被取代。安装助理和冲突页仍暂停，不据此恢复其生产改动。

> **最新执行裁定：仅接信息页。** 自述与版本保留固定 KernelSU 上游完整页面和能力，不得简化成 description 或已安装版本列表；仅信息页接本地 manifest／Context。安装助理与冲突页暂停，所有通用组件保留。此前已写未提交的暂停范围差异原样保全，不混入本批交付；不擅自回滚。
<a id="scope"></a>

## 范围与授权

本文件承接步骤12／gl-75t 的 Host 页面合同。此前页面与插件管理各批实施／验证见 Beads 原任务；不因正文保留早期调研而撤销已批准结果。**当前 gl-75t.13 已重新打开：用户否定上一版视觉方案，要求按 KernelSU 现成页面重新设计、更新 OpenSpec／Beads、提交双主题预览和独立审查；用户现已批准按本轮方案原位实施，保持 Host 业务与双主题交互，只在 AVD 验证受影响页面。** 上一版实施与 AVD 功能证据保留为历史事实，不作为新布局视觉验收。 不重开已完成插件主页，也不混入其他页面重排。

模式为 CDA EVOLUTION、Impeccable Operate。保留 KernelSU 的大状态卡＋图标、模块卡片、工具入口及更新交互；保留现有 Material/Miuix 各自组件风格，统一信息和行为。Android 优先，Desktop actual仍在步骤13。本页不设计执行攻击算法、服务器、第三方商店协议、后台自动升级、迁移或新的实例管理层。完整原步骤12的日志、结果和导出责任继续保留，不因本轮页面设计自动关单。

共享 SDK 合同唯一正文在 [运行时设计](../felix-connect-plugin-runtime/design.md#host-ui-contracts)；冲突选择细节仍在 [原子设计](operation-choice-ui.md)，不另造同义选择流程。OpenSpec保存目标与验收，Beads保存顺序、依赖、批准、审查和结果；预览不是实现证据。

## 早期调研与保留的接线原则

以下为本设计最初接线前的问题快照，不代表当前实现仍有这些缺陷；gl-75t.13 当前输入为已存在的 ManagedPluginUi、PluginInstallationUiState、PluginEntryScreen/ViewModel 及 vendor component，具体差异在下文三页提案。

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
      更多菜单／插件选择 → 原入口目录 → 既定contract总览 → 单项候选 → 总览统一保存
设置：仅保留已有真实消费者的Host选项；插件设置通过它的“打开”入口
```

卡片主体点击、开关和按钮各自消费事件，点击开关不得跳详情。Action只选择并导航，不自动执行。没有对应贡献的按钮彻底隐藏；有贡献但插件停用时不自动启用，详情显示“启用插件后可使用”，卡片不放假可用入口。后端Compose内容自身不产生独立Action，Operation本身不产生“打开”。一个插件可以同时有两类入口，每类也可多项，不能按发现顺序取第一。

多项菜单只显示实际定义／页面名称（未准备的工具页面先用声明ID，不能为标题构造全部页面），名称为空回退原ID，同名补最短publication标识。条目绑定精确安装＋module＋publication；不是插件ID或标题字符串。菜单和导航使用同一份已捕获集合，失效时提示返回刷新，不能替换成新版同名对象。

<a id="management"></a>

## 插件列表与交互

### Vendor 基线重设计（gl-75t.12，已批准实施）

本轮用户否定在现有页面上修补状态卡的路线，要求重新以 vendor 模块页为基底设计。基准是本项目 NOTICE 锁定的 KernelSU `747fc27a73651f152578496f953ee0efb6787919` 的 `ModuleMaterial.kt`／`ModuleMiuix.kt`，不是本地已改坏的页面，也不自动追随其他上游版本。此前局部修改方案撤销；用户已批准本节实施，并追加卡片不显示包名，详情仍保留完整身份。批准不代表实施或设备验证完成。

**页面任务与层级**：插件主页首先用于浏览、启停及操作可用插件。恢复上游“原生标题／工具栏 → 单一插件卡片列表 → 悬浮安装入口”的结构；异常是列表级简短提示，插件选择是次级管理动作，二者都不与插件卡片争主层级。卡片点击详情、Action／打开、排序和冻结规则沿下文已定合同。

| 区域 | 基线与本地必要变化 |
| --- | --- |
| Material | 保留 SearchAppBar、PullToRefreshBox、TonalCard、13dp 卡间距、16dp 列表侧距及原 FAB 避让关系；不以统一自造卡片替代原模块卡片 |
| Miuix | 保留 GlassTopAppBar、GlassMenuButton、SearchPager、原生 Card、12dp 列表侧距及卡片自身内部节奏；不套 Material 的轮廓、字体或间距 |
| 页面工具栏 | 左侧仓库；右侧搜索与既有菜单。菜单保留三种互斥排序，分组后放“插件选择”“安装内置插件”。不另添一排工具按钮，不在列表顶部长驻“插件选择”大卡或裸 preference 行；菜单无障碍名改为“更多选项” |
| 异常提示 | 无异常不占位；有异常只显示一张紧凑可点击警示卡“有 N 个插件包无法加载”＋方向提示。N 按被拒绝的发行归档计数，不把一个无法解析的归档猜成若干插件。点按进入正常二级“无法加载的插件”页，主页绝不列 hash、路径或异常堆栈 |
| 真实空态 | 无可用插件且无异常：居中“尚未安装插件”，辅助说明指向原安装按钮；有异常且无可用插件：保留顶部警示，居中“没有可用的插件”，不能声称从未安装；搜索无匹配：只显示“没有匹配的插件”，不误报零安装；所有文案中英资源齐全 |
| 加载与刷新 | 初次无数据复用原生加载指示；保留内容时走原下拉刷新反馈；不用“…”文字卡，不为开关等单项动作整页刷新 |

**异常二级页（按用户后续纠正收口）**：由现有导航进入，显示与插件列表同一层级的双主题卡片。逐包诊断改为结构化信息：沿原归档／plugin.conf读取入口尽力取得静态名称、版本名／Long版本号、作者、描述；可读内容只作未验证的展示，不用于加载、域选择或身份判定，不执行PluginInfo代码，不从错误字符串猜元数据。一个损坏归档仍计一项；归档含多个可识别release时在同一张卡内列明，不能只显示第一项。完全不可读时显示“无法识别的插件包”，错误详情内保留内容地址和原始原因，默认不显示包名。卡片保留卸载，沿原AppContainer.uninstallPlugin串行命令、Host事务锁处理；重新核对该精确目录仍属invalid后才删除该安装目录，已恢复为健康包则拒绝并刷新，不依据展示字段或插件名称删除。不得触及Settings／Storage／Resource、其它安装或正在运行的私有准备材料；已有准备的归档／类／资源／native来源是原prepare在同锁内完成的独立拷贝，删除损坏安装不关闭既有对象，新准备仍按原完整性规则失败。删除失败只报该项且保留可重试入口，不新增删除账本、自动修复或清理管理器。主页仍仅保留数量警示；二级页返回保留原列表位置。必要验证原位扩充Diagnose的损坏包用例及异常页用例，覆盖部分字段展示、同名健康包不受影响、精确损坏包卸载与既有捕获材料晚读；不重跑无关矩阵。

**组件与替换边界**：以 vendor 两份页面重新形成主题页面；只接现有共享状态、命令和路由。原页面中的裸 PluginSelectionDirectoryLink、逐条 invalidInstallations 状态卡及省略号／错误空态退场，不保留新旧两套页面。成熟的上游组件仍由现有 component 提供；若需紧凑双主题 WarningCard，只补现有 Miuix WarningCard 的 Material 对应入口与共同点击语义，不用首页大状态卡充当列表警告，不造 page manager。正常模块卡片沿上游信息节奏接入现有真实字段；卡片不显示包名，完整身份保留在详情并继续可搜索；作者真实、开关独立、已定按钮语义保持。图标仍按可选 manifest／PluginInfo 合同：有图标才展示，无图标沿 vendor 文字头部，不发明占位图标或保留空槽。

**预览及验收范围**：同一份交互预览覆盖正常列表、部分包不可用、全部包不可用、未安装、搜索无匹配及进入／返回异常详情；Material/Miuix各自呈现，示例状态明确标注，不宣称当前设备已有健康插件。预览中的模拟开关、菜单和安装导航不执行 Host 写入。实施后只验证本批状态展示与导航；原 Host 隔离用例已通过，不因此重复跑。源码审查、HTML 预览与原生页面视觉验收必须区分。

- 卡片：可选图标、名称、版本名、已声明作者；包名不显示在卡片上，完整包标识保留在详情与搜索；作者为 manifest 必填声明，不从包名推断。版本号在详情固定显示。简介保留简短内容，完整内容进详情。列表不把platform字符串当简介。
- 开关立即反馈期望状态并保持正常颜色；沿现有控制器串行提交。快速反向切换保留最后意图，旧完成不得覆盖新意图；失败回到实际状态并给单项错误，取消不是成功。卸载／刷新不得与该项未完成写入争写；页导航不能丢弃已接受的命令。仅首屏无数据时显示加载态，不为单项命令整页loading。
- 排序是互斥三选一：按名称／按状态／按可操作。名称为缺省；状态为已启用优先；可操作为有可用Action或“打开”优先，同组按名称再按精确key稳定排序。开关完成不移动卡片；用户改变排序或显式刷新时才重新排。搜索不重置顺序。
- 菜单锚在排序按钮，借原 GlassMenuHost全屏层；Material也使用按钮外Box作为菜单锚。横竖屏、刘海和大字下不裁切。
- 下拉一开始即有可见反馈，网络开始立即进入刷新反馈。先用PullToRefresh官方topAppBarScrollBehavior协调滚动，移除重复nestedScroll接管；上游延迟不冒充本地状态bug。若rc07仍不能达到反馈时机，原位在component中用同库的现成指示器随已有pull progress/isRefreshing展示，复用原刷新手势与状态，不fork库、不新增第二刷新状态机、不加延时；实施时只比较这一差异。
- 卸载成功即从可用列表移除；后台材料回收沿原冻结责任。失败保留卡片。撤出不等于立即删除仍被引用的类、资源或native材料。

### 附属页面重设计（gl-75t.13，新方案已批准实施）

本轮取代上一版将三类页面统一成信息卡列表的展示方案；尤其撤回作者自行加入的“不引入 README／Releases tab”限制。采用固定 vendor `747fc27a73651f152578496f953ee0efb6787919` 的具体页面结构，不升级上游、不新建 UI 管理层。旧实现 `4659999e` 是本轮替换基线；在原 screen 内替换并删掉旧布局，不改变 Host 业务逻辑。

| 页面 | 直接采用的上游结构 | 本地适配与保留 |
|---|---|---|
| 插件详情 | ModuleRepoDetail 的插件名顶栏＋自述／版本／信息三标签＋HorizontalPager；Material 为 ExpressiveTabRow，Miuix 为 GlassSegmentedTabRow | 自述与版本保留上游完整正文渲染、状态、发行列表和动作能力；仅信息用现有 manifest／Context。不得用简介或本地 inventory 代替上游数据。真实网络仍按既定 TODO，本轮不偷偷实现服务端／下载器。 |
| 安装／升级助理 | Install 的选项列表与随选择展开的配置；提交／结束采用 Flash 的状态、输出主体及后续动作层级 | 原精确替换／并存、检查、风险确认和部分完成不变。固定底部确认是已定本地偏差，上游 Install 下一步随正文滚动；Flash 的 shell 输出不移入，没有日志就展示真实逐项结果。 |
| 冲突目录 | Template 的对象列表；Material SegmentedItem／SegmentedListItem，Miuix TemplateItem Card | 对象换成现有可配置入口，保留实际来源及范围；不搬入模板新增／导入等无关操作。 |
| 冲突总览与候选 | AppProfile／TemplateConfig 的“配置项→当前值→打开选择”结构；Material SingleSelectDialog、Miuix GlassDropdownPreference 的选择行视觉 | 因包名／版本长且已定为子页，候选沿用全页；每个 contract 只显示当前值。绝不照搬上游默认第一项或即时写入，仍临时选择→完成回填→总览统一保存。 |

**页面与组件边界**：详情保留上游大标题／滚动栏／标签页结构，安装和选择沿各自上游结构，不再强制共用一张“信息页”模板。页面在 screen 组合 component；既有 Page／BackTopBar／列表、选择、按钮与披露能力优先复用；当前未找到可直接使用的共享详情标签栏，按上游两份标签栏在 component 补双主题薄封装，不把整页塞进 component。Material 的分段列表与 tonal 表面、Miuix 的分组 Card 与玻璃标签栏各自保持，不只是同一 HTML 换颜色。容器决定圆角和底色、行决定内容起始线、Page 只计算一次 inset；无空图标槽、嵌套大卡或逐行手工补 padding。

**旧预览（自述／版本简化已撤销，不作为本轮实现依据）**：[三类页面双主题交互预览](/Users/nickji/.codex/visualizations/2026/12/22/01a2a00e-89d0-76e1-bfcd-bfb833e18d4b/plugin-secondary-pages.html)。只为设计近似；场景和主题控件放设备框外。模拟兼容候选、检查结果或额外版本明确注明，不能当成 Host 事实。

<a id="details"></a>

## 类型徽章

`component.Badge` 是通用双段展示组件，不识别业务类型，也不内置类型名称、图标或配色。调用处传入两段文字、背景及前景色、可选图标；可分别覆盖文字样式、内边距，以及图标颜色、尺寸、间距和整体形状。组件仅提供紧凑尺寸与双主题文字默认值。首页负责标签本地化、图标与浅深配色；下表是调用处的视觉参考，不是组件自动映射规则。

| 类型 | 中文 | 图标 | 浅色底色 | 浅色文字／图标 | 深色底色 | 深色文字／图标 |
| --- | --- | --- | --- | --- | --- | --- |
| Plugin | 插件 | 现有拼图 | #EDE5FB | #7351B5 | #3C3055 | #CDB4F6 |
| Extension Point | 扩展点 | 单个虚线方框 | #D9F1F3 | #007B8A | #173F45 | #71D4E2 |
| Contribution | 扩展实现 | 单个实心方块 | #E1F0E4 | #39784B | #293F2F | #99D5A4 |
| Operation | 操作 | f(x) | #FFF0DC | #A85D16 | #49351F | #F4BD82 |

首页以“后端 / Backend”显示绿色徽章，不显示扩展点或扩展实现术语；来源插件用紫色“插件 / Plugin”徽章。扩展点等类型留待详情页使用。鲜艳状态卡内两主题共用中性半透明底：浅色白色45%，深色#202020 35%；1dp外描边及段间分割线为浅色#25252B 15%、深色#EEEEF2 20%。名称使用相同RGB且100%不透明，类型文字与图标用上表前景色且100%不透明，不给整个徽章设置alpha。Badge接收可选border/divider，不识别业务类型。首页实心方框使用圆角；未来详情的虚线方框亦须圆角。Miuix徽章通过通用glass参数选择现有drawBackdrop/vibrancy/blur/lens，跟随LocalEnableBlur及运行时支持；关闭、不支持或无backdrop时仍使用中性底。状态卡复用现有LayerBackdrop，仅录制底色和装饰图标，并通过既有LocalPageBackdrop向footer提供，排除徽章及标题正文以避免自采样；文字与图标在玻璃之上保持原始不透明度。Material始终使用中性底，不新增设置或玻璃管理层。字号使用辅助小字 token，单行约 20dp 高，图标 12dp，左右内边距 6dp、上下 2dp；不把身份标签做成按钮大小。徽章不创建实例或改变绑定；首页不单独挂点击动作，点击仍归状态卡。其余两类供需要展示对应类型的页面复用，本批不扩展其它页面。

## 插件详情：保留上游自述／版本，仅接信息

从插件卡片进入正常二级页面；返回恢复插件列表位置，无主导航栏。顶部直接使用插件名，沿 ModuleRepoDetail 大标题折叠，不再叠加“插件详情”标题和概览大卡。三标签可点击切换／横向翻页，分别保存阅读位置；返回只退出详情，不把翻过的标签逐个压入导航栈。页面始终绑定同一精确安装 key，标签切换不重新准备插件。

| 标签 | 内容与真实来源 | 动作与边界 |
|---|---|---|
| 自述（默认） | 保留上游 README 富文本正文、base URL／相对链接、正文滚动与加载、失败重试、无自述、缓存提示等状态。现有 description 仅属于信息页，不替代 README；不删除原渲染组件及能力。 | 原“打开”／Action 在详情共用的紧凑底部操作区，只在实际贡献存在时显示；一个直达、多个菜单，停用沿原提示，Action 只选定义并转执行页。没有操作不留按钮占位。 |
| 版本 | 保留上游 release 名称／tag／版本／发布时间、变更正文、附件名称／大小／摘要、不可变标识、发行页／证明链接及下载／安装状态与动作。不是本地已安装版本导航；本地 Long versionCode 与精确材料身份不能被上游 Int 或 tag 身份替换。 | 保留原页面的动作表达及回调边界；实际下载／安装必须沿既有仓库与安装助理，不复制上游 KernelSU 的安装命令、脚本运行或下载管理。数据或回调尚未接线时如实显示未接入／不可操作，不假装没有发行、加载失败或已是最新。 |
| 信息 | 上游 InfoPage 的分组信息行：ID、完整包标识、名称、作者、版本名、版本号、平台、可选更新地址；能力、运行环境及技术身份按下文披露。 | 完整包标识可复制，长值换行；不把信息都放入等权大卡，也不显示原始对象转储。缺少可选更新地址就不留空行。 |

**身份与操作**：自述只显示正文；底部操作区随三个标签共用，不因切页丢失入口，无实际操作时完全隐藏。信息字段在信息页集中展示，名称在标题中承担导航识别，不另做重复概览。版本页是上游发行信息，信息页版本是当前精确安装字段，不混成同一个数据源。精确安装撤出后显示不可用并允许返回，不自动跳同名新版。

**本轮接线边界**：当前 PluginRepositoryReleaseUi 不含 readmeHtml/baseUrl/changelog/releases 元数据，仓库详情安装入口也仍为显式 deferred；完整上游页面能力不得因此裁剪。保留其页面／渲染／状态／动作入口与现有通用组件，尚未接入的真实网络沿原 HostNetwork TODO，不新建管理层。本轮只将信息页绑定现有 ManagedPluginUi 与 PluginContextUi；上游数据源尚未接通不冒充本批完成。安装和冲突已写草稿保持暂停、不作为本批验证目标；后续接线仍从原 owner 延伸。

**保留上游能力的实现边界**：固定版本的 ReadmePage／ReleasesPage、detail status／缓存提示、附件及链接行按原两主题保留在页面层；通用 NativeDocument、DocumentContent／Image／Inline／Syntax／Table 渲染组件及必要依赖按原来源移入 component，保留现有 GithubMarkdown，不将 WebView renderer 冒称本次上游原生实现。只做包名、资源、主题、平台与回调适配，不重写文档解析算法。Android 专属图片解码留 Android source set，现有共享 UI／JVM 编译边界保持；未知平台能力不得标已验证。上游 ksuApp、RegistryUrls、verifiedDownloads、独立下载 job 与 KernelSU 安装／脚本命令不移入本地管理链，图片／下载等实际联网仍归已有暂缓策略与未来既有网络接线。纯展示输入可以表达全部原状态和回调，但不能生成假 README、发行数据或下载资格。当前真正连接的数据仅信息页 manifest／Context。新增渲染代码的来源、许可和依赖随产物保留；既有组件不清理。

**信息页的披露**：

- “提供的功能”展开原静态 Operation／contribution 声明，不为名称构造业务对象；空集合不造空组。
- “运行环境”默认显示真实“尚未准备”或已捕获环境概况；展开仅现有 PluginContextUi 的 domain、UID、module、locale。不将 Host 进程或当前新环境冒充原捕获环境，不展示私有路径／用户数据。
- “技术信息”容纳精确安装身份、模块清单等；组件承担展开内容的圆角、背景和缩进。保留原回调和可复制信息，不新增初始化／刷新运行环境命令。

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

“运行环境”组沿上述披露范围，只展示已有精确 Context 的 domain、UID、module、locale；domain 是 Host 范围标识，不充当执行域。仅有静态信息时明确“尚未准备运行环境”，不为看详情创建 AttackSession、不枚举业务实例、不触发冲突。精确安装身份和模块清单放入“技术信息”，不将它们称为全部依赖的运行时绑定图。Settings／Storage 正文、用户文件、密钥不展示；调试摘要放展开项，不默认显示内部图或路径。不新增服务发现或探活，也不新增隔离域 Tab。

<a id="tool-ui"></a>

## 工具／设置页面

一个MULTIPLE的PluginUi扩展点即可覆盖任意Compose页面；工具、设置由作者命名，不新增两套注册框架。作者只用既有@Contribution、构造注入PluginContext、title及Content。一个入口直达，多个入口用“打开”菜单选择；未实现完全不出现按钮。

先查静态声明，再在用户点击后经原精确capture／factory准备UI入口。新增“本次入口”参数复用原prepare，不修改持久化Attack caller，不要求先选Attack。需要Operation选择时走已有Host选择页，选择取消即取消本次打开，不阻塞其他插件。

页面owner随现有导航条目保存选中实例与捕获材料；重组／配置重建复用，退出只结束Compose effect并释放本页引用。已被普通对象持有的Context／Operation／资源仍按原冻结规则继续有效；更新／停用／撤出不令旧页或对象重新选当前版本。进程死亡不承诺恢复旧JVM对象；重开缺失的精确入口显示不可用。SDK和真实Diagnose新增一个工具页、一个设置页验证，不建示例工程。

<a id="installation"></a>

## 统一安装助理（已批准，原位接线已实现）

用户裁定：替换／更新前必须预解析依赖、提示兼容性影响及 Operation／contract 变更，复用现有 Host 判定，不另建解析器。本轮只更新正式设计、Beads、预览和审查，不修改生产代码。插件安装要有页面／弹窗；安装同包名时提示升级、降级、替换或同时保留；APK 升级后首次启动安装内置插件也走同一个助理。默认启用全部 bundled 插件。此节替代“启动直接导入后启用”的未实施细化；新需求不撤回已验证的页面／运行 owner 行为。

- **同一入口**：文件选择、仓库已下载产物及 APK 内置材料进入原 AppContainer 的安装流程，页面只呈现候选和用户选择。复用既有 archive 暂存／plugin.conf 读取／精确摘要校验／installDistribution／replaceFeatureInstallation，不新增 InstallManager 或另一条 installer。预览候选不能提前发布、撤出旧版或执行业务 factory。
- **页面**：优先用正常子页承载多插件批次，单项也用同一内容；名称、完整包标识、当前与待安装版本默认可见。无旧版显示“安装”；有旧版显示本次为“升级”“降级”或“替换同版本”，并可改选“同时保留”。存在多个旧版本时先明确本次要替换的精确安装，不能默认取第一个、批量撤出全部。相同精确材料显示“已安装”，不伪造一次升级。底部先显示“检查安装影响”，检查完成后统一确认，逐项给出结果；批次不是全有或全无事务，某项失败不得宣称全部成功。
- **身份与比较**：“同包名”按原 group:artifact 识别，平台／variant 仍参与实际替换资格；展示名不用于匹配。安装助理与仓库统一按 manifest 必填 Long 型 versionCode 判定升降，相等且内容不同为同版本替换；versionName 只展示，不参与判定。同名不同平台不能静默替换。包内包含多个 Feature 时必须披露实际影响，不能按文件名猜主插件或暗中替换随包依赖。
- **提交**：升级／降级／替换沿原精确替换命令，继承被替换安装的启停状态；同时保留不撤出旧安装。bundled 新安装默认启用，默认 App 使用范围随已确认安装接线；不自动选择 Attack 或兼容 Operation。已有捕获图、普通对象、资源与 native 材料不随替换重选。确认时重新核对展示的精确旧版仍存在，变化后返回更新候选，不能偷偷换目标。
- **APK 内置来源**：首次安装和 APK 升级后的待安装内置材料共用上述助理，集中展示多个条目，不连续弹出多个独立确认。相同已安装材料不重复询问；用户已关闭的安装不因重启重开，已撤出的同一材料不被静默恢复。取消／稍后不影响已有插件使用；新候选尚未确认时不参与 Action／准备候选。内置发现不取代用户确认的同包名安装选择。

**已批准的接线细化（2026-12-30 用户批准完整设计；实现与验证状态见 Beads gl-75t.8）：**

1. **发现与提示**：原 `AndroidPluginHostBootstrap.importBundled` 的启动消费者改为发现待处理材料；手动文件入口也先准备候选。复用原归档暂存对象持有确认期间的精确 bytes，原安装内容解析拆出同源的只读准备入口，不复制 plugin.conf 解码器。确认前取消释放本次暂存引用；确认后的提交由原 AppContainer 持有，离页不丢弃已接受命令，显式取消沿原取消机制收尾后才释放材料；进程死亡后重新打开来源，不新增持久安装会话或恢复账本。APK 首次启动／升级发现待安装项时显示助理，用户可“稍后”；插件页菜单保留“安装内置插件”入口。仅在已有 UI Preferences 中记录已展示的 APK versionCode，含义只是不重复自动弹窗，不是安装成功证明；实际已安装与撤出状态始终查询原 PluginManager。新 APK 再发现，材料完全相同则无需弹窗。已撤出的材料不默认勾选恢复，用户在助理显式选择安装才能恢复。
2. **新安装与并存**：每项显示“安装后启用”；bundled 新安装默认勾选，普通文件安装保留原默认未启用，用户可更改。替换默认沿用旧项启停；同时保留的新项沿同来源默认值，旧项保持原状。已确认的新装／并存项加入默认 App 使用范围，是否成为新准备候选仍由原 enabled/withdrawn 交集决定。并存不自动决定任何 Operation 冲突，仍在实际入口准备时走既有 Host 选择。
3. **默认域**：确认第一批安装时在原管理锁内创建缺失的 `default-app-uid`，executionDomain 为 APP_UID、caller 空。后续新装／并存只增加对应精确成员；替换仅当旧成员在默认域中时换成新成员，不因替换扩大已有独立范围。移除旧成员时，仅当持久 caller 引用该旧身份才将它置空；删除所有 caller 或 implementation 任一侧引用该旧身份的 StandardCallerSelection，覆盖 operation 与 extension-point，两侧及种类均不能遗漏；同时移除键属于该旧身份的版本专属 configuration。其它 caller、选择及配置保持原状，不能按名字把旧精确引用迁到新材料。用户需为新版重新选择入口／配置；不删除插件的 Settings／Storage／Resource 数据，不新增数据迁移。替换不自动切换当前已捕获的 session，当前运行继续旧材料；下一次明确选取才准备新版。其它独立域不由此修改，旧域引用撤出版本时按现有不可用结果呈现，不偷偷扩大其可见范围。
4. **提交结果**：复用既有管理锁、启停文件和域 revision 检查；不声称锁等于跨文件崩溃事务。内容安装、启停或默认域任一阶段失败，界面从权威存储重读并明确“未完成”及已完成部分，不报告成功或回滚用户数据。对同一候选再次确认时，精确已安装内容不重复发布，但允许完成尚缺的启停／默认域接线；自动启动不会把这种补齐变成重新开启用户已关闭的项。无需新增失败恢复管理层。
5. **多插件归档**：归档内全部 Feature 都披露，允许按既有 SDK 合同选择子集；每个选中的同包名项可独立指定旧安装或同时保留。上一版“必须整包安装”的作者建议撤回：当前安装器一次暴露包内全部 release 的实现不能成为新的用户限制。原安装命令需按已确认精确集合处理安装可见性、替换、启用与撤出恢复，物理归档为共享依赖保存的材料不等于每个 Feature 都被用户安装。未选项不得因 `installDistribution` 当前恢复全部 withdrawn 的副作用重新出现；已撤出项必须显式选择恢复。具体接线复用现有 FeatureManagementState.withdrawn 与原管理锁，不在 origin.json 或另一文件再加安装成员清单。物理 distribution inventory 仍列材料，用户可用列表、可访问插件与准备候选继续使用原逻辑启停／withdrawn 过滤。确认前只暂存并解析，取消不写管理状态；确认提交新归档时，先在原管理记录中将该归档全部新成员加入 withdrawn 并从 enabled 移除，保持两者不相交，再发布物理材料，发布成功后仅恢复用户选中的精确成员并按选项启用。这样进程在发布与后续更新之间结束时，未选项也不会短暂变成可用插件；不新增恢复账本。相同归档后续安装另一子集时，原已安装及已撤出而未选的成员保持原状，只处理本次选中成员；不以本次子集覆盖此前已安装子集。旧归档没有新增格式字段，继续沿原 inventory 与管理记录解释。确认后失败按第4条回读实际结果，遗留材料保持不可用，可由原安装命令重试；物理回收沿已有能力与材料 owner 约束，不宣称本批新增或已具备自动回收，不通过事后回滚消除已发生事实。实现必须逐项核对管理列表、依赖候选、Context 可访问目录与回收消费者，不能只缩小返回列表或 enabled 集合冒充子集安装。

<a id="installation-impact"></a>

### 安装前依赖与兼容性检查

**本轮细化的上层决定**：在原安装助理确认前提供用户要求的依赖、Operation／contract 变更与影响说明；安装／替换及冻结权威仍归原 Host。上面五项范围、替换清理、部分提交及本节检查规则已随本轮完整设计获用户明确实施批准；批准不等于实现或验证完成。

**检查对象是本次操作的拟结果，不是孤立的新包。** AppContainer 持有原暂存材料、本次勾选、替换的精确旧安装、启用选项和检查结果。Manager 在原锁内读取已安装材料、全局 enabled／withdrawn、各持久域及其 revision／选择事实；在内存中按本次操作形成前后两个输入，提交前不写上述状态，不临时发布候选再撤销。新候选由同一个严格 plugin.conf／归档读取入口解析。替换、并存、勾选集合或安装后启用发生改变时，立即使旧结果不可确认，并重新检查本次整组选择；不是把每项各自通过就当成整批通过。

检查包括三个层次，结果不能互相替代：

1. **材料和平台依赖**：复用原精确模块依赖图、材料身份、Host API、平台／minimumApi／ABI 与 native 声明验证；检查 DTO、第三方依赖的精确来源和原 class-space 图，不按 Maven 版本名猜兼容，不联网下载、不自行修补图。必需且按原安装／目标准备规则不可缺的材料缺失、损坏或不支持目标平台时，阻止相应安装操作并给出原诊断；可选业务 Operation 缺失不是归档材料缺失。打包结构依赖按整个原归档校验，业务可见性按勾选集合检查，不能将未选 Feature 暗中启用以填补业务依赖。native 静态检查不等于动态链接或真机执行通过。
2. **公开声明差异**：以原合同种类＋ID、来源和 publication／callable 身份，对比选定旧版与候选的已解析声明。列出 Operation 与 extension-point contract 的新增／删除／变更，以及实现／contribution、适用域、cardinality、默认参数、可用 shape 的变化；DTO及外部类型来源变更显示原材料信息。有原 callable name/signature/descriptor 才显示方法差异，泛型／nullability 等只有实际元数据支持才说明；只有 shape 或材料摘要变化时显示“合同结构／类型来源已变更，具体差异暂无法展开”，不发明字段明细或递归复制类型实现。改名若没有同源身份依据按删除＋新增显示，不猜对应关系。相同摘要只证明对应声明未变，不证明业务行为相同。
3. **对已安装使用者的影响**：沿现有按入口 Operation 引用事实、构造依赖、持久 caller-contract 选择和固定材料引用建立此次内存反向查询，交给原 StandardBindingPlan 的同一判定检查前后结果。检查使用者的新准备，不修改已有 runtime／对象。列出来源插件、入口／contract、使用范围、当前所选插件及更新后的结果；已存在且本次未改变的故障单独标注，不归咎于此次更新。新包自身的入口依赖和第三方兼容实现也在同一拟结果中检查，不能只审旧包的直接消费者。已知受影响关系按原引用递归检查并以精确身份去重；动态引用、未知 conditional、缺少入口事实等保留“无法确认”的覆盖缺口。目录差异可以列出所有公开变更，但未使用的 Operation 不因此成为必需依赖。

**作用范围**：默认 App 域按上面的拟安装／替换规则计算；其它已保存域不改成员，却仍要报告旧安装全局撤出对其下一次准备的影响。停用或尚未加入任何域的插件，其声明差异仍可查看，运行影响标“未检查：未启用／未加入使用范围”，不显示兼容。可选 Operation 缺失仅提示相应可选能力；SINGLE 多候选提示“需要选择插件”，MULTIPLE／resolveAll 保持原完整集合并提示贡献集合增减，不能强迫单选。并存不等于全兼容：原精确选择保持，新入口可能歧义，同一有效合同空间的 shape 冲突仍由原判定报告。两个不同包名但同 contract 的实现不会因名称不同漏查。

**原选择和材料边界**：替换后即使 API 兼容，原精确绑定指向已撤出的版本，也须显示“需要重新选择”；不将兼容结果偷偷转换成绑定迁移。调用者包自身记录的精确 DTO／依赖材料不能被清理 Host 选择替代或改指新版；按原材料复用规则判断其是否仍可取得，不能证明则明确不可用／无法确认。老对象和已经捕获的 Context、资源及 native 继续沿原 owner；提示只针对安装状态与后续准备，不承诺替换会终止旧运行或自动清理旧文件。

**结果与确认（本轮已批准的公开行为）**：

| 检查结果 | 面向用户的文案与动作 |
|---|---|
| 材料或包校验不通过 | “无法安装”，列缺少／不支持的具体依赖；该项不可确认，不能以风险确认绕过原校验。可取消该项、换材料或重新选择后检查。 |
| 已检查范围内无已知影响 | “未发现已知兼容性问题”，同时给出已检查范围和未检查数量；可确认安装，不写“全部兼容”。 |
| 可准备但选择／集合改变 | “安装后需要重新选择插件”或“可用贡献将变化”；显示实际受影响项，继续仍不自动改选。 |
| 已确定业务合同不兼容／所需业务 Operation 缺失 | “部分功能将不可用”；允许改为并存、返回或在影响汇总中明确“仍然替换／安装”。这只批准安装，不能绕过后续按入口准备的原拒绝规则，也不禁用无关功能。 |
| 事实不足或本机不能验证 | “有兼容性无法确认”；列缺口及范围，用户明确确认继续，不伪装绿色通过，不增加强制运行插件的门。 |

警告使用同一份提交确认汇总，不逐条风险勾选、不连续弹窗、不维护“永久忽略”策略。兼容性信息来自 Host 结果；页面仅呈现并让用户决定替换／并存，不在页面实现判定。若用户只改变显示主题，不失效业务检查。

### 完整页面与交互流程

**gl-75t.13 当前展示修订已批准，业务规则保持上文已批准合同。** 按上游 Install 的“选择项—条件选项—下一步”阅读顺序组织，删除上一版顶部概览卡／检查卡／字段卡叠加结构。一个候选的身份和选项组成一个连续区域，选项用原生行，不把每条字段独立装卡。 不增加持久步骤状态或新的助理管理器，阶段直接来自 `PluginInstallationUiState.phase`。来源仅在批次共同时显示一次；混合来源在各候选中显示，不隐去真实差异。

| 阶段 | 正文 | 主操作与返回 |
|---|---|---|
| 准备材料 | 保留标题与读取状态；失败用实际原因及原重试入口 | 沿原取消，尚无确认按钮。 |
| 选择安装内容 | 沿 Install 选项布局，每个候选先显示勾选、名称、包标识和新版本；选中才展开当前版本→新版本、替换目标／同时保留、安装后启用；未选项摘要仍可读。多旧版用原 SelectionField 明确精确目标；同名同版本时追加最短身份，不默选第一项。 | 底部“检查安装影响”；空选择不可检查。返回／稍后取消本次未提交选择，不影响已安装项。 |
| 检查中 | 保留所选摘要与检查状态，不将全页换成空白；控件暂不可修改 | 原取消可用，不伪造进度百分比。 |
| 检查完成 | 当前选择保持可见；在同一选项正文之后只给一个最重要结论，下方紧凑导航行：“安装影响”“Operation 与合同变更”“依赖变化”，数量来自原结果条目，不把逐合同检查条目数写成功能数；同时保留已检查范围／未知项。零变化不造大量空卡。 | 无材料错误才允许确认。有风险显示“仍然安装／替换”及实际影响，不写“全部兼容”。改任一选项即沿原逻辑使检查失效并回到“检查安装影响”。 |
| 材料不满足 | 明确“无法安装”和具体受阻项；其它已知信息可读 | 不提供风险绕过；取消受阻项或换材料后重查。 |
| 提交中 | 沿 Flash 的输出主体布局展示当前提交状态与逐项已完成事实；不复刻终端、不假造日志，沿原安装 owner | 只保留原取消安装能力；返回离页不冒充取消，也不撤销已接受命令。 |
| 完成／部分完成 | 名称＋每项结果；未完成项保留已发布／启用／加入范围的真实事实与展开原因，不能只写红色“失败”或“全部完成” | “完成”与原可用重试动作；重试沿现有命令核对已完成部分，不重造回滚／恢复机制。 |

检查详情仍是同一助理的普通子页，返回保留勾选／目标和有效检查。第一屏显示能决定是否继续的信息；逐合同 before/after、精确 key 和原始诊断放详情中，不隐藏已确定的不可用或未知结果。声明差异与影响不能混为一栏：声明删除但未被使用，不得显示整插件不可用。并存、降级、同版本替换和 APK 内置批次沿同一结构，按钮文案随真实 versionCode 关系改变。

**组件和删除边界**：复用 Page.bottomBar、BackTopBar、PluginInformationGroup 的 content/rows 槽、SelectionField 的嵌入模式、CheckListItem、ChoiceListItem、原生主题按钮和披露组件。删除原页尾散落按钮、重复来源／身份字符串、始终展开的技术行、错误使用独立卡片的嵌套容器；保留原 selections/check/results 及全部命令。若现有组件缺复合行或容器形状，只在现有组件加最小双主题能力，不另建整页 component 或流程框架。现有模型没有作者／描述的安装候选，不凭空新增预览的作者长简介；这些不影响确认就不在助理重复展示。

### 实现映射、复用边界与删除项

这是在原 Host 中扩展显式输入的演进方案，不是新 resolver。只展示声明差异不足以判实际 Class；先安装再检查会污染可见状态；另写静态兼容算法会与运行时分叉，因此均不采用。

| 原有事实／能力（已从当前源码核对） | 本项原位接通的差异（已实现；验证范围见 gl-75t.8） |
|---|---|
| PluginDistributionStorage.installArchive 内已共用 extract/readContent、归档核验和发布前 validate | 在原 owner 内把准备与发布分开，让原暂存对象存活到用户确认；复用同一读取器，不调用 install 来“试装”。当前安装会清扫 staging，需原位改为仅清理本次拥有的暂存，不能删另一份仍在预览的材料。 |
| Manager.captureStandardPreparation／standardPreparation 从已安装 inventory 和持久域捕获；已有 selectionManagementSnapshot | 原方法内部接入显式的前／后视图与暂存材料，不通过写临时域或改全局 inventory 来准备。前后输入共用既有平台／图／可见性规则，不形成另一套长期快照管理。 |
| PluginModuleRuntime、AndroidCallerPreparation 和 RuntimeSet.prepareCaller 已做精确类加载与生成 provider 元数据核对；StandardBindingPlan 负责 shape/default/Class、SINGLE/MULTIPLE和按入口诊断 | 从原准备链复用类型与元数据检查阶段，检查完成释放本次 loader／临时材料引用；不能借整段 openPreparedHost/openDataRuntime 创建数据目录、业务实例或 session。实际 Class 判定无法在当前平台完成则标未知，不能用shape字符串代替。生成 provider 元数据构造与类型加载不是业务试运行；不调用业务factory/create、PluginInfo、Compose、Attack、Container、native入口，不声称对任意插件字节码具备零副作用沙箱。 |
| PluginDeclarationCatalog 的 callable/signature、shape/defaultArguments、operationEntries.requests/unknown、contract与精确来源事实 | 在原安装结果投影中增加前后差异与按入口影响数据，未知字段保留未知。只增本次展示所需的内存比较／反向索引和必要结果类型；不新增SDK手写兼容声明、manifest格式或第二份依赖目录。 |
| AppContainer 原命令owner、原安装与替换命令、共享 component 双主题 | UI增加检查／查看详情／确认状态，沿原取消与提交机制；替换旧“选文件直接安装”和启动自动发布路径，最后消费者切换后删除原直装接线。Host判定、标准解析器、原冻结材料owner均保留。 |

已在原 `PluginDistributionStorage` 分开准备与发布，原 `PluginManager` 执行拟结果检查和确认前事实重核；Android 准备链复用同一元数据与绑定检查，未执行候选业务 factory。原 `AppContainer` 持有助理状态，文件和内置来源共用 component 页面，替换原直接安装与启动直接导入接线。网络行为仍为 TODO；已下载材料沿同一 Host 准备入口。已有测试的显式 bundled 导入辅助仍保留，不是生产直装入口。

**本批实施顺序**：原暂存准备与显式捕获输入 → 同源前后检查／差异投影 → 助理确认与原安装提交／状态重核 → 三来源接线及旧直装入口删除 → Diagnose本批必要验证。各步不能只完成展示就宣称安装前已判定；网络下载仍按本轮既定TODO边界，已下载入口不授权联网实施。

**验收增量（按改动面选择；实际执行与复用证据见 gl-75t.8）**：仅在真实 Diagnose 发行物与原安装链覆盖有实际判别力的反例：签名或默认参数变化命中实际引用入口，未使用方法不使全插件必需；可选缺失与必需缺失区分；同contract不同包名兼容实现及同名不同Class来源；并存保留旧选择但新入口歧义／shape冲突；非默认域引用旧安装后显示影响而不被改域；新旧自身依赖和多Feature子集的联合拟结果；缺元数据为未知、已有故障不伪报新增；确认前取消无发布／无业务factory及数据写入；预览后启停或域／材料变化使原结果失效；部分成功重试只处理剩余项。UI仅验证新增详情、操作改变后的重新检查、明确影响确认和双主题一致；复用已有冻结测试，只有改到材料准备所有权时补晚读取，不重复全部Operation／Container／native门。

两主题用 ui/component 组合相同页面与动作，不在页面重复安装业务。必要验证放真实 Diagnose：首次 bundled 安装可选择定义、同包名四种结果、取消无发布、APK 内置来源复用助理、重启不重置启停；复用原冻结证据，只有实际改到相关路径才增测。

<a id="run-home"></a>

## Action、执行页与首页共用状态

**默认入口**：用户已裁定默认启用所有 bundled 插件，实际安装及 APK 升级后的内置插件处理统一走[安装助理](#installation)，不再采用启动时直接导入再统一启用的方案。作者建议助理提交后接入原默认 App 域，首次建域时 caller 留空供用户选择；已有域仅在 caller 引用被替换旧身份时清空，其余保留；这部分新默认域行为已与上节完整细化一起获用户批准实施。已有启停、撤出选择和冻结运行不被启动重置。

后端页面沿[Composable name／description 目标与静态候选接线](../felix-connect-plugin-runtime/design.md#extension-info)：未构造候选读取包内静态名称／描述，已构造项在Host Composition中读取原实例的Composable本地化文本，空白回退原精确静态信息；不再后台求值或缓存Composable文本。原 SelectionField 未选择时标题为“选择后端”，选择后直接以本地化后端名为标题，不在正文重复后端名；下方先显示“来自插件：名称 · 版本名 (版本号)”，文字样式复用各主题插件卡片版本／作者层级，再显示同卡片描述样式的后端描述；Action 菜单与首页使用同源名称，不为文案构造全部后端。 后端配置直接由该AttackDefinition的Compose内容提供，删除独立配置选择器；共享合同见同一入口。

Action与“打开”是不同动作，卡片中共用紧凑的双主题按钮（播放／Code）；两个动作同时存在时仅显示图标，仅有一个时显示图标和“执行”／“打开”。Material保留上游紧凑胶囊比例，不改成正圆；名称始终保留为无障碍说明；Action长按快捷方式、单项直达及多项菜单保留，“打开”仍进入实际插件UI。Action菜单列本插件所有实际AttackDefinition，单项直达执行页。执行页导航使用播放图标。首页、执行、插件、设置导航统一未选中空心、选中实心；Material/Miuix底栏、悬浮底栏和侧栏沿同一选中状态使用成对图标，不以变色代替形态切换。执行页顶部永久保留后端选择器（空态也可见）：未选时标题为“选择后端”，选中后标题直接为后端名；下方仅以“来自插件：”标明所属插件及版本，再显示描述，不重复后端名（包名仅详情页）；准备中不显示“正在准备所选后端”文字，只在插件内容位置显示原双主题加载指示，保留后端、载荷和收尾；正文顺序为选择后端及必要选择反馈→载荷→收尾→插件UI配置（执行内容转入运行弹窗），不能用UiProfile代替Definition。后端分别提供无参ConfigurationContent()和Content()：配置留执行页，执行内容放现有component Dialog，运行中不可收起，实际终态后保留结果并允许关闭；停止、布局与owner以[执行弹窗唯一合同](../felix-connect-plugin-runtime/design.md#attack-dialog)为准，已原位接通，受影响验证见 `gl-luo.12`。业务状态由同一后端实例持有，Host负责通用运行状态和错误；删除AttackUiScope；删除独立AttackUiProfile贡献、匹配与第二选择，不再以隐藏单项选择器代替收口。Miuix执行页复用现有顶栏回弹和边界反馈，避免叠加第二套overscroll；固定Run的背景只覆盖按钮区域，导航避让空间不着色。执行域App UID／Shizuku及原选择入口不变。首页“后端需要配置”仅表达后端自身报告的业务配置状态，不由缺失UI推断；无自定义Compose内容仍可使用Host状态、日志和执行入口。

运行操作区固定在执行页底部、主导航栏上方，不属于配置／结果正文的滚动容器。两主题使用同一 component 动作栏及原 controller；正文可滚动到末尾且不被动作栏遮挡。底部避让复用外层传入的导航占用高度，不另写一份导航栏高度，也不新增运行／取消业务。

`AppContainer`原位持有当前准备handle与选择状态，经`UiCompositionOwner`投影给首页和执行页；移走执行panel组合内关闭handle的责任，不新增RunManager。卡片Action和执行选择器调用同一个精确select命令，成功后MainScreenViewModel选执行页。选择失败留原选择与实际错误，不能导航成功但仍选旧定义。Running时唯一owner原子拒绝切换并提示“结束后再切换”，不自动取消、不排队；离开执行页不结束运行。Idle切换先保留旧handle/definition及配置，再沿原准备链构造候选；失败、取消、需用户选择时旧项继续有效。新准备成功后，在现有owner中与运行启动共用同一提交裁定点，重核旧owner身份、请求代次和运行状态；仅仍可切换才提交新选择，然后释放旧准备引用。准备期间旧项已Running或请求过期时，不替换或关闭它，只释放本次未交付准备引用并报告Busy/已过期。候选准备不提前持久化覆盖当前caller；确需持久化的选择只在该成功提交边界写入。旧普通对象不强制失效。

首页大状态卡保留：Material 与 Miuix 均使用文字区及右下 110dp 偏移装饰大图标布局，各自使用主题颜色和文字 token；不可用仍使用禁止图标，不使用感叹号。状态标题、说明和点击进入执行页不变。卡片内的当前后端／来源插件文字改为两枚本地 component 分段 Badge：左段为固定类型图标和“后端”／“插件”，右段为各自本地化名称。同名也保留类型区分；窄屏或长名称自然换行，不截掉身份，不使用远程图片，不增加点击动作或构造实例。未选后端时不生成虚假身份徽章；下方是设备信息（处理器、设备、Android／内核）。状态权威目标为同一个已选AttackDefinition实例的只读状态流：后端自己随配置和资源选择报告Available/Unavailable及本地化说明；删除AttackSession/open的合同以felix-connect-plugin-runtime/design.md的“后端实例统一”为准（尚未实施）；插件可给自己的本地化标题／说明。Host只提供未选择、正在准备、准备失败的外层状态，不能把Host Ready、GKI、已授权或库加载成功当受支持。状态不隐含自动执行，也不成为第二套执行准入规则。

不在首页另构造后端，不执行探测攻击，不定时轮询；两页订阅同一owner及definition。未报告显示“状态未知”，不是默认受支持。错误标题和图标使用相同语义映射但双主题各自绘制。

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

**gl-75t.13 的设计与实施证据边界**：设计审查与预览已完成，用户现已批准实施；只运行必要构建与受影响页面的 AVD 验证。旧版 AVD 功能证据不代表本轮结构获视觉认可。预览必须可区分真实 manifest／声明和假设安装结果、兼容关系；不能把模拟结果写成 Host 资格。作者及独立审查实际查看两主题，不仅检查 DOM 文本。后续实施只验证被替换页面：

- 详情自述／版本／信息的实际层级、独立滚动位置；无图标、长标识、尚无 Context 的字段正常显示，有入口走原回调。只验证新增标签／导航展示差异，不重复执行已通过的 Action 业务资格。
- 助理代表性子集／替换目标变化使检查失效；材料硬阻断与允许确认的业务风险不同；部分完成显示原权威事实、重试不假装回滚。复用原 Host 检查证据，不重新跑依赖／冻结全套。
- 冲突用不同 contract 候选集合、有效已有选择与待选混合场景：局部返回取消、完成回填、总览统一保存，候选失效走原刷新；不可将同名不同 publication 合并或把 MULTIPLE 改为单选。
- 同一批受影响页面核对不透明背景、外组圆角、内部按压裁剪、字段换行、同级文字起始线、固定底栏避让和返回位置。已通过且未改动的行为不重复测试。


| 结果 | 能区分错误接线的最小真实检查 |
|---|---|
| 列表反馈 | Diagnose快速开关最终与Host一致、不灰整页、不改变行位置；失败回到真实状态；卸载移出可用列表，已有冻结证据仅在影响时补测 |
| 菜单／刷新 | A301SO或用户指定的AVD确认三项互斥排序与锚点，短拉即可见反馈；只改topAppBar接线不能直接记小点时序PASS |
| 详情 | 无作者不显示域名作作者；完整ID／版本名／版本号分列；无Context仍可看静态资料；语言切换不改变身份 |
| Action／执行 | 同一插件两个真实Attack贡献，菜单选B后执行页显示B，选择器仍可换A；Running切换不取消run，离开页面再回仍原运行 |
| 运行切换 | 新入口准备失败／取消保持旧session和配置；准备期间旧项启动时，新结果不得替换或关闭它 |
| 首页 | 同一session从Unavailable→Available，首页与执行页一致；具体原因显示后端本地化title/description，不再定义MissingConfiguration；未选择/准备等Host状态不冒充后端状态；SoC真实来源可追溯 |
| PluginUi | 无Attack也可打开；两Compose入口完整显示；上下文／配置读写沿原链；更新后旧页晚访问仍原材料，返回不全体失效 |
| 安装前检查 | 按[本节增量验收](#installation-impact)验证拟结果、实际引用影响、未知与风险确认、状态失效；仅在真实Diagnose安装链验证，不以预览代证 |
| 仓库 | 无服务器可呈现未配置；固定响应经原catalog验证与ticket安装／更新，失败取消只影响该项；不新造资格工程 |
| 联网出口（本轮） | 接口／控制器可接线；插件和本体更新不请求网络且返回无更新；上传不会伪报成功，保存／分享保留；真实 HTTP 行为明确为后续 TODO |
| 双主题／设置 | 两主题动作和状态一致；未接线设置不出现；只测新增交互，不重跑已过基础Operation／Container／native门 |

此前页面批次与本轮完整安装助理均已获用户实施批准；批准及验证记录见 gl-75t.8。按实际获准改动运行必要构建与设备验证，测试用途只进真实Diagnose。用户已明确本批不依赖物理硬件的UI与运行owner验证可使用AVD，不因A301SO锁屏停止推进；这不替代攻击关键路径的物理设备证据。

## 来源

- KernelSU仓库与缓存：[ModuleRepoRepositoryImpl](https://github.com/tiann/KernelSU/blob/747fc27a73651f152578496f953ee0efb6787919/manager/app/src/main/java/me/weishu/kernelsu/data/repository/ModuleRepoRepositoryImpl.kt)；独立updateJson检查：[ModuleRepositoryImpl](https://github.com/tiann/KernelSU/blob/747fc27a73651f152578496f953ee0efb6787919/manager/app/src/main/java/me/weishu/kernelsu/data/repository/ModuleRepositoryImpl.kt)。当前官方同时有两条路径，本项目复用已有catalog一条链。
- KernelSU官方模块信息和更新声明：[Module guide](https://kernelsu.org/guide/module.html)。
- KernelSU页面来源锁定：[tiann/KernelSU@747fc27a](https://github.com/tiann/KernelSU/tree/747fc27a73651f152578496f953ee0efb6787919/manager)。仓库／updateJson是参考，不声称项目兼容该协议。
- Miuix当前核对：[v0.9.5-rc07](https://github.com/compose-miuix-ui/miuix/releases/tag/v0.9.5-rc07)。实际图标映射和刷新时序核对缓存同版本源码；预览不等于Compose像素或时序验收。

- 共用客户端依据：[OkHttp Calls](https://square.github.io/okhttp/features/calls/)；本体来源合同：[GitHub latest release](https://docs.github.com/en/rest/releases/releases#get-the-latest-release)。项目现有DisabledAppUpdateAdapter未联网，ReportTransfer.android仅ACTION_SEND，均不算新能力完成。

- gl-75t.13 固定 vendor 对照：[Install Miuix](https://github.com/tiann/KernelSU/blob/747fc27a73651f152578496f953ee0efb6787919/manager/app/src/main/java/me/weishu/kernelsu/ui/screen/install/InstallMiuix.kt)、[Settings Material](https://github.com/tiann/KernelSU/blob/747fc27a73651f152578496f953ee0efb6787919/manager/app/src/main/java/me/weishu/kernelsu/ui/screen/settings/SettingsMaterial.kt)、[ModuleRepo Miuix](https://github.com/tiann/KernelSU/blob/747fc27a73651f152578496f953ee0efb6787919/manager/app/src/main/java/me/weishu/kernelsu/ui/screen/modulerepo/ModuleRepoMiuix.kt)。借用页面组织与原生组件，不引入其不同的安装／选择业务。

- gl-75t.13 本轮结构依据（同一固定 SHA）：[ModuleRepo Material](https://github.com/tiann/KernelSU/blob/747fc27a73651f152578496f953ee0efb6787919/manager/app/src/main/java/me/weishu/kernelsu/ui/screen/modulerepo/ModuleRepoMaterial.kt#L481)、[ModuleRepo Miuix](https://github.com/tiann/KernelSU/blob/747fc27a73651f152578496f953ee0efb6787919/manager/app/src/main/java/me/weishu/kernelsu/ui/screen/modulerepo/ModuleRepoMiuix.kt#L1150)、[Install Material](https://github.com/tiann/KernelSU/blob/747fc27a73651f152578496f953ee0efb6787919/manager/app/src/main/java/me/weishu/kernelsu/ui/screen/install/InstallMaterial.kt)、[Flash Miuix](https://github.com/tiann/KernelSU/blob/747fc27a73651f152578496f953ee0efb6787919/manager/app/src/main/java/me/weishu/kernelsu/ui/screen/flash/FlashMiuix.kt)、[Template Material](https://github.com/tiann/KernelSU/blob/747fc27a73651f152578496f953ee0efb6787919/manager/app/src/main/java/me/weishu/kernelsu/ui/screen/template/TemplateMaterial.kt#L185)、[TemplateConfig Material](https://github.com/tiann/KernelSU/blob/747fc27a73651f152578496f953ee0efb6787919/manager/app/src/main/java/me/weishu/kernelsu/ui/component/profile/TemplateConfigMaterial.kt#L53)、[TemplateConfig Miuix](https://github.com/tiann/KernelSU/blob/747fc27a73651f152578496f953ee0efb6787919/manager/app/src/main/java/me/weishu/kernelsu/ui/component/profile/TemplateConfigMiuix.kt)。

### 版本展示（用户补充）

详情页保留版本名、Long版本号独立字段；其他位置统一为 `versionName (versionCode)`，包括插件卡片、后端候选、安装比较、实现选择与仓库条目。版本号来自对应精确插件材料或下载ticket，不把release字符串当数字版本号；已不可用且缺少展示元数据的旧引用用 `—` 标记缺值，不伪造0。三个真实bundled插件与App共用根构建读取的Git提交数；这是仓库惯例及SDK作者推荐，不是SDK依赖Git或特定构建系统的合同。发布构建使用完整、未回退的发布分支历史。安装助理及冲突页本轮仅统一版本文本，原暂停的重设计不恢复。
