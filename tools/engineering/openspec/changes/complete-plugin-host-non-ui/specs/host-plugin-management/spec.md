## ADDED Requirements

### Requirement: 管理平面独立于运行平面

Host MUST 通过一个非 UI 管理应用边界读取 Registry、selection/global-enable、activation、来源和更新事实；管理读取 MUST NOT 要求 PluginRuntimeSet 已成功打开，也 MUST NOT 关闭、替换或重建当前 Runtime。

#### Scenario: activation 损坏时刷新插件清单

- **WHEN** 某 domain activation 损坏而安装目录仍可扫描
- **THEN** Host 返回完整安装清单和具名 activation 诊断
- **AND** 当前 Runtime 若存在则保持原实例和生命周期不变

### Requirement: 管理 mutation 具有单一线性化边界

安装、导入提交、global enable、select/LKG、per-domain enable、Attack/Operation/Extension binding、卸载请求与显式 repair MUST 由 PluginManager 管理边界在 PluginStoreTransactionLock 下线性化。UI、platform shell 和 plugin code MUST NOT 直接改写这些 store。

#### Scenario: binding mutation 与管理快照并发

- **WHEN** 一个 caller 更新 domain binding，同时另一 caller 读取 management snapshot
- **THEN** 快照对应 mutation 前或后的完整状态
- **AND** 不出现新 activation 配旧 global-enable 的撕裂组合

### Requirement: per-domain exact activation 可完整管理

Host MUST 支持创建、读取、更新和删除具名 Host domain 的 exact activation，包含 execution domain、domain-enabled exact installations、Attack、Operation selections 与 Extension selections。mutation MUST 验证引用存在、Host 兼容、global enabled、caller 可见、contract/point/cardinality 一致，并在失败时保留原记录。

Mutation MUST 对每个被引用安装执行当前完整package/descriptor admission，或消费由同一次完整admission产生且新鲜度与exact安装bytes绑定的结果。Registry cache/manifest只可定位候选，不得独自证明code root、operation descriptor、payload layout或contract shape；验证不得要求打开PluginRuntimeSet/ClassLoader。

#### Scenario: 两个 domain 选择同一插件的不同版本

- **WHEN** 两个兼容版本同时 global enabled，domain A 与 domain B 分别选择不同 exact contribution
- **THEN** 两个 activation 独立持久化并在重启后恢复
- **AND** 任一更新不改写另一 domain

#### Scenario: manifest未变但Operation descriptor损坏

- **WHEN** Registry仍含原manifest记录，但候选安装的operation descriptor、code root、payload layout或适用digest不再通过完整admission
- **THEN** activation mutation返回具名admission failure
- **AND** 原activation bytes与revision保持不变
- **AND** 当前已打开Runtime不被关闭或替换

### Requirement: repair 必须显式且保留取证事实

Registry 作为派生缓存 MAY 自动重建；selection、LKG、global-enable、activation、provenance 与 trust 决定 MUST NOT 在读取或刷新时猜测修复。Host MUST 提供按具名目标执行的 repair command，并返回修改前事实、修改后事实和未修改原因。

#### Scenario: 删除悬空 selection

- **WHEN** 用户明确请求清除一个引用缺失安装的 selection
- **THEN** Host 只修改该 coordinate 的 selection authority
- **AND** 不自动选择其他版本、不删除安装、不改写无关 activation

### Requirement: 卸载遵守 active object 保留

Host MUST 将卸载请求与物理删除分开；仍被 Runtime、run snapshot、activation mutation 或导入事务持有的安装目录不得物理删除。最后一个 holder 释放后，Host MUST 完成已请求删除或返回可重试诊断。

#### Scenario: active PluginSet 中请求卸载

- **WHEN** exact installation 正被 PluginSet 持有
- **THEN** Host 记录卸载请求但保留目录和当前对象
- **AND** 当前运行不被替换
- **AND** holder 全部释放后才允许物理删除

### Requirement: Host action descriptor 独立于页面结构

Host MUST 从已 admission 的 exact contribution 产生稳定的可调用 action descriptor，包含 exact owner、action kind、所需 domain/readiness 和可用性原因；descriptor 不得包含 Compose callback 或 navigation destination。OS shortcut service MUST 只保存该稳定 descriptor 的 Host-owned 引用，并在目标失效时呈现 unavailable 而非 load-order fallback。

#### Scenario: shortcut 指向已卸载版本

- **WHEN** shortcut 引用的 exact action 安装被卸载
- **THEN** Host 拒绝执行并返回 missing exact target
- **AND** 不转而执行同 coordinate 的另一版本
