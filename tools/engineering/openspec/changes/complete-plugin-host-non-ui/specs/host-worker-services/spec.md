## ADDED Requirements

### Requirement: decision request 具有稳定身份和唯一终态

高级 Host↔worker decision lane MUST 为每个请求携带 run identity、request ID、decision kind、payload schema/version、deadline 与 terminal response。Host MUST 只接受一次 pending→completed/timed-out/cancelled/worker-dead 转移；迟到、重复或错误 run 的 response MUST 被拒绝并留下诊断。

#### Scenario: timeout 后收到迟到响应

- **WHEN** worker发出的decision request已因deadline到达而进入timed-out，随后Host business handler提交response
- **THEN** Host coordinator拒绝该response为late
- **AND** 不改变已经发布给 Attack 的终态
- **AND** 不复活 run 或创建第二请求

### Requirement: decision lane 是按 exact Operation contribution 声明的可选能力

普通Operation contribution MUST不依赖decision channel。只有exact Operation contribution descriptor明确声明并由当前worker transport支持时，其显式factory才能获得`RunDecisionClient`；普通PluginContext、Operation contract与未声明factory不得出现该client。worker发送request，Host business handler提交response，Host coordinator再完成worker request。local/non-worker或unsupported domain MUST在factory construction/route preparation前返回具名capability failure，而不是执行中永久等待。

#### Scenario: 不需要 decision 的 Attack 执行

- **WHEN** 当前被调用的exact Operation contribution未声明decision capability
- **THEN** Host 使用现有 request/result transport 执行
- **AND** 不创建 decision server、线程或 watchdog

#### Scenario: 同一Attack依次调用decision与普通Operation

- **WHEN** 一个AttackSession先经Container调用声明decision的exact contribution，再调用未声明的普通contribution
- **THEN** 第一份physical run建立decision lane并只向第一factory注入client
- **AND** 第二份physical run不建立decision lane且普通factory签名保持不变

### Requirement: plugin log writer 具有接受排空终态

跨进程 plugin log writer MUST 区分 accepting、draining、flushed、truncated 与 failed，使用有界队列/记录长度/总量和明确背压或丢弃事实。terminal run result 与 log flush result MUST 独立保存；日志失败不得改写已确定的业务 OperationOutcome。

#### Scenario: terminal result 后日志排空失败

- **WHEN** worker 已返回 terminal result，但 log writer 在有界 drain 内失败
- **THEN** Host 保存原 terminal result
- **AND** log product 标记 truncated/flush-failed
- **AND** 不把业务结果改成日志异常

### Requirement: stop death 与 cleanup 只有一条终结顺序

RunHost MUST 由现有单一终结 owner 线性化 normal result、cancel、deadline、stop、process death、transport failure 与 cleanup。新增 decision/log lane MUST 接入同一终结屏障，不得建立第二套 watchdog、callback 状态机或重复 close owner。外部效果无法证明时 MUST 保留 UNKNOWN，不得因 cleanup 成功改写为 NONE。

#### Scenario: stop 与 worker death 竞态

- **WHEN** stop 请求和 process death 几乎同时到达
- **THEN** 只有一个原因成为 run terminal cause
- **AND** decision/log/transport/workspace cleanup 各执行一次
- **AND** 重复事件只形成诊断，不再次发布 terminal result

### Requirement: D8 与 package tooling 只发布验证后的正常产物

Host/SDK tooling MUST 从显式输入 provider 运行 D8 或相应编译器，在隔离 staging 中记录 tool/input/output identity，并在 schema、DEX/JAR/native format、manifest file table、digest 和 archive 验证全部通过后原子发布。失败不得留下可被 installer 或 repository scanner 识别的部分 package。

#### Scenario: D8 成功但 archive validation 失败

- **WHEN** D8 产生输出而最终 package file table 不一致
- **THEN** package task 失败且不发布最终 `.glplugin.zip`
- **AND** 中间产物只留在构建临时目录或被回收
- **AND** 不修改既有发布版本

### Requirement: 跨进程合同明确版本与物理预算

Host↔worker request/result/decision/log/stop 合同 MUST 固定 protocol version、消息/FD/record 大小、并发上限、deadline、错误码、重放/重复规则和资源 ledger。超限 MUST 在具体边界返回具名 infrastructure failure；不得依赖 Binder/KRPC/pipe 默认限制或无限缓存。

#### Scenario: worker 日志记录超过单条预算

- **WHEN** worker 发送超过协商 record limit 的日志
- **THEN** writer 拒绝或按合同截断并记录 dropped/truncated fact
- **AND** transport 保持可处理后续合法记录
- **AND** 不将任意大 payload 缓存在 Host 内存

### Requirement: worker 服务具有真实进程验证

decision、log、stop/death 和 D8/package 路径 MUST 分别具有共享 JVM 的确定性状态测试；涉及 Binder/KRPC、进程死亡、FD 和 Android DEX 的行为 MUST 再通过 Android 真实独立进程或设备门验证。单元测试不得替代对应物理边界证据。

#### Scenario: Android worker 被外部终止

- **WHEN** device gate 在 pending decision 或 log drain 期间终止真实 worker 进程
- **THEN** Host 在有界时间内发布唯一 worker-dead/unknown-effect 终态
- **AND** 归档 decision、log、carrier 和 cleanup 证据
- **AND** 没有泄漏可观测 session/workspace

### Requirement: App UID 与 Shizuku shell 使用同一 Host 终结合同

Android Host MUST 为 APP_UID 与 SHIZUKU_SHELL 两个已承诺执行域提供真实execution identity、process/carrier建立、PFD/verified workspace、Operation transport、cooperative stop、process death和close-once语义。平台launcher可以不同，但不得复制第二套PluginSet/binding/result/log/decision owner，也不得以service record消失代替进程和资源终结证据。

#### Scenario: Shizuku client 在 pending run 中死亡

- **WHEN** 真实Shizuku shell worker已取得PFD/workspace并处于Operation、decision或log drain期间，client/connection被终止
- **THEN** Host在有界时间内只发布一个death/unknown-effect终态
- **AND** PFD、transport、decision、writer、runtime lease与workspace各释放一次
- **AND** 目标worker进程按当前门禁物理退出；若上游不退出则本场景保持BLOCKED而非由Host第二watchdog伪造PASS

#### Scenario: 两个执行域运行同一Operation

- **WHEN** 两份exact activation分别选择APP_UID与SHIZUKU_SHELL执行同一兼容Operation
- **THEN** 两者冻结相同package/binding/resource语义并使用各自真实identity
- **AND** 任一域的stop/death不关闭或改写另一域run
