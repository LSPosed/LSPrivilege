# UI 设计实践与审查判据

本文为 LSPrivilege 的 UI 实践入口，细化既有用户要求；流程与权限仍以 [AGENTS](../../AGENTS.md) 和原工程规范为准。通用原则用于判断取舍，不是要求每页堆齐所有控件、状态或测试的清单。具体页面的已批准交互仍在对应 OpenSpec 中维护。

## 先确定用户任务和页面结构

- 说明用户来到页面要做什么、从哪里进入、完成后去哪里，以及主操作需要哪些信息。默认页面围绕这些信息组织，而不是照着后端 DTO 列字段。
- 明确导航层级：页面、详情页、选择页、弹窗各有用途。按当前任务选择承载方式，不因已有某个容器就硬塞，也不为概念完整新增 tab。
- 数据来自真实 manifest、Context、Host 状态或明确的用户输入；缺少的业务分类、功能解释不能由设计者编造。示例数据标明示例，不混同真实能力。
- 先看现有同类页面和 component。参考 KernelSU 时区分上游已有设计与本地新增适配；保留有意义的布局关系，不擅自重写未在本次范围内的上游设计。

## 通用设计原则的落点

| 原则 | 设计／审查时实际要判断的事 |
| --- | --- |
| 视觉层级 | 标题、对象身份、当前状态、辅助说明和主操作是否一眼可区分；是否每段文字、每张卡片都同样抢眼。 |
| 接近与分组 | 同一对象或同一步骤的信息是否靠近；跨组关系是否由间距、容器或分隔表达，避免重复嵌套卡片。 |
| 对齐与节奏 | 文字基线、左右边界、图标和点击区是否有一致关系；间距是否服务分组，而不是用空 Row、Spacer 或多层 padding 补洞。 |
| 一致性 | 同类动作的名称、位置、反馈和组件是否一致；两个主题保持相同功能和交互语义，不要求像素相同。 |
| 渐进披露 | 默认只展示当前决策所需信息；技术详情按需展开，但不能把关键风险、选中对象或操作结果藏起来。 |
| 识别优于回忆 | 用户是否必须记住上一页的版本、名称或选择才能完成比较；返回后是否保留当前工作。 |
| 用户语言 | 文案是否表达对象、动作与结果；是否把枚举、类名、统计单位或调试原因直接当用户说明。 |
| 状态可见 | 操作是否及时反馈；加载、空结果、未配置、失败和成功是否被区分；单项更新是否无故闪烁、重排或刷新整页。 |
| 用户控制 | 返回、取消和失败后的实际结果是否可理解；是否把离开页面等同于取消后台操作，或让取消承诺超出实际能力。 |
| 错误预防与操作成本 | 合理默认是否减少重复选择；真正影响决策的变化是否提前说明；是否增加无意义确认框、警告和必填项。 |
| 可访问性 | 对比度、触控目标、焦点顺序和读屏名称是否沿平台／组件规范；不只靠颜色或图标表达状态；字号放大后仍能完成操作。 |
| 内容适应性 | 长包名、不同语言、数量增加、小屏和窗口变化是否仍可读可操作；截断时能否按需看完整身份，而不是靠缩小字号维持布局。 |

间距使用现有组件和主题惯例，并根据同组／跨组关系安排。统一所有 padding 为一个值与逐处任意调数都不能保证自洽；不为本次页面另造一套 spacing DSL 或设计系统。使用现成组件也不自动证明整页层级和密度合理。

## 项目中的组件、文案与接线边界

