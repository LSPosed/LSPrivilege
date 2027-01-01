## ADDED Requirements

### Requirement: 安装目录是权威，Registry 是缓存

Host MUST 将每个插件组内的每个插件版本安装到隔离目录；安装目录 MUST 是已安装事实的权威，Registry MUST 是可持久化且可重建的索引缓存。

#### Scenario: Registry 丢失

- **WHEN** Registry 缓存不存在或损坏
- **THEN** Host 通过扫描各 plugin.conf 重建索引
- **AND** 不要求重新导入插件包

#### Scenario: Registry 损坏或过期

- **WHEN** Registry 缓存无法解析、schema 不支持、包含重复身份/路径，或某安装目录的 plugin.conf 内容摘要已改变
- **THEN** Host MUST 忽略不可信的缓存内容并从当前安装目录重建
- **AND** 重建结果 MUST 原子替换可写缓存
- **AND** 缓存无法写入时 MUST 仍返回已扫描的清单及持久化诊断，不得将清单伪装为空

#### Scenario: 全新空安装根与异常安装根

- **WHEN** plugins 安装根尚不存在且没有安装事实
- **THEN** Host MUST 返回合法空清单
- **WHEN** 该路径已存在但为 symlink、非目录或无法列举
- **THEN** Host MUST 返回 catalog failure，不得伪装为空清单

#### Scenario: plugin.conf 不是安装目录内的普通文件

- **WHEN** plugin.conf 是 symlink、目录或其他非普通文件
- **THEN** Registry MUST 将该相对安装目录记为 invalid
- **AND** MUST NOT 跟随该路径读取安装目录外的 manifest
- **AND** invalid record MUST NOT 从目录名伪造 exact plugin identity

#### Scenario: 缓存不是运行时信任根

- **WHEN** plugin.conf 未改变但已安装 payload 在 Registry 建立后被更改
- **THEN** Host MAY 复用 manifest 索引记录
- **AND** 该安装在参与 PluginSet 或读取 payload 前 MUST 通过当前的包结构、摘要与代码根验证

### Requirement: HOCON manifest 与按使用验证

Host MUST 解析每插件一份 plugin.conf；files[].usage MUST 决定文件用途。sha256 缺省或为空时 MUST 跳过摘要检查，非空时 MUST 在文件实际使用前验证。

#### Scenario: 开发者修改未锁定文件

- **WHEN** files 条目的 sha256 为空且开发者修改已安装文件
- **THEN** Host 仍可加载该文件

### Requirement: 多版本与调用域绑定

Host MUST 允许同一 pluginId 多版本并存，并分开保存 global enabled 与 isolation-domain enabled。每个 caller/domain/Operation contract MUST 绑定一个实现；SINGLE EP MUST 绑定一个 contribution，MULTIPLE EP MUST 保留有效列表。

#### Scenario: 两个 Extractor 版本同时安装

- **WHEN** 两个版本都全局启用但一个 domain 只把 Operation 绑定给 43499 caller
- **THEN** 43499 typed proxy 调用 versionCode 2 implementation
- **AND** 其他 domain 可以绑定 versionCode 1 implementation

### Requirement: 产品 UI 持久化 exact enable 与 binding

历史首闭环 MUST 以最终store持久化单一bundled Diagnose exact Attack/default domain record。当前完整Host非UI批次 MUST 让同一store持久化每个 exact installation 的 global/domain enabled 状态及需消歧的 Operation/Extension/Resource contribution binding，并在重启后继续生效；fixture-only state MUST NOT 满足本要求。真实产品管理/绑定 UI 延后到completion audit之后，只读取并命令该store，不成为第二authority。

#### Scenario: Diagnose 两版本跨重启

- **WHEN** 两个 Diagnose installation 被不同 domain 绑定且 Host 重启
- **THEN** 新 session 继续使用各 domain 保存的 exact version
- **AND** bundled update 不覆盖用户选择

### Requirement: 管理业务快照独立于运行时激活

Host MUST 能够从 Registry、selection/global-enable store 和 activation store 产生不依赖 Compose 或已成功打开 PluginRuntimeSet 的管理业务快照。快照 MUST 保留缺失、损坏、不兼容及悬空 exact reference 事实，不得按加载顺序回退或在读取时静默改写用户/运行时选择。

Registry、selection/global-enable 与 activation 的快照读取及相关写入 MUST 共享同一 `PluginStoreTransactionLock` 线性化边界；快照 MUST 对应一次变更前或后的完整状态，不得组合不同代状态。

#### Scenario: 已保存 activation 引用缺失的 Provider

- **WHEN** 某 domain 的 activation 记录引用已卸载的 exact Provider 安装
- **THEN** 该 domain MUST 被报告为不可激活
- **AND** 已安装清单与该悬空记录 MUST 仍可读
- **AND** Host MUST NOT 自动选择另一 Provider 版本或删除原记录

#### Scenario: activation 记录损坏

- **WHEN** 一个 domain activation 文件无法解析
- **THEN** 管理业务快照 MUST 包含该 domain 的损坏诊断
- **AND** 其他安装清单和 domain 不得因此消失
- **AND** 不得将损坏记录解释为“从未选择”

#### Scenario: 已有 selection 但 global-enable authority 缺失或损坏

- **WHEN** 至少一个 selection 条目存在，但 global-enable 文件缺失或无法解析
- **THEN** 管理业务快照 MUST 保留其他可解析的 selected/LKG 事实并报告 global-enable 诊断
- **AND** Host MUST NOT 从 selected identity 推导一份无诊断的 enabled 集合
- **AND** 诊断读取前后各 store 文件字节 MUST 保持不变
- **AND** 运行时严格读取 MUST 失败关闭而不得采用管理容错结果
