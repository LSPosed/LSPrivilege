## ADDED Requirements

### Requirement: ResourceLibrary 在所有来源上保持同一事务语义

Host MUST 对 package read-only resource、user resource、Provider publish 和 external import 提供同一 query/ref/revision 视图；每个revision MUST保存exact Resource contract identity。create/update/delete MUST 在 metadata index 与物理对象间原子提交或留下可重放 recovery 记录。

#### Scenario: metadata 提交前进程死亡

- **WHEN** 新 user resource 的物理对象已固定而 index 尚未提交
- **THEN** recovery 将其识别为待提交或可回收对象
- **AND** 普通 query 不返回半提交 ResourceRef

### Requirement: external resource import 保留 provenance

Host MUST 固定外部输入及其声明的source contract，并通过声明支持source contract的codec完成admission。若目标ResourceType不接受source contract，当前命令必须显式选择一个source→target converter，再通过支持target contract的codec验证输出。成功事务 MUST 保留不可变原始source object并让target Resource revision的provenance引用它，同时记录source/target contract、digest、media type与适用的原始名称；原始输入与处理后内容的实际 bytes 相同时 MAY 共用同一物理对象；插件规范化或转换改变内容时 MUST 分别保留原始输入与实际输出，即使两者 contract 相同。Host不得从converter图自动推断路径。source admission、转换、target validation失败或取消均不得发布revision或改变当前Attack选择。

#### Scenario: source contract codec 拒绝导入

- **WHEN** 声明支持 source contract 的 codec 判定原始输入无效
- **THEN** Host 不创建 revision
- **AND** 临时输入被回收或登记重试
- **AND** 当前 Attack preparation ref 不变

#### Scenario: source validation后target conversion失败

- **WHEN** 原始source bytes已经固定并通过source codec，而selected converter或target codec随后失败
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

### Requirement: Contract codec 由 exact binding 解析

Host MUST 按 caller、domain、exact contract 和 exact installation binding 解析普通读写所用的支持codec。多个支持同一contract的候选且无exact selection时返回conflict；Host不得按ResourceType、media type、plugin version或加载顺序决定bytes格式。Group-wide Resource migration不采用任一Attack domain override；Freeze从显式target version的exact dependency closure解析target contract owner静态声明的唯一canonical codec并冻结内部exact facts，descriptor不另带target codec ref。

#### Scenario: 已绑定codec不支持revision contract

- **WHEN** caller/domain当前选择的codec没有声明支持ResourceRef记录的contract
- **THEN** Host返回unsupported-contract而不调用该codec
- **AND** 不按ResourceType寻找任意fallback实现

### Requirement: 普通 codec 静态支持沿原捕获目录选择

通过 codecPoint 自动选择的 codec MUST 在原 data 目录声明 `codec(contract, contribution)`；canonicalCodec 同时提供支持事实，但不得获得普通选择优先级。Host MUST 从未裁剪的捕获候选按 contract、caller/domain 和精确选择判定唯一实现，再构造并核验运行期支持。直接提供 codec 实例不增加声明要求。

#### Scenario: 未知支持与精确选择

- **WHEN** 没有精确选择，候选中存在未知支持集合
- **THEN** 不得把未知当成不支持后伪造唯一
- **AND** 已有精确选择时只核验选中者所需事实，不由无关候选的未知支持阻断
- **AND** 选中者的运行期支持与请求不符时具名失败，不回退其他实现

### Requirement: Converter 与 type helper 分别按其 owner 解析

Converter MUST 声明 exact source contract 和 target contract，并只在当前命令显式选择时执行。多个同source/target候选且无exact selection时返回conflict；Host不得从converter可达图推断路径。Matcher、editor和CRUD hooks MUST 按caller/domain/ResourceType解析，且不得取得Host transaction、index或path ownership。

#### Scenario: 两个 matcher 同时可用

- **WHEN** ONE 语义的 matcher point 存在两个 domain-enabled contribution 且无 selection
- **THEN** Host 返回 binding conflict
- **AND** 不调用任一 matcher

#### Scenario: 多个converter形成间接路径