- Host 页面和业务组合仍在 `shared` 的 `ui/screen/` 等页面目录，跨 Host／插件的通用组件、kit 和主题位于 `plugin-devel/ui-api` 的 `org.lsposed.lsprivilege.plugin.ui`。页面组合公共 `component/`；缺少通用能力时在该处提供 Material/Miuix 封装，不把整页包装成通用组件。业务判定和状态归原控制器／Host，页面不重复实现。
- 字体、字号、字重和颜色使用现有主题的语义样式；不能为了突出所有内容而普遍加粗、放大。按现有主题使用标题、正文和次要说明。
- 主界面不输出 `LOCAL_USER` 等内部值。包名、版本、contract 名等确有识别用途的原始身份可以展示；不能为“通俗化”隐藏用户已要求保留的信息。
- 文案说清“是什么、发生了什么、现在能做什么”。例如“来自本地文件”“需要重新选择插件”；避免“caller / entry / contract records”“捕获材料 owner”等内部表达。技术名词确实帮助定位时放在适合的详情中，而不是一律禁用。
- 数量必须有用户能理解且不误导的单位，不能把调用记录数写成插件数或功能数。无法判断兼容性不写成安全，也不一概写成失败。
- 不把同一条长说明在卡片、摘要、警告和按钮前反复展示。主操作旁保留影响当前决定的简短说明，解释和具体变更放入详情。
- 动态本地化与静态信息来源按现有 PluginInfo／manifest 合同，不为 UI 新增插件作者维护机制。

<a id="dual-theme-references"></a>

## 创建 component 与使用 component 的双主题引用

固定版本参考：[Miuix skill](../../tools/engineering/skills/vendor/miuix/SKILL.md)、[Material 3 skill](../../tools/engineering/skills/vendor/material-3/SKILL.md)；上游、许可、导入范围与版本差异见 [SOURCES](../../tools/engineering/skills/vendor/SOURCES.md)。这些内容是设计与 API 参考，不覆盖项目权限、业务合同和原验证范围。

**新建或实质修改 component：两边都查，分别实现。** 先明确共享的输入、状态、动作、回调与无障碍语义，再分别选择 Miuix 与 Material 的原生组件和主题 token。两侧对相同状态提供相同功能，但尺寸、字重、形状、动效和视觉反馈按各自规范，不把两个设计系统的外观强行混成一套。只修笔误或不影响行为／外观的机械修改不重开组件设计。

| 本次问题 | Miuix 参考 | Material 3 参考 |
| --- | --- | --- |
| 组件选择、行、按钮、选中／禁用／加载状态 | [preferences](../../tools/engineering/skills/vendor/miuix/references/preferences.md)、[surfaces](../../tools/engineering/skills/vendor/miuix/references/surfaces.md) | [component catalog](../../tools/engineering/skills/vendor/material-3/references/component-catalog.md) |
| 主题、色彩、文字与形状 | [theme](../../tools/engineering/skills/vendor/miuix/references/theme.md)、[groups](../../tools/engineering/skills/vendor/miuix/references/groups.md) | [color](../../tools/engineering/skills/vendor/material-3/references/color-system.md)、[typography／shape](../../tools/engineering/skills/vendor/material-3/references/typography-and-shape.md)、[theming](../../tools/engineering/skills/vendor/material-3/references/theming-and-dynamic-color.md) |
| 分组、间距、滚动、安全区与自适应 | [layout](../../tools/engineering/skills/vendor/miuix/references/layout.md)、[groups](../../tools/engineering/skills/vendor/miuix/references/groups.md) | [layout／responsive](../../tools/engineering/skills/vendor/material-3/references/layout-and-responsive.md) |
| 弹层、导航、焦点和返回 | [overlays](../../tools/engineering/skills/vendor/miuix/references/overlays.md)、[navigation](../../tools/engineering/skills/vendor/miuix/references/navigation.md) | [navigation](../../tools/engineering/skills/vendor/material-3/references/navigation-patterns.md)、[component catalog](../../tools/engineering/skills/vendor/material-3/references/component-catalog.md) |

针对实际使用的 API 核对项目解析版本和 source set；版本不支持时优先复用现有双主题封装或可用组件表达同一功能。不能静默让一个主题缺失操作，也不能为让示例编译而自行升级依赖、增加框架或复制整套模板。确实需要改变已批准行为时沿原设计流程处理。

