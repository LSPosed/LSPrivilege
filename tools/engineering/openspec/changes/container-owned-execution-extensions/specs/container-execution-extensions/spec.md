## ADDED Requirements

### Requirement: Built-in execution environments

Container 模块 SHALL 管理内建 App/Shizuku 环境，不发布环境插件扩展点。Attack 使用 Host 用户显式选择，工具可选择自身环境。

#### Scenario: Tool selection is isolated
- **WHEN** 工具选择另一个执行环境
- **THEN** Attack 的用户选择及活跃执行 SHALL 保持不变；连接失效 SHALL NOT 触发静默降级。

### Requirement: Plugin-owned action types

Payload/Finish 公共模块 SHALL 各自定义普通类型 EP。类型插件 SHALL 解释版本化配置并生成产物；公共层 SHALL 保有顺序、required、alwaysRun 和 severity 规则。

#### Scenario: Missing type
- **WHEN** 选中类型不可用
- **THEN** 原配置 SHALL 保留并报告准备失败，不替换贡献或删除未知内容。

### Requirement: Backend-declared artifact contracts

后端 SHALL 声明支持的一个或多个最小执行合同及目标规格。公共层 SHALL 匹配生成器支持范围，以明确偏好选择目标；不兼容或歧义 SHALL 在运行前失败。

#### Scenario: Backend changes
- **WHEN** 后端或影响编译的目标规格发生变化
- **THEN** 旧准备产物 SHALL 失效，运行前重新生成并验证。

### Requirement: Shared content with compile-time target adaptation

同一份执行内容 SHALL 根据下一层后端声明，在准备阶段选择用户态 syscall 约定或内核态执行/调用约定及其必要适配。生成器可调用 LLVM 工具链插件，公共层 SHALL NOT 维护两份业务逻辑或假设任意源码只改编译 triple 即兼容。

#### Scenario: Same content for two targets
- **WHEN** 同一个类型及配置分别匹配用户态和内核态目标
- **THEN** 两个产物 SHALL 来自同一份业务内容，允许目标适配不同；不支持的操作 SHALL 在准备期拒绝。

### Requirement: Complete artifacts before execution

全部 Payload/Finish 产物及生成所需输入 SHALL 在后端运行前确定并完成生成。运行中 SHALL NOT 调用编译器或生成器补齐内容。

#### Scenario: Compilation fails
- **WHEN** 编译缺依赖、失败或被取消
- **THEN** 后端 SHALL NOT 启动；无法在运行前得到必要事实的组合 SHALL 报告不支持。

### Requirement: Backend execution with common semantics

后端 SHALL 消费完整产物，在真实执行位置落实公共组合规则并报告事实。Container SHALL NOT 自动执行 Payload/Finish。脚本只是一种合同，GLR1 SHALL NOT 被强制为所有机器码的 ABI。

#### Scenario: Worker dies before Finish
- **WHEN** 后端失去执行能力而 Finish 未完成
- **THEN** 结果 SHALL 保留未知或未完成；alwaysRun SHALL NOT 被解释为跨死亡保证，cleanup SHALL NOT 改写业务结果。

### Requirement: Retire replaced authorities

新路径切换时 SHALL 移除旧产品生成与权限读取权威，保留必要数据迁移和行为覆盖。环境选择 SHALL NOT 迁移为插件 exact ref。

#### Scenario: Preview and execution preparation
- **WHEN** 用户预览或准备同一目标的产物
- **THEN** 两者 SHALL 使用同一生成入口；预览 SHALL NOT 启动后端或把编译成功声明为执行成功。
