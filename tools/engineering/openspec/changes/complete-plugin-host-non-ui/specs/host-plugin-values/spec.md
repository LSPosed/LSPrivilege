## ADDED Requirements

### Requirement: ResourceLibrary 在所有来源上保持同一事务语义

Host MUST 对 package read-only resource、user resource、Provider publish 和 external import 提供同一 query/ref/revision 视图；每个revision MUST保存exact Resource contract identity。create/update/delete MUST 在 metadata index 与物理对象间原子提交或留下可重放 recovery 记录。

#### Scenario: metadata 提交前进程死亡

- **WHEN** 新 user resource 的物理对象已固定而 index 尚未提交
- **THEN** recovery 将其识别为待提交或可回收对象
- **AND** 普通 query 不返回半提交 ResourceRef

### Requirement: external resource import 保留 provenance

Host MUST 固定外部输入及其声明的 source contract。同 contract 的结构化输入由框架直接解析；不同 contract 的转换必须由当前命令显式选择 source→target converter。输出必须能由框架解析为结构化 JSON 并映射到目标 ResourceType。成功事务 MUST 保留不可变原始source object并让target Resource revision的provenance引用它，同时记录source/target contract、digest、media type与适用的原始名称；原始输入与处理后内容的实际 bytes 相同时 MAY 共用同一物理对象；插件规范化或转换改变内容时 MUST 分别保留原始输入与实际输出，即使两者 contract 相同。Host不得从converter图自动推断路径。source admission、转换、target validation失败或取消均不得发布revision或改变当前Attack选择。

#### Scenario: 同 contract 的结构化输入无效

- **WHEN** 框架无法解析同 contract 的原始结构化输入
- **THEN** Host 不创建 revision
- **AND** 临时输入被回收或登记重试
- **AND** 当前 Attack preparation ref 不变

#### Scenario: 显式转换或目标映射失败

- **WHEN** 原始 source bytes 已经固定，而显式 converter、目标 JSON 解析或类型映射随后失败
- **THEN** Host不发布Resource revision
- **AND** 固定source object被回收或登记在同一持久恢复状态
- **AND** 当前Attack preparation ref不变

### Requirement: Resource provenance object graph 具有durable owner

Committed Resource revision MUST own its current content object and any retained original-source object through durable metadata refs. Update and copy-on-edit MUST preserve the original-source ref transitively. A copied revision MAY share the immutable source object but MUST own its new content object independently.

#### Scenario: copy后删除原converted resource

- **WHEN** converted Resource A被copy-on-edit为B，随后A被删除
- **THEN** B仍可读取current target bytes和original source bytes
- **AND** GC不得回收B共享的source provenance object

### Requirement: Resource object GC 与 recovery 跟随传递引用闭包

Delete and GC MUST NOT reclaim source or target objects while any committed revision, shared copy, durable recovery state or frozen/export snapshot references them. Recovery MUST compute the same transitive live-object closure. After explicit deletion of the last metadata ref and release of all leases, Host MAY reclaim both objects.

#### Scenario: 删除最后一个owner

- **WHEN** 引用同一source object的最后一个Resource metadata ref已显式删除且所有snapshot/export lease已释放
- **THEN** recovery或GC MAY回收该source object
- **AND** 不留下普通query可见的悬空provenance

### Requirement: 结构化 Resource 由框架直接处理

Host MUST 使用同一结构化 JSON 表示、字段 schema 与类型映射处理普通 Resource 读写及子集读取；不得要求插件提供 codec、canonical codec 或静态支持声明。自定义格式由插件显式处理或通过现有显式 converter 转换，不从媒体类型或发现顺序推测业务格式。

#### Scenario: 普通结构化读取

- **WHEN** caller 申请 contract 字段子集并提供必要 key
- **THEN** Host 按捕获目录、字段覆盖及 caller/domain 选择来源
- **AND** caller 无需先取得具体来源 ref，显式 ref 只用于可选限定
- **AND** 来源歧义返回具名结果，不以加载顺序取第一项

### Requirement: Converter 与 type helper 分别按其 owner 解析