**页面使用已有 component：参考原则，不重做组件。** 按当前页面需要读两边有关信息层级、分组、布局、状态反馈、焦点和自适应的段落；保留上层组件已经提供的主题样式与交互，不在调用处再硬编码颜色、字号或补重复 padding。页面需要新通用能力时回到 component 层补齐，而不是绕过封装直接拼单主题控件。

审查时沿原交付说明所选两侧组件和必要差异即可，不新增映射账本。结合实际两主题效果核对共享动作／状态是否一致、各自 token／布局是否合理；不因上游长检查表而扩大测试范围，也不把其评分当作本项目的新门禁。

## component 使用约定：来源与本地组合经验

以下约定落实既有组件边界，不新增门禁或设计系统。区分三种依据，不能把本地归纳称为 KernelSU 官方规范。

- **上游库规则／实际 API**：Miuix 的 [groups](../../tools/engineering/skills/vendor/miuix/references/groups.md) 明确分开组标题、卡片和行，并计算父级内边距；Material 的 [组件参考](../../tools/engineering/skills/vendor/material-3/references/component-catalog.md) 区分 List 与 Card。以项目解析版本为准：Miuix 0.9.5-rc07 的 Scaffold 默认 surface，Card 默认 surfaceContainer；原生列表行自带内容边距，不能假设 ListItem 就是完整圆角卡片。
- **KernelSU 源码／提交证据**：固定引入版本 [SettingsMiuix](https://github.com/tiann/KernelSU/blob/747fc27a73651f152578496f953ee0efb6787919/manager/app/src/main/java/me/weishu/kernelsu/ui/screen/settings/SettingsMiuix.kt) 用 Card 承载 preference 行；[a81201f](https://github.com/tiann/KernelSU/commit/a81201f368c690da503d8bb8bde4a69d7605b8f3) 修圆角与点击层级，[68fc357](https://github.com/tiann/KernelSU/commit/68fc357f4fb377be6b135d9c4c8c0b62b706eb8b) 区分卡片外边距、内容内边距和末行留白，[5aea275](https://github.com/tiann/KernelSU/commit/5aea275e8ab1c58d87b86f453adf7edf37e5ad58) 成对修正容器与前景颜色。这些是具体实现证据，不是集中发布的组件使用规范。
- **本地组合经验**：以下职责来自本项目安装助理／详情页的实际问题及修正，适用于现有 component，不要求所有页面长成同一外观。

| 组件／层级 | 自己负责 | 调用方避免 |
| --- | --- | --- |
| Page | 不透明页面底色、顶部／底部区域；Miuix 页面使用 surface 与卡片 surfaceContainer 配对 | 用同色 background 抹平卡片层级，或给每张卡硬补描边 |
| PluginInformationGroup | 组标题、卡片形状／背景；普通 content 的内容边距；rows 槽不重复加水平内容边距 | 在 rows 外再加一层内容 padding，或把整页装进组组件 |
| PluginInformationContent | 混合行分组中的纯文本／说明内容边距 | 用任意 Spacer 或负 padding 抵消原生行缩进 |
| CheckListItem／ChoiceListItem | 行内部文字／控件排列、点击和原生内容边距；ChoiceListItem 在 grouped 用法下继承分组底色 | 当成独立卡片；没有摘要仍传空 supportingContent |
| SelectionField | 默认自带卡片；嵌入组的用法只画选择行与菜单 | 在已有组内再嵌套一个独立卡片 |
| PluginInformationDisclosure | 展开按钮语义与本层文字起始线；展开内容仍由相应内容组件负责 | 为追求同像素外观混用另一主题控件，或重复添加按钮的水平缩进 |

实际用例以 `PluginInstallationScreen` 的插件信息＋安装选项、检查结果导航组和 `PluginDetailsScreen` 为参照。检查最终文字起始线：页面边距＋组内容边距＋行自带边距是叠加关系；同级标签、正文、无前导图标的行文字应对齐。标题、字段标签、字段值、操作入口各保留语义层级，不能全靠相同字号区分。

视觉复核必须同时判断：外轮廓是否属于正确分组、卡片与页面是否有预期层级、点击反馈是否受圆角裁剪、首末项是否留白合理、空摘要是否占位、展开前后是否改变同级缩进。Material 卡内标题与 Miuix 卡外小标题可以不同；颜色融成一片、裸行漏容器、父子重复缩进不是正常主题差异。只核对本批受影响状态，不由此扩大测试矩阵。

<a id="page-conventions"></a>

## 页面使用惯例：上游做法与本地约束

下表是对 KernelSU 源码的归纳，不是上游发布的强制规范。本轮参考固定到 `388134249f2d48c55478b9531755d6c87ce60047`；不意味着本项目已同步该版本。上游页面是参照，已批准的本地交互决定取舍，不能为了外观接近而改变导航、业务状态或保存语义。

| 页面类型 | KernelSU 源码中的做法 | 本地采用边界 |
| --- | --- | --- |
| 首页／概览 | [Home](https://github.com/tiann/KernelSU/blob/388134249f2d48c55478b9531755d6c87ce60047/manager/app/src/main/java/me/weishu/kernelsu/ui/screen/home/HomeMiuix.kt) 用大状态区域、条件提示和设备信息形成层级，不把所有内容画成同等重要的条目 | 保留由 AttackDefinition 提供的实际状态、图标及处理器信息；不复制 KernelSU 的 root 状态语义，不因提示卡顺序不同就重排已定首页 |
| 对象管理列表 | [Module](https://github.com/tiann/KernelSU/blob/388134249f2d48c55478b9531755d6c87ce60047/manager/app/src/main/java/me/weishu/kernelsu/ui/screen/module/ModuleMiuix.kt) 将名称、版本／作者、说明及对象操作放在同一卡片；搜索、排序和安装属于页面级动作。[SuperUser](https://github.com/tiann/KernelSU/blob/388134249f2d48c55478b9531755d6c87ce60047/manager/app/src/main/java/me/weishu/kernelsu/ui/screen/superuser/SuperUserMaterial.kt) 则使用更密的条目，说明不是所有列表都需要独立大卡片 | 插件卡片点击进入详情；开关不整页 loading 或重排；只有实现 UI 才展示打开，Action 按实际 AttackDefinition 数量直接进入或选择。不能照搬上游卡片点击打开 WebUI／展开说明的行为 |
| 设置 | [Settings Material](https://github.com/tiann/KernelSU/blob/388134249f2d48c55478b9531755d6c87ce60047/manager/app/src/main/java/me/weishu/kernelsu/ui/screen/settings/SettingsMaterial.kt) 使用分段行，[Miuix](https://github.com/tiann/KernelSU/blob/388134249f2d48c55478b9531755d6c87ce60047/manager/app/src/main/java/me/weishu/kernelsu/ui/screen/settings/SettingsMiuix.kt) 用 Card 承载 preference；组负责轮廓，行负责内部布局 | 按相关性分组，标题确有区分用途才添加；沿用双主题 component，不把每个开关再套独立卡片，不恢复已删除的未接线设置 |
| 仓库与对象详情 | [ModuleRepo](https://github.com/tiann/KernelSU/blob/388134249f2d48c55478b9531755d6c87ce60047/manager/app/src/main/java/me/weishu/kernelsu/ui/screen/modulerepo/ModuleRepoMiuix.kt) 区分说明、版本发布和结构化信息；有内容时保留内容并提示刷新状态，空信息组不占位 | 按用户最新明确要求，插件详情沿 ModuleRepo 的自述／版本／信息标签结构；具体数据映射以 ui-followups/host-pages.md 为准，不用“缺 README”推翻页面结构，也不编造远端正文或发行历史。Context 技术信息按需展开。联网暂缓和无更新是既定范围，不能作为布局修复顺便接通 |
| 安装与编辑 | [Install](https://github.com/tiann/KernelSU/blob/388134249f2d48c55478b9531755d6c87ce60047/manager/app/src/main/java/me/weishu/kernelsu/ui/screen/install/InstallMiuix.kt) 按选择、可展开选项和下一步组织；上游下一步随内容滚动。[TemplateEditor](https://github.com/tiann/KernelSU/blob/388134249f2d48c55478b9531755d6c87ce60047/manager/app/src/main/java/me/weishu/kernelsu/ui/screen/templateeditor/TemplateEditorMiuix.kt) 将编辑内容和保存／删除动作分层 | 安装助理保留已定的预解析、变更提示和安装选择；不改确认时机。是否固定主按钮按本页任务决定，不能由上游一个页面推出所有页面都滚动或都固定 |
| 执行／输出 | [Flash](https://github.com/tiann/KernelSU/blob/388134249f2d48c55478b9531755d6c87ce60047/manager/app/src/main/java/me/weishu/kernelsu/ui/screen/flash/FlashMiuix.kt) 以输出为主体，阶段与后续操作分层，内容避让悬浮操作 | 本地执行页保留 AttackDefinition 选择器；Run 固定在内容下方、导航栏上方，不参与正文滚动。输出、设置和选择不因借鉴 Flash 而改成另一个运行流程 |
| 主题／关于 | [ColorPalette](https://github.com/tiann/KernelSU/blob/388134249f2d48c55478b9531755d6c87ce60047/manager/app/src/main/java/me/weishu/kernelsu/ui/screen/colorpalette/ColorPaletteScreenMiuix.kt) 先预览再配置；[About](https://github.com/tiann/KernelSU/blob/388134249f2d48c55478b9531755d6c87ce60047/manager/app/src/main/java/me/weishu/kernelsu/ui/screen/about/AboutMiuix.kt) 强调图标、名称与版本 | 主题页保留实际预览和已定设置；关于页可以有识别性留白，不将其密度标准套到插件管理页 |
| 冲突选择（本地设计） | 不声称 KernelSU 存在等价 Operation 冲突页 | 列表默认展示 contract 名和当前插件／待选择；包名、版本默认可见，进入候选页后选择，返回列表统一保存。签名与实现细节收起；确有同名同版本歧义时仍提供辨识信息。不新增隔离域 tab，不恢复一长串同时展开的单选框 |

**跨页面组合惯例。** 上游 `Screen` 通常负责取得状态、构造动作和选择主题，主题页面组织各自布局；本地继续复用控制器和共享语义，不在两套视觉实现中重复业务判定。页面私有的状态卡、条目留在页面附近，真正跨页面复用的能力才进入 component。页面底部留白从导航栏、系统栏和实际固定操作推导；标题栏滚动行为与正文使用同一连接。不同主题的 12／13／16 dp、标题内外位置及列表密度不要求机械统一。

**审查时的落点。** 先沿当前路由确认活跃页面，再按概览、列表、详情、设置、编辑、选择、输出逐类检查。分别记录已确认源码问题、需实际画面核实的风险、符合现有交互无需修改的部分；不能把源码检查写成全部页面视觉通过。修正优先复用现有分组、行、披露和按钮组件，保留控制器回调、选择状态、返回及提交时机，不为统一外观增加页面管理层。

## 用证据判断交付

对本次改动选择最能暴露问题的内容与状态：例如长名称、多候选、部分失败或大字体，而不是无差别跑所有主题／语言／尺寸组合。双主题涉及的共同功能和本次视觉差异都要核对，复用有效证据。

- **设计交付**：看得出页面层级、主次内容、进入／返回／确认流程；预览中假数据、未接线能力和推测明确区分。
- **实现交付**：实际页面与批准设计相符，结合截图或可见布局检查密度、对齐、遮挡和滚动；必要操作沿真实调用链验证。点击测试通过只证明其断言覆盖的交互，不能代替视觉审查。
- **结论范围**：分别说明结构／视觉观察、交互证据和未验证项；不以“使用 component”“编译通过”或一张静态截图概括整个 UI 已完成。

问题记录沿原任务与原审查位置，给出具体页面、状态、现象和影响。影响任务完成、错误理解、必要信息可见性或已批准视觉要求的缺陷应修；纯个人偏好的圆角、配色或间距变化不能另立阻断。没有相关新改动或新反例时，不重复审查已关闭内容。
