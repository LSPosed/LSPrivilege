## ADDED Requirements

### Requirement: decision 是可捕获的可选 Host 服务

> 2026-12-29修订草案，随design.md Optional decision lane待用户裁定；独立审查覆盖缺口已按原条件补齐；不是已实现或已批准的新API。

Container MUST保持任意`suspend () -> R`入口。显式使用decision的调用者从Container取得RunDecisionClient并捕获进lambda；不增加Operation/contribution capability、manifest字段、factory DI或独立coordinator。Host可选handler以普通挂起函数返回Answered/Rejected；缺少handler MUST在取得client时返回具名RunCapabilityUnavailable，不启动worker。client的原handler和身份 MUST由本次捕获固定，不回读live选择；未捕获client不创建decision专用线程/服务/队列。

#### Scenario: 普通lambda使用decision

- **WHEN** 一个Host声明的lambda捕获来自两个不同coordinator、回答可区分的client，并交给同一worker分别request（不依赖同时捕获插件对象）
- **THEN** 两个原Host handler分别收到相应业务kind/schemaVersion/PluginValue载荷，回答不串；Host当前container选择变化不改写已捕获client的路由
- **AND** 普通Operation调用与factory签名不变
- **AND** 多个不同client按捕获对象身份路由，不用全局同名handler替代

### Requirement: decision 复用原执行流的取消和请求终结

内部Host服务请求 MUST原位复用原Resource/Artifact调用的run-local requestId、pending deferred、图传输、Host协程及取消消息。原专用分派由共用分派替换，不建立第二pending表、submit-response接口、deadline状态机或watchdog。调用者所用withTimeout/协程取消 MUST沿既有取消链结束Host handler；run关闭或对端死亡结束所有pending。迟到/重复结果不得恢复已结束请求或覆盖其他run；handler异常与transport failure分别保持既有业务调用失败和Container基础设施失败语义。

#### Scenario: 等待decision时取消

- **WHEN** 真实Diagnose worker正在等待Host handler，调用者取消该request或run
- **THEN** handler的可取消挂起被取消且finally执行，worker不需要等待handler消费gate被释放
- **AND** 迟到返回值不恢复该request或另一个run
- **AND** 没有新增产品超时来使测试退出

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