- **WHEN** 当前命令没有给出转换步骤，而已安装converter可以组成间接路径
- **THEN** Host返回unsupported-contract而不搜索或执行该路径

### Requirement: package resource 编辑使用 copy-on-edit

Package resource MUST 保持只读。修改请求 MUST 先把所选 revision 复制为 user-owned resource，再调用 hook/codec 提交新 revision；不得修改安装目录。

#### Scenario: 编辑 bundled resource

- **WHEN** caller 修改 bundled package 中的 resource
- **THEN** 安装目录 bytes 与 manifest digest 不变
- **AND** 返回新的 user ResourceRef
- **AND** provenance 指向原 package resource

### Requirement: 包内结构化 Resource 使用精确捕获视图与既有保留机制

包作者 MUST 经唯一 SDK 的 data.resource 显式声明文件与 contract，引用同 bundle 的 content.file 及所属精确 Feature 的唯一 canonical codec；首次解释复用生成类型与原 factory，不新增来源注解或注册器。普通用户资源仍按原 caller/domain codec binding。包 Resource MUST 只在 Context 捕获的精确 Feature 视图内参与查询、字段匹配、显式 ref、copy 和导出；已持有旧视图不因管理撤出而改变。user/derived 记录保持原持久 owner 规则，业务迁移 MUST 排除只读 package。

#### Scenario: 同 owner 的两个包版本共存

- **WHEN** 两个 Context 捕获同 owner 的不同精确包版本
- **THEN** 各自只自动匹配本视图的包记录，新视图通过显式旧 ref 也不能绕过范围
- **AND** 旧视图的对象与快照继续读取原内容，用户编辑副本独立保存并参加原迁移

#### Scenario: 包文件回收后重新捕获

- **WHEN** 包视图、snapshot 和 reader 均不再持有某文件内容，随后再次捕获该精确包
- **THEN** Host MAY 回收无引用文件，但 MUST 保留该 revision 已确定的逻辑正文、schema 与原 bytes 摘要
- **AND** 重建文件时核对原字节事实并在同一短事务取得保留，不复活 DELETING 对象，也不重新调用 codec 改写原 revision
- **AND** 活跃视图/快照和用户副本的实际引用继续阻止所需文件被回收

### Requirement: ArtifactStore 管理大文件而不伪装 Document

Host MUST 为 boot image、KO、archive 和其他大对象提供 stream/path/ref、长度、digest、media type、owner、retention 与原子发布。ArtifactRef 不得把大文件内容内联进 JSON/Document store。

#### Scenario: Artifact 发布中断

- **WHEN** writer 在 digest/length 完成前失败
- **THEN** ArtifactRef 不可见
- **AND** 临时物被回收或进入具名持久恢复状态
- **AND** 原 artifact revision 不变

### Requirement: Exporter 只消费已冻结 ref

Host MUST 让 Exporter 从冻结的 ResourceRef/ArtifactRef/Run result 读取，并将目标写入 platform export sink。Resource export MUST 显式记录`CURRENT_CONTENT`或`ORIGINAL_SOURCE` view；默认前者，后者仅在revision保留source provenance时有效。冻结快照 MUST 持有所选object及metadata lease直到输出终结。Exporter不拥有源对象生命周期，也不得通过输出失败重写业务OperationOutcome。

#### Scenario: destination 写入失败

- **WHEN** export sink 在写入后半段失败
- **THEN** Host 返回 export infrastructure failure
- **AND** 源 Resource/Artifact 和 run result 不变
- **AND** 不把部分输出报告为成功

#### Scenario: 导出converted resource的原始输入

- **WHEN** caller对converted ResourceRef选择`ORIGINAL_SOURCE`
- **THEN** Exporter读取source contract的原始bytes而非target bytes
- **AND** 并发删除只能移除可见metadata，直到export lease释放后才允许GC source object

### Requirement: 发布后迁移可恢复且按 scope 执行