Converter MUST 声明 exact source contract 和 target contract，并只执行当前命令明确选择的 exact converter。合同不同但未给出 converter 时返回 unsupported-contract；选中项解析失败或 source/target 不匹配时具名失败。Host 不扫描候选猜测实现，也不得从 converter 可达图推断路径。Matcher、editor和CRUD hooks MUST 按caller/domain/ResourceType解析，且不得取得Host transaction、index或path ownership。

#### Scenario: 两个 matcher 同时可用

- **WHEN** ONE 语义的 matcher point 存在两个 domain-enabled contribution 且无 selection
- **THEN** Host 返回 binding conflict
- **AND** 不调用任一 matcher

#### Scenario: 多个converter形成间接路径

- **WHEN** 当前命令没有给出转换步骤，而已安装converter可以组成间接路径
- **THEN** Host返回unsupported-contract而不搜索或执行该路径

### Requirement: package resource 编辑使用 copy-on-edit

Package resource MUST 保持只读。修改请求 MUST 先把所选 revision 复制为 user-owned resource，再沿现有 hook 与框架结构化映射提交新 revision；不得修改安装目录。

#### Scenario: 编辑 bundled resource

- **WHEN** caller 修改 bundled package 中的 resource
- **THEN** 安装目录 bytes 与 manifest digest 不变
- **AND** 返回新的 user ResourceRef
- **AND** provenance 指向原 package resource

### Requirement: 包内结构化 Resource 使用精确捕获视图与既有保留机制

包作者 MUST 经唯一 SDK 的 data.resource 显式声明文件与 contract，引用同 bundle 的 content.file；框架直接读取 JSON，纯数据 Feature 不要求生成类型、业务 factory 或 codec。包 Resource MUST 只在 Context 捕获的精确 Feature 视图内参与查询、字段匹配、显式 ref、copy 和导出；已持有旧视图不因管理撤出而改变。user/derived 记录保持原持久 owner 规则。Host 不提供插件升级迁移协议，作者自行负责业务兼容。

#### Scenario: 同 owner 的两个包版本共存

- **WHEN** 两个 Context 捕获同 owner 的不同精确包版本
- **THEN** 各自只自动匹配本视图的包记录，新视图通过显式旧 ref 也不能绕过范围
- **AND** 旧视图的对象与快照继续读取原内容，用户编辑副本独立保存

#### Scenario: 包文件回收后重新捕获

- **WHEN** 包视图、snapshot 和 reader 均不再持有某文件内容，随后再次捕获该精确包
- **THEN** Host MAY 回收无引用文件，但 MUST 保留该 revision 已确定的逻辑正文、schema 与原 bytes 摘要
- **AND** 重建文件时核对原字节事实并在同一短事务取得保留，不复活 DELETING 对象，也不重新解释内容改写原 revision
- **AND** 活跃视图/快照和用户副本的实际引用继续阻止所需文件被回收

### Requirement: ArtifactStore 管理大文件而不伪装 Document

Host MUST 为 boot image、KO、archive 和其他大对象提供 stream/path/ref、长度、digest、media type、owner、retention 与原子发布。ArtifactRef 不得把大文件内容内联进 JSON/Document store。

#### Scenario: Artifact 发布中断

- **WHEN** writer 在 digest/length 完成前失败
- **THEN** ArtifactRef 不可见
- **AND** 临时物被回收或进入具名持久恢复状态
- **AND** 原 artifact revision 不变

### Requirement: Exporter 只消费已冻结 ref

Host MUST 让 Exporter 从冻结的 ResourceRef/ArtifactRef/Run result 读取，并将目标写入 platform export sink。Resource export MUST 显式记录`CURRENT_CONTENT`或`ORIGINAL_SOURCE` view；默认前者，后者仅在revision保留source provenance时有效。冻结快照 MUST 持有所选object及metadata lease直到输出终结。Exporter不拥有源对象生命周期，也不得通过输出失败重写已交付的业务结果。

#### Scenario: destination 写入失败

- **WHEN** export sink 在写入后半段失败
- **THEN** Host 返回 export infrastructure failure
- **AND** 源 Resource/Artifact 和 run result 不变
- **AND** 不把部分输出报告为成功

#### Scenario: 导出converted resource的原始输入

- **WHEN** caller对converted ResourceRef选择`ORIGINAL_SOURCE`
- **THEN** Exporter读取source contract的原始bytes而非target bytes
- **AND** 并发删除只能移除可见metadata，直到export lease释放后才允许GC source object
