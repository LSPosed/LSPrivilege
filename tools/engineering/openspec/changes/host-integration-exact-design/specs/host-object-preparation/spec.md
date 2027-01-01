## ADDED Requirements

### Requirement: ResourceSelector 托管通用来源流程

Host MUST 提供按Attack需要嵌入的ResourceSelector；在历史Diagnose首闭环中只消费一个Live Provider与generated/default codec，Provider MUST 只发布类型T，Selector MUST 在更新AttackSession preparation前通过ResourceLibrary完成持久提交。当前完整Host非UI批次必须同时完成Existing/import路线及custom codec/matcher/editor/CRUD hooks的通用owner和失败语义；Diagnose是否已有对应页面不再是实现前置，UI接线仍等待completion audit。

#### Scenario: Extractor 成功发布配置

- **WHEN** Extractor Provider 发布 ProfileDocument
- **THEN** Selector 先把它提交给 ResourceLibrary
- **AND** 仅在提交成功且 generation 仍有效时把 ResourceRef 交给 AttackSession

#### Scenario: 迟到结果

- **WHEN** 已取消或已被新请求取代的 Provider 结果返回
- **THEN** Host 不改变当前 ResourceRef

Provider list MUST come from ordinary caller/domain-bound ProviderDefinition contributions. When a later consumer needs them, codec MUST be a contract-supporting contribution while matcher, editor and CRUD hooks remain ResourceType-owned contributions; Host retains transaction, revision, index and path ownership. These contributions are not required by the first Diagnose loop.

#### Scenario: CRUD hook rejects import

- **WHEN** a type hook rejects an imported document before commit
- **THEN** Host publishes no new resource revision
- **AND** current AttackSession preparation remains unchanged

### Requirement: 文档与大文件分层

ResourceLibrary MUST 管理可索引的 typed resource 与 metadata；ArtifactStore MUST 为 KO、boot image 等大对象提供 stream/path/ref。Host MUST NOT 要求所有对象进入同一数据库。

#### Scenario: 43284 选择 KO

- **WHEN** Provider 产出一个 KO artifact
- **THEN** preparation 保存 ArtifactRef 而非复制完整字节到 Document 数据库