迁移 MUST 声明输入／输出版本、scope 和幂等标识，并先选定精确目标版本及依赖闭包。Resource 还 MUST 声明 source/target contract，由指定 implementation 直接转换，Host 不隐式调用 import converter；Freeze 从目标 contract owner 冻结唯一 canonical codec，在切换 authority 前验证输出，不按 domain override、ResourceType 或加载顺序猜测。Settings／Storage 不参与 Resource codec 选择，沿各自原迁移合同验证输出。

#### Scenario: 多版本并存时迁移

- **WHEN** 两个 exact versions 同时安装且只一个被选择迁移
- **THEN** migration 只作用于声明的 coordinate/scope
- **AND** 另一 version 的 package objects 与 active refs 不变

#### Scenario: migration输出声明错误contract

- **WHEN** Resource migration输出的contract不是descriptor声明的target contract，或target contract没有支持它的codec
- **THEN** ledger不得进入PREPARED
- **AND** 当前Resource authority与existing refs保持不变
- **AND** prepared output被回收或登记在同一recovery ledger

#### Scenario: 多个domain绑定不同supporting codec

- **WHEN** 多个Attack domain为同一target contract绑定不同supporting codec
- **THEN** group-wide migration仍冻结target contract owner的canonical codec
- **AND** 不按任一domain覆盖分裂或重复迁移

#### Scenario: target closure中的canonical codec不唯一

- **WHEN** selected target contract owner没有且只有一个支持该contract的canonical codec
- **THEN** migration在Freeze前或Freeze阶段返回conflict
- **AND** 不创建prepared output或选择任意supporter

### Requirement: Migration 使用冻结实现和 prepare/commit 生命周期

Migration MUST 冻结目标版本／依赖闭包、scope authority/generation、输入副本及精确实现并取得相应 lease；Resource 另冻结输入 revision、contract owner、canonical codec 及 support。账本记录精确引用和可用性预期。插件 Prepare 与验证在有界 scope 中锁外执行；Commit 锁内 CAS 目标闭包、authority/generation 和实现可用性，Resource 另核输入 revision 与 codec support。Settings／Storage 捕获后的旧代写入留在旧代，不合并、不作为 Commit 内容冲突；authority/generation 冲突仍 MUST 拒绝提交。

#### Scenario: migration进行中selection改变

- **WHEN** migration已在锁外prepare，而另一管理命令改变 selected exact version、scope authority/generation，或 Resource 输入 revision
- **THEN** commit CAS失败且不切换当前authority
- **AND** prepared outputs被回收或留入同一recovery ledger
- **AND** migration Runtime/Context和installation lease各关闭一次

#### Scenario: Settings／Storage 捕获后旧对象继续写入

- **WHEN** Settings／Storage 已完成输入捕获，而旧 DataStore、PluginStorage 或已交付 Path 继续写旧代
- **THEN** 这些写入保留在旧代且不流入准备中的新代
- **AND** 在 scope authority/generation 与真实目标可用性仍匹配时，本次迁移不因此提交失败
- **AND** 提交后新建 Context 读取新代，原对象继续使用旧代

#### Scenario: target codec在prepare后不可用

- **WHEN** target codec 的 exact installation 在 prepare 后不再满足冻结的 availability/support fact
- **THEN** commit CAS 返回 STALE 且不切换 Resource authority
- **AND** prepared outputs 被回收或登记在同一 recovery ledger

### Requirement: Migration 插件代码与失败终结不进入全局锁

Host MUST NOT 在持有全局 PluginStoreTransactionLock 时执行任意插件代码或长 I/O。每次取消、进程死亡、migration/close 失败、卸载竞态或 CAS 失败 MUST 只有一个终态，并回收或登记 prepared outputs。

#### Scenario: target codec validation抛出异常

- **WHEN** 冻结的 target codec 在锁外 validation 时失败
- **THEN** ledger 不进入 PREPARED
- **AND** migration、validator、object 与 installation owners 各终结一次

#### Scenario: migration期间请求卸载实现版本

- **WHEN** migration实现的exact installation仍被lease持有且收到卸载请求
- **THEN** 卸载只登记pending deletion
- **AND** migration按成功提交、失败或取消的唯一终态释放lease后才允许物理删除
