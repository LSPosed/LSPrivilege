## ADDED Requirements

### Requirement: Host 拥有统一攻击入口

Host App MUST 从已启用且有效的 AttackDefinition contributions 构建攻击列表，并为选中 Attack 显示其提供或明确选择的 preparation UI 与 Host 统一运行按钮。ResourceSelector 是 Attack UI 按需嵌入的能力，不是每个 Attack 固定具有的单一 Host 入口；一个 Attack 可按自身输入需要嵌入零个、一个或多个选择器。

#### Scenario: 用户启动 43499

- **WHEN** preparation 完整且用户点击 Host 运行按钮
- **THEN** Host 读取全局执行域设置并创建对应 Container
- **AND** 调用 `AttackSession.execute(bound Container)`；core 再调用 `Container.execute(OperationRef,Q)`

#### Scenario: Attack has no indexed resource input

- **WHEN** a selected Attack only needs its own preparation values
- **THEN** Host does not insert an unused ResourceSelector into the page

### Requirement: Android 先行且 Desktop 延后

历史首闭环 MUST 支持 Android App UID Container。Shizuku execution domain现已进入`complete-plugin-host-non-ui`的Android物理完成门，不再等待新增Diagnose consumer；Desktop Container MUST 保持 TODO，不得用未实现的 DESKTOP_CHILD 合同污染 Android SDK。

#### Scenario: Desktop 使用提取器 UI

- **WHEN** Desktop Host 加载不执行攻击 native 的 Compose Provider UI
- **THEN** UI MAY 正常使用
- **AND** Desktop 攻击 Container 仍可明确报告未实现
