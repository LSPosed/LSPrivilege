## ADDED Requirements

### Requirement: 本地导入与仓库安装共用普通 installer

Host MUST 将本地 archive、bundled archive 与仓库下载结果交给同一 manifest-authoritative installer。来源只形成 provenance，不改变 package identity、admission、版本共存或运行权限。

#### Scenario: 本地可信导入

- **WHEN** 用户从本地选择一个结构与 manifest 均有效但没有仓库签名的 package
- **THEN** Host 允许以 LOCAL_USER provenance 安装
- **AND** 不因缺少仓库签名而禁止可信用户插件
- **AND** 仍执行普通路径、摘要、代码根和 manifest admission

### Requirement: 外部输入先固定再解析

Host MUST 将 content URI、stream 或网络响应复制到 Host 私有临时对象，完成长度/摘要和关闭后再调用 installer；installer MUST NOT 在一次 admission 中重复读取可变外部来源。

#### Scenario: URI 内容在导入中改变

- **WHEN** 外部 provider 在固定输入完成前失败或改变内容
- **THEN** 导入不提交任何安装目录、selection 或 provenance
- **AND** 返回具名 source-read/integrity failure

### Requirement: 统一包描述与直接签名 catalog 保持单一权威

Host MUST 以每独立发布单元的统一plugin.conf和实际工件作为安装/加载描述；同release多模块及组合分发保留各自身份。现有签名catalog MUST 直接表达精确候选发布/描述身份、URL集合、大小与外层归档摘要，不再通过Repository XML、Feature Resource和LDAP关系转换。catalog不得复制完整业务声明或作为类加载权威；格式和原位退出条件以felix-connect-plugin-runtime/design.md#unified-plugin-model及其§7为准。

#### Scenario: 新索引与原下载链连接

- **WHEN** 已验证catalog选择一个包含多个独立单元的分发归档中的P1
- **THEN** 原下载/installer先核归档及精确P1描述身份，再应用P1的管理变更，不影响P2
- **AND** 签名原bytes、新鲜度、防回退、同generation异内容拒绝、取消、缓存、来源及原子安装规则均保持
- **AND** 不新增自动Maven依赖下载、镜像重试或第二安装器

### Requirement: repository catalog 有版本化来源身份

每个 repository MUST 有稳定 repository ID、base URL、catalog schema version、刷新时间和至少一个pinned Ed25519 signing key。没有pinned key、detached signature缺失、unknown key、签名失败或catalog过期时不得发布verified catalog generation。Host MUST 原子替换成功验证的新 catalog；下载、解析、schema、签名或过期策略失败时保留最后一次已验证 catalog 并同时暴露失败诊断。

#### Scenario: catalog 更新被截断

- **WHEN** 新 catalog 响应无法完整解析或验证
- **THEN** Host 不覆盖最后一次已验证 catalog
- **AND** 管理快照报告 stale catalog 与本次刷新失败

#### Scenario: repository没有pinned key

- **WHEN** repository config未包含任何pinned key
- **THEN** Host将配置标为invalid且不下载/发布catalog generation
- **AND** 该repository没有自动更新资格

#### Scenario: repository key轮换

- **WHEN** 用户显式更新repository config，使新旧pinned key在一个过渡期重叠
- **THEN** catalog可由任一当前pinned key验证并记录实际key ID
- **AND** 移除旧key后由旧key签名的新catalog被拒绝为unknown key

### Requirement: repository 签名认证来源而非限制本地插件自由

Repository MUST 在展示为该 repository 的可信更新前验证 catalog raw bytes的detached signature、catalog entry与package bytes的摘要链；用户添加的 key 只对具名 repository 生效。签名失败、unknown key、expired catalog或valid catalog下package digest mismatch MUST阻止该repository来源提交，但不得建立全局signer allowlist、禁止本地导入或限制已admission插件的in-process/JNA/JNI/native能力。

#### Scenario: 仓库包被替换

- **WHEN** 下载 bytes 与已验证 catalog 的 digest 或 signature 不一致
- **THEN** Host 删除临时下载并拒绝安装
- **AND** 当前安装、selection、activation 与已验证 catalog 保持不变

### Requirement: 下载是可取消的原子 staging

Host MUST 将下载写入具名临时对象，支持进度、取消、长度上限来自已验证 catalog、摘要流式计算和完成后的原子交接。取消、超时、进程死亡或网络失败不得产生可扫描的安装目录。

#### Scenario: 下载中取消

- **WHEN** caller 在 package 完整固定前取消下载
- **THEN** Host 关闭传输并删除或登记可回收临时对象
- **AND** Registry、selection 和 activation 不变

### Requirement: 更新是安装新 exact identity 后的显式选择

Host MUST 先安装并 admission 新 exact identity，再根据用户/策略显式改变 global enable 或 selection；更新不得覆盖 active directory、原地替换已加载对象或静默改写 per-domain binding。相同 exact identity 只有 archive digest 相同才视为幂等；bytes/digest 不同必须返回 identity-content conflict，不执行内容替换。

#### Scenario: 更新安装成功但 activation 未迁移

- **WHEN** 新版本安装成功而用户未选择迁移 domain binding
- **THEN** 旧 exact activation 继续有效
- **AND** 新版本只作为可管理安装出现
- **AND** Host 不按最高版本自动替换

### Requirement: 降级与自动策略可审计

Host MUST 把版本比较、允许降级、自动下载和自动选择作为分开的 Host policy；每次 policy mutation 和实际 update decision MUST 产生可查询事实。默认策略不得覆盖现有用户选择。

#### Scenario: 仓库提供更低 versionCode

- **WHEN** catalog 版本低于当前安装且没有显式 downgrade 请求
- **THEN** Host 不标记为普通更新且不安装
- **AND** 返回 downgrade candidate 事实而非伪装无版本

### Requirement: provenance 随安装身份持久化

Host MUST 为每个 exact installation 持久化 bundled/local/repository 来源、repository ID、catalog version、下载 digest、验证 key ID 和安装时间中适用的字段。provenance 损坏不得使安装目录消失，但 MUST 使来源/自动更新资格变为 unknown。

#### Scenario: provenance 文件损坏

- **WHEN** package manifest 与 payload 有效但 provenance 无法解析
- **THEN** Registry 仍列出安装
- **AND** 自动更新被禁用并报告 provenance corrupt
- **AND** Runtime admission 仍按普通 trusted local package 规则独立判断
