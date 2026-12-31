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

- 页面在 `ui/screen/` 等页面目录组合 `ui/component/`；缺少通用能力时在 component 提供 Material/Miuix 封装，不把整页包装成通用组件。业务判定和状态归原控制器／Host，页面不重复实现。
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

## 用证据判断交付

对本次改动选择最能暴露问题的内容与状态：例如长名称、多候选、部分失败或大字体，而不是无差别跑所有主题／语言／尺寸组合。双主题涉及的共同功能和本次视觉差异都要核对，复用有效证据。

- **设计交付**：看得出页面层级、主次内容、进入／返回／确认流程；预览中假数据、未接线能力和推测明确区分。
- **实现交付**：实际页面与批准设计相符，结合截图或可见布局检查密度、对齐、遮挡和滚动；必要操作沿真实调用链验证。点击测试通过只证明其断言覆盖的交互，不能代替视觉审查。
- **结论范围**：分别说明结构／视觉观察、交互证据和未验证项；不以“使用 component”“编译通过”或一张静态截图概括整个 UI 已完成。

问题记录沿原任务与原审查位置，给出具体页面、状态、现象和影响。影响任务完成、错误理解、必要信息可见性或已批准视觉要求的缺陷应修；纯个人偏好的圆角、配色或间距变化不能另立阻断。没有相关新改动或新反例时，不重复审查已关闭内容。
