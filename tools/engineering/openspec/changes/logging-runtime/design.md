# 日志运行时：Log4j2 替换与 v3 沿革

> **2026-12-02目标修订**：本文下方 `Decisions` 中的 LogHub/v3/LogConnector 是当前实现与历史验收，不是目标架构。用户已选定 Log4j2 为日志框架，并认可下述自上而下的目标结构、授权开始实施；最终必须完全删除 LogHub。各生产批仍须满足项目的设计、审查与适用门禁，既有真机欠账不因本设计关闭。

> **当前状态定位（`f953ab22`）**：下文 Batch C 的 `RunSessionCoordinator`、`RunLoggingSessionFactory` 与旧 App/Shizuku caller 账目是历史设计，不描述当前执行 owner。当前 AppUid `AppUidPluginRunLauncher` / `PreparedPluginRun` session 使用 composite KRPC 携带 execution 与 logging；实现状态与设备 `NOT_RUN` 边界见 [Host exact design](../host-integration-exact-design/design.md#0-authority-与状态)及[当前 UML](../../../../../docs/development/full-process-uml.md#global-current-view)。

## Context and scope

完整迁入的有效设计/范围与验收正文；不是新增实施批。原批准/历史结果按原Beads记录，工具工件齐备不代表实现或门禁通过。

来源：`043fdf6a:tools/engineering/.beads/issues.jsonl`；保留语义代号和原锚点。本文中的历史进度/门结果文字仅是其具名输入的沿革，当前状态从proposal列出的Beads读取。旧机制由正文已注明的后继差异取代；基线不重新授权实施。

<a id="logging-library-migration-draft"></a>

## P-LOG-X-001/后继设计：Log4j2 应用日志系统

**2026-12-02 Log4j2 目标已认可。2026-12-04 用户授权面向日志需求实施 Host 内 kotlinx-rpc；本轮只记录该日志RPC范围，不扩展到未来插件UI↔worker SDK工具。** Host 配置并持有 App 唯一 Log4j2 产品链及各组件 Logger；`PluginContext` 继续返回原生 `org.apache.logging.log4j.Logger`。此修订取代 2a02e8dc 中自研通用 TransportEndpoint/EVENT-REQUEST-RESPONSE 与 route/correlation 的目标，也取代 RunHost 日志专用 sequence/cursor、重放/重试和 terminal marker 目标。`kotlinx-rpc` 不进入插件 ABI；日志 service 是每run/session独立的调用，并由同一Host Session owner协调关闭，但不拥有AttackRun、Payload/Finish、cleanup或产品terminal。2026-12-05后的run execution/control调用形状由Host bounded Session exact mapping决定；日志RPC不要求它采用`execute(...): Flow<...>`，也不因共享carrier/connection而合并生命周期。SDK 将来需要 Host 托管的插件 UI↔worker 通信工具，但自定义程度 OPEN，本设计不创建占位 API。下文 v3及更早旧wire内容仅作历史沿革。`gl-f47` 真机欠账及 Beads 状态保持原判。

### 产品结果与系统边界

用户在运行页能按本次 run 看日志，在应用级日志中也能看到 run 以外的 UI、提取和其它组件事件；活动中与结束后均可分享可读的完整记录前缀。保存、已启用的自动 MediaStore 导出和 Logcat 输出各自前进；清屏只影响当前 UI 视图。日志不充当执行事实来源：取消、typed terminal、`RunReport` 与产品成功由执行系统独立决定。日志来源缺失、sink 失败或进程死亡可使日志不完整，不能把部分文件或输出成功误称为完整，也不能改变攻击结果。级别、来源与保密继续遵守[工程规范 §6.7](../../../../../docs/development/engineering-standards.md#engineering-logging)。

进入 Host 产品链的**不可变日志事件**保留级别、来源类别、组件/logger 身份、消息、可选 runId/generation；只有属于已接受 run 的 Host 事件带 run 身份。`LogRecord` RPC item映射实际字段，不伪造 `stableCode/technicalDetail`、插件或模块身份；不带通用 frame、route、sequence、cursor或 event correlation。源时间可作诊断元数据；App唯一接收点按**接受进入中央链的顺序**确定分发次序，不按不同线程或进程的时钟回溯重排，也不保证各独立sink同时完成。过滤不得先于统一阈值丢掉应保留记录；typed report的普通Info摘要仍按日志阈值过滤，typed report本身不被过滤。

App Host 配置并持有**唯一 LSPrivilege 产品 Log4j2 链**，以 Log4j2 统一过滤并分发到 UI、private file、可选 MediaStore 和 Logcat 的独立输出。run private file appender 与 MediaStore appender 消费同一产品链中相同的 run-filtered 事件，并使用相同编码规则；二者是独立异步输出，互不读取对方，也分别报告失败。MediaStore 不读取 private 文件。活动/结束分享及诊断包只读取 private run 文件已完成的稳定前缀。Host 各组件取得各自命名的 Log4j2 Logger，不另造通用消息 facade。SDK 在已有 `PluginContext` 上返回原生 `org.apache.logging.log4j.Logger`；Host 为该方法提供与所在进程已配置 Context 相连的 Logger。用户另已认可 SDK Kotlin extension `Logger.awaitFlushed()`，只在 Host 提供的配置 Context 中有效。SDK 公开 API 依赖 `log4j-api`；隔离 ClassLoader 必须从 Host/platform loader 共享同一 `org.apache.logging.log4j` API 类身份，插件包不得携带第二份该命名空间类。JVM 与 Android 隔离加载 fixture 均通过真实 `PluginContext` 取得原生 Logger，并证明事件恰好一次到达 Host 配置 Context。批次 C 包括所有 `PluginLogSink` 调用的机械适配及 Host 集成测试/API dump；不迁移真实插件。SDK 不承诺跨进程共享 Context，也不承诺未部署的插件日志已进入 App 产品链；不新增 facade、callback、FD helper 或插件内部日志要求。

`:logging-runtime` 当前手工创建 `LoggerContext("LSPrivilege")`，`Log4jRuntime.log(snapshot)` 通过该对象取 Logger；这**不能证明** SDK 若调用 `LogManager.getLogger` 会进入同一 Context。本批只设一个配置和 Logger 获取 authority：Host 先配置所在进程的 Log4j2 Context，再由该 authority 返回 Logger 给 Host/SDK；具体使用 Log4j2 ContextSelector 或显式从配置 Context 获取，应以 Android/JVM 真实 Logger→Appender 测试选定，不把库外 facade 当第二发声入口。停止时关闭接收、排空已接受前缀，再终结该 Context；未成功排空要返回明确失败，不能把 typed 执行结果改为失败。

### 2026-12-04 Host 内部 kotlinx-rpc 日志服务（本次修订目标）

**用户已定**：kotlinx-rpc仅属于Host实现，不进入SDK/插件ABI；日志是其首个真实消费者；Android Binder/Shizuku 与 Desktop 各自提供 `KrpcTransport` actual；平台文件托管与RPC分离；普通日志积压无固定容量；peer death或call cancel令待决屏障不完整，不重连、不重放、不用sequence/cursor/retry恢复，也不改变typed attack result。

**作者选择**：每个run/session建立一个独立日志RPC call，挂在该session的Kotlinx-rpc连接上；不把日志并入run execution/control RPC。由Session owner在允许worker/plugin producer发出归属日志前建立，并在Cleaning中停止producer、完成适用barrier后统一终结；logging call不跨Session复用。现有实现使用`runId + generation`作日志关联，这是日志实现事实，不预定新AttackRun/Session的最终identity字段。worker `LoggerContext`可为进程级，但产品RPC接收仅在run/session call有效期间存在；run外的worker产品日志不在本合同内。bootstrap或未归属到run/session的worker日志走平台诊断路径，不承诺进入App产品Log4j2链。Android/Desktop carrier负责RPC连接与断连事实，文件平台actual负责PFD/本地文件授权、bootstrap和Host逻辑引用；日志item不携带文件字节或OS文件对象。

App client调用唯一业务方法：

```kotlin
interface RunHostLoggingRpc {
    fun connect(
        runId: String,
        generation: Long,
        hostReplies: Flow<HostLogReply>,
    ): Flow<WorkerLogItem>
}

sealed interface WorkerLogItem {
    data class LogRecord(val record: ImmutableLogRecord) : WorkerLogItem
    data class BarrierRequest(val barrierId: Long) : WorkerLogItem
}

sealed interface HostLogReply {
    data class BarrierResult(val barrierId: Long, val result: BarrierResultValue) : HostLogReply
}
```

以上为Host内部RPC概念合同，不是插件API，也不要求为插件UI通信预留占位接口。每个run/session有一个独立日志call，显式绑定`runId + generation`，由该session的`RunSessionOwner`统一持有；Host先完成平台文件托管/bootstrap，再建立logging `connect(runId, generation, hostReplies)`，之后才调用`execute`。它与`execute`是同一KrpcTransport连接上的独立调用，但不跨run/session复用。没有泛型message envelope、route、router、额外stream、通用correlation或日志sequence/cursor。worker Log4j appender只把普通`LogRecord`和`BarrierRequest`写入无固定容量队列/Flow；同一Flow的次序保证屏障位于其之前已入队日志之后。App对`LogRecord`快速重新投递到自己的Log4j2中央接收路径，不等待sink；读到`BarrierRequest`后按序提交一个App-local Log4j barrier，随即继续收取后续items。App所有参与该产品链的sink分别按本地FIFO处理barrier：各sink都ack或fail后才沿`hostReplies`发送同ID `BarrierResult`；private file只有在此前完整记录写完且`force(true)`/等效fsync成功后才ack。worker按barrier ID完成对应`awaitFlushed()`，不为日志另加ID、sender重试队列或cursor。

三层取消/断开语义：①单个`awaitFlushed()` waiter coroutine取消，只终结并移除该worker等待者，不取消logging call、不撤回已发送的`BarrierRequest`；App仍完成已插入的barrier，迟到的`BarrierResult`在无等待者时忽略。②run cancel先取消`execute`，允许worker cleanup继续写日志；logging call由同一个`RunSessionOwner`保持，直到producer停止、本地队列及适用barrier收口后按owner关闭。现有run deadline到期可以强制关闭logging call，并将未决barrier标为`INCOMPLETE`。③peer death/worker process close终结该session logging call，所有pending barrier均为`INCOMPLETE`。正常关闭顺序固定为：停止新Logger获取/停止producer → cleanup并排队日志 → 终结appender输入 → 等待已要求的barrier或现有deadline → 关闭logging Flow/call → 关闭worker LoggerContext/KrpcTransport/file lease。无独立BarrierCancel消息、通用timeout、retry/reconnect/replay；日志失败不修改typed Operation outcome、Attack terminal或ResourceRef。平台能读取的durable attack snapshot仍按其独立合同核对，不能由日志service合成。

**Android carrier（AUTHOR-SELECTED，待实现验证）**：Android `KrpcTransport` actual使用对称AIDL endpoint。每个endpoint仅搬运kRPC官方`KrpcTransportMessage`的两种编码：带tag的`String`或`ByteArray` parcel；不含业务字段、call ID、route、sequence或文件对象。AIDL endpoint为oneway；每方向一个sender coroutine从无固定容量发送Channel串行调用同一remote endpoint，receive endpoint快速校验tag并`trySend`到无固定容量接收Channel，`KrpcTransport.receive()`从中取消息。Binder官方保证同一IBinder对象上的oneway调用按发送顺序逐一分派；两侧各自串行sender避免同端并发发起。App UID与Shizuku共用同一endpoint/AIDL contract。现有`IRunHost`仅保留service bootstrap、同步交换两侧endpoint、独立平台文件托管和worker生命周期/权限owner；不再承载业务日志callback。endpoint两侧均`linkToDeath`；peer death、transport scope/call close关闭Channel并取消transport。每个parcel严格校验：普通`LogRecord`继续遵守现有单条8 KiB合同；编码后整个Binder transaction必须不超过`IBinder.getSuggestedMaxIpcSizeBytes()`所建议的单次IPC上限（当前Android minSdk=31，覆盖该API）。不另造固定容量数字、批量/分片或PFD旁路；过限拒绝发送并按transport断连/incomplete语义结束。

**Desktop carrier（AUTHOR-SELECTED）**：Desktop攻击Consumer默认仍在child worker。使用kotlinx-rpc官方Ktor WebSocket integration及其`KtorTransport`，不自造Desktop frame或第二套transport protocol。由于worker实现`RunHostLoggingRpc`且Host以client调用它，child worker启动官方Ktor RPC server并绑定`127.0.0.1`随机端口，Host作为client连接。Host owns child process与Ktor RPC client，为每child生成一次性token并经启动环境传给child。worker必须先bind成功，再加载任何插件或启动插件日志；随后通过专用bootstrap pipe/stdout首行回传固定前缀`LSPRIVILEGE_KRPC_PORT=<port>`，Host只接受固定前缀与有效非零端口。Host验证首行后，余下stdout仍转交现有native/platform diagnostic collector。认证凭据由Ktor官方HTTP/WebSocket handshake authentication hook校验，连接一旦认证成功，worker原子消费token并拒绝后续连接；token/header API名称由实现依官方Ktor request/auth hook确定，不把token塞进KRPC frame。worker child death或Host关闭child/client时结束该session。Ktor官方client `HttpClient.rpc(urlString, block: HttpRequestBuilder.() -> Unit)`、server `rpc(path) { registerService }`和Ktor HTTP route authentication可组合；实现若不能在KRPC WebSocket upgrade/route前强制校验一次性token，必须停止该Desktop carrier，不得接受无认证连接或降级为自定义frame。

**文件边界与依赖依据**：Android/Desktop文件actual分别授权、准备并托管平台文件；RPC只出现opaque `HostedFileRef`，不传PFD、路径或文件内容。仓库Kotlin Gradle plugin为2.4.20；按用户已核实的官方兼容结果，kotlinx-rpc 0.10.4与该Kotlin版本配对。官方KrpcTransport仅收发String或ByteArray并要求每client/server独占实例；官方Ktor integration基于WebSocket。引用：[kRPC transport](https://kotlin.github.io/kotlinx-rpc/transport.html)、[kRPC Ktor integration](https://kotlin.github.io/kotlinx-rpc/krpc-ktor.html)、[Kotlinx RPC 0.10.4 client transport](https://kotlin.github.io/kotlinx-rpc/krpc-client.html)、[Android IBinder](https://developer.android.com/reference/android/os/IBinder.html)。依赖接入、Android/Desktop carrier实现和运行验证尚未执行。

| 状态 | 当前判断 |
|---|---|
| USER-STATED | Host内用kotlinx-rpc；插件SDK/ABI不依赖它；Android与Desktop均支持；无固定容量日志积压；断线无旧call恢复。 |
| USER-STATED IMPLEMENTATION AUTHORIZATION | 面向日志需求的Host内部KRPC service/carrier可进入实施；不授权或预造未来插件UI↔worker SDK API。 |
| AUTHOR-SELECTED | Session owner拥有每run/session独立的`RunHostLoggingRpc.connect`调用；当前实现绑定`runId + generation`。它在归属producer启动前建立，与run control分开，并在Cleaning中按producer/barrier/lease顺序关闭。三层取消与正常关闭顺序见本节。 |
| AUTHOR-SELECTED | Android对称AIDL one-way transport、String/Binary tagged parcel、single sender+unlimited receive channel、endpoint bootstrap/death-close；Desktop child为Ktor WebSocket server绑定loopback随机端口，Host owns child+client，固定格式stdout bootstrap先于插件加载/日志启动、一次性token在upgrade前认证且首个认证连接后拒绝其它连接；文件actual仅传`HostedFileRef`。 |
| OPEN | 未来SDK UI↔worker通信工具的自定义程度仍OPEN且不属授权范围。 |
| NOT_RUN | kRPC依赖/编译器plugin接入、KMP构建、Binder AIDL/oneway顺序与大小门、Desktop Ktor server bootstrap/Host client/强制握手认证/单连接、双向Flow、Appender/sink barrier集成及设备验证均未执行。若官方Ktor route/auth hook无法在WebSocket upgrade前强制认证，Desktop carrier停止，不得无认证降级。 |

该日志RPC始终是独立调用，不合入run control；每次调用严格限于一个run/session，并由Session owner在归属producer启动前建立、在Cleaning中统一终结。这样既让日志与执行控制保持独立，也确保Logger/appender、cleanup、barrier和lease按同一Session生命周期有序关闭；不引入跨Session日志call或通用多路复用框架，也不预定run control的RPC形状。

分享/诊断仍使用 `PrefixBarrier`：其结果保留 `{stablePath, exactByteLength}`，只复制该稳定文件路径指定长度的完整行前缀；可复用日志屏障来保证有序写完，但不得把文件 path/length 语义塞进 Log4j Message completion 或 Transport 大对象。旧 `FileBarrier` 实现仅作为沿革，不改变此产品合同。

现有 FD/pipe 只是 Host 已接收来源的实现事实；保留它的 reader/close 和不完整判据，不由此建立 SDK FD API。插件内部 callback、FD、stdout、Logcat、文件及其它输出由插件开发者自行决定，不进入本批图、任务或验收。

### 职责与最小机制

| 职责角色 | 独占的决定和终结 | 建议实现边界 |
| --- | --- | --- |
| 执行会话 | 准入、唯一运行槽、lease/job、取消、typed terminal/report 与释放；日志故障不参与成功判定 | 执行域，不属于 Log4j2 appender |
| SDK 获取 | 给调用者返回真正连接 Host 已配置 Context 的原生 Logger；公共 `awaitFlushed()` 只暴露等待结果，不暴露 ack | `plugin-devel/api` public capability + `:shared` internal factory/message/tracker；Host contextual wrapper 原样保留 delegate `messageFactory` |
| Worker 日志与 Host 内 RPC | 每个worker进程唯一 LoggerContext、无固定容量LogRecord/BarrierRequest Flow、App reader快速转投与barrier ack/fail | Session owner在归属producer前建立当前实现以runId+generation关联的`RunHostLoggingRpc.connect`；与run control独立，不跨Session复用，不用通用frame/route/router/sequence/cursor/replay |
| 日志处理 | 组件 logger、阈值、App 接收顺序与向独立 sink 的一次分发 | Log4j2 API/Core；不另建 LSPrivilege 通用 dispatcher |
| 产品输出 | UI 只读投影、Android private/MediaStore I/O、Logcat、稳定已写入前缀与分享 | LSPrivilege 只实现库没有的产品/平台适配；每个 sink 自己终结与报错 |

中央积压与每个 sink 的积压都**不设固定容量**；慢 MediaStore 不能阻塞 UI、private file、Logcat 或执行。该已定语义不指定某种队列，仍受实际内存约束；若持续生产超过消费导致 OOM 或进程死亡，记录实测并按原规则重新裁定，不暗加有界丢弃。每个 sink 的失败只结束本 sink 的待写入工作并使相关完成请求显式失败；其它 sink 和 typed 执行继续。MediaStore 失败不影响 private file 或基于它的分享；private run file 失败不阻止 MediaStore 成功，但依赖 private run file 的分享/诊断按 private file 的实际结果失败或标为 partial。活动分享只读取该次请求时 private run file 中稳定、已完成、只含完整记录的前缀，run 分享不能混入非 run 事件。分享或文件等待在请求方完成，不能占住日志中央链。private 保存由同一个 Log4j2 产品链下两个独立异步输出承担：应用日志文件收 run 与非 run，已接受 run 的 private 文件与 MediaStore 各自接收同一事件的 run-filtered 子集并使用相同编码规则；二者不互相读取，MediaStore 不以 private file 为输入。每个文件/sink 有独立积压、完成前缀与失败报告；应用文件失败不改变 run file 或 MediaStore 的实际完成事实。拒绝 run 不创建该 run 文件或 MediaStore URI，已有应用日志文件仍可记录拒绝原因。不以 `GLLOG2`、`commitId` 或旧 `filePrefix()` barrier 作为新合同。

Log4j2 的[架构](https://logging.apache.org/log4j/2.x/manual/architecture.html)、[过滤阶段](https://logging.apache.org/log4j/2.x/manual/filters.html)及[AsyncAppender](https://logging.apache.org/log4j/2.x/manual/appenders/delegating.html)支持先验证 `Logger → 统一过滤/中央异步接收 → 各 sink 独立异步积压 → Appender`。中央下游若直接串接同步 I/O，就不能证明慢 sink 隔离。`LinkedTransferQueue` 是无固定容量的候选实现；Batch A 运行时验证发现，它在 consumer 忙碌时 `tryTransfer` 返回 false，而 Log4j2 默认 AsyncQueueFullPolicy 对 `Log4jThread` 选择 synchronous route，导致中心 dispatcher 同步执行慢 sink 并让 FIFO drain marker 越过正在执行的 I/O。运行时因此采用本地 `BlockingQueueFactory` 创建的无参数 `LinkedBlockingQueue()`：AsyncAppender 使用 `offer` 将事件保留在无固定配置容量的队列，真实 Logger 路径测试验证队列类型、慢 sink 隔离和 marker 定序。stop 在 marker 完成后请求 LoggerContext shutdown，并检查 context 与已注册 appender 的 `isStopped`；每个 AsyncAppender 配置有限 `shutdownTimeout=10ms`。Batch A 的受控 JVM 测试仅在测试侧反射捕获实际 AsyncAppender dispatcher Thread，并在正常 drain、sink failure shutdown、blocked timeout 后 retry 成功路径观察到 worker `isAlive=false`。这是所测 Log4j2 JVM 路径的证据，不扩展为 Android runtime 或所有平台保证；仍须由目标平台运行时验证。此实现证据只确定队列候选，不把官方库能力推成后续 sink/平台 PASS。建议固定配置拓扑，以事件身份和产品 adapter 控制可选输出，避免每个 run 修改 Log4j2 Core 配置。Android [FAQ](https://logging.apache.org/log4j/2.x/faq.html)指出 2.25.0 起测试 Android 且不能使用 `ClassLoaderContextSelector`，应验证 `BasicContextSelector`；仍需核实目标 Android/JVM 版本、Desktop JVM、依赖许可、插件 ClassLoader 隔离/卸载及具体版本。`commonMain` 不能直接假设可用 JVM Log4j2。上述细节是作者建议和待证条件，Log4j2 选型及最终删除 LogHub 则是用户已定。

### 实施顺序与删除门

| 批次 | 依赖与工作 | 用户可观察验收、停止条件 |
| --- | --- | --- |
| A. 设计与适用可行性 | 以官方资料核对 Log4j2 Android/Desktop、队列、过滤、ClassLoader、许可和进程边界；完成本设计、自检、独立设计审查与适用批准。获 L 级生产授权后，才按实验纪律通过最小真实路径验证库的接入/排空/独立输出，不把实验旁路留作产品接口。 | 无产品行为变化；若库无法满足已定无固定容量、独立 sink 或目标平台，则暂停后继生产切换，带证据修订设计，不偷偷换框架或重造 LogHub。 |
| B. 执行与日志职责分离 | A 的设计门与适用库可行性证据已过。按上表将运行槽、lease/job、取消、typed report 与 source drain 从现行混合实现移至对应执行/来源职责；本批暂沿现行日志处理链，只有一个运行状态权威，不新增 Log4j2→LogHub 双链。同步当前状态 UML。 | 同一 run 只准入一次；拒绝零存储 I/O，取消/异常只关闭一次 lease；旧源 drain 后才终结；typed terminal/report 不依赖日志 sink。若出现双运行 owner 或丢失原行为，停批。 |
| C. Host 产品链与 SDK Logger 获取 | B 已验过。Host 配置唯一 Log4j2 链并将当前 App 本地来源、Host 控制的 RunHost transport 与既有 FD 来源、UI/private/MediaStore/Logcat、活动/结束分享及诊断接至该链；同批提供 SDK 原生 Logger 获取并删除 LogHub、自研 raw/processed 处理。产品链只切换一次，不接 Log4j2→LogHub 双链。消费者闭包包括 plugin/host-fixture 中全部 `PluginLogSink` 调用的必要机械适配、Host 集成测试和 API dump；不迁移真实插件。实现时更新当前 UML；目标变化只更新目标 UML。 | Host/SDK Logger 真实进入同一已配置 Context；JVM 与 Android 隔离 ClassLoader fixture 经真实 `PluginContext` 取得 Logger 后恰好到达 Host Context 一次，且 `log4j-api` 类身份由 Host/platform loader 共享、插件包无第二份 API 类；App 与 Shizuku RunHost 来源不重复、字段有据；run/非 run、Warn 阈值、slow/failure sink、UI 清屏、完整 private 前缀、MediaStore/private 同源同编码且独立成功/失败、分享/诊断、大日志/双皮肤均满足下方矩阵。任何产品 caller 仍依赖 LogHub、分享等待不终结或日志故障改变 typed 结果，均不过删除门。 |
| D. v2 真实插件部署 | 只在真实部署者出现时决定其跨进程接入与插件侧用法；本批不预造 wire/ABI，也不要求修改现有 Diagnose 或其它插件。 | D 不作为 C 删除 LogHub 的前置；未部署的插件日志不宣称已进入 App UI/导出。 |

#### C 的 owner、生命周期与失败语义

- **Host 配置与 SDK**：App 主进程的配置 owner 在 `AppContainer`/`:shared`；Host 的各组件和 SDK 所得 Logger 均从该进程同一配置 Context 取得。SDK 的 `plugin-devel/api` public surface 返回 `Logger` 并定义 `BarrierResult`、只读 `BarrierWaitHandle`、`BarrierCapableMessageFactory` 与 `awaitFlushed()`；`PluginContext` 不增加第二个 Logger wrapper 或接收逐条日志。`:shared` 提供 Host internal factory/message/participant/completion 实现。`HostContextualLogger` 必须把 delegate 相同的 `messageFactory` 传给 wrapper superclass，不替换为 `ParameterizedMessageFactory`；LoggerContext 通过 Host factory 创建 delegate Logger。隔离 ClassLoader 从 Host/platform loader 共享唯一 `org.apache.logging.log4j` API 类身份，插件包不含第二份 API。批次 C 机械适配旧 `PluginLogSink` caller、相关 Host 集成测试及 SDK API dump；不迁移真实插件。Logger 获取前配置未就绪应明确失败，不能默落到另一默认 Context；任意独立 Context 不具备 Host factory 时 `awaitFlushed()` 返回 `Unavailable`。
- **执行与来源**：`RunSessionCoordinator` 继续独占唯一 run slot、job、取消、typed terminal/report 与 lease；它向 Host Logger 写普通摘要，不把日志失败映射为执行失败。Android Binder/Shizuku `KrpcTransport` actual负责carrier连接与断连；独立 `RunHostLoggingRpc` 负责worker日志Flow，平台文件actual单独持有PFD/ref资源。旧logging-only source sequence/cursor/final marker与2a02e8dc自研TransportEndpoint/EVENT-REQUEST-RESPONSE目标均被取代，不保留第二份顺序或drain authority。`awaitFlushed()` 复用既有 run cancellation/deadline，不创建独立 timeout/deadline。App 收到普通远端LogRecord后只映射并写入一次自己的 Log4j2 链。
- **处理与输出**：Log4j2 Logger/Filter/Layout/AsyncAppender 承担记录接收、统一阈值、编码及中央到各 sink 的独立排队，不建 LSPrivilege 通用 dispatcher。Host 只写 Android UI 投影、应用/private run 文件、MediaStore、Logcat 的平台 Appender/adapter，以及按 private run 文件稳定完整前缀执行 share/diagnostic 的消费者。private run file 与 MediaStore appender 消费同一组 run-filtered 产品事件并按相同编码规则独立输出；MediaStore 不读 private file。各输出文件/sink 故障只锁存自身失败并完成自身等待者为失败；其它输出和 typed 执行继续。private file 失败不阻止 MediaStore；MediaStore 失败不阻止 private file 或依赖 private file 的分享；慢 MediaStore 不阻塞中央、private、UI、Logcat 或 slot release。中央停止先关闭准入并等待已接受记录的 drain，再终结 Context；超时/故障明确返回未完成，不伪造所有 sink 完整。run 文件的活动分享必须在其队列中的有序完成点后冻结已 flush 的完整行字节长度；结束分享等待该文件实际 close 结果。等待只在请求方发生，不能占用中央/执行锁；失败后分享/诊断显式失败或注明 partial，不能无限等待。

#### C 的逐文件/模块边界

以下是当前真实调用者的实施账本；同一行是一个职责组，不表示其中每个文件都必须改写。新增 caller 须先补到同一设计，再审受影响差异；未列的业务代码保持冻结。

| 职责 | 当前路径与 C 动作 |
| --- | --- |
| Context/装配 | `logging-runtime/src/jvmSharedMain/kotlin/org/lsposed/lsprivilege/logging/runtime/Log4jRuntime.kt`、`logging-runtime/build.gradle.kts`、`app/src/main/kotlin/org/lsposed/lsprivilege/AppContainer.kt`、`app/build.gradle.kts`：把手工 Context 的配置与 Logger 获取定为一处，装配 Android 输出；不加第二产品链。 |
| SDK 原生 Logger 与屏障能力 | `plugin-devel/api/src/main/kotlin/org/lsposed/lsprivilege/plugin/api/PluginRuntimeContracts.kt` 与 public barrier contracts/API dump：`PluginContext.logger(name)` 仍返回原生 Logger；新增最小 `BarrierResult`、只读 `BarrierWaitHandle`、`BarrierCapableMessageFactory`、`Logger.awaitFlushed()` surface，依赖 `log4j-api`。`:shared` 的 `HostContextualLogger.kt` 透传 delegate 同一 `messageFactory`；`:shared` Log4j runtime 持有 internal factory/message/participant/completion/ack 实现，调用者看不到 Host 完成能力。更新相关 Host 集成测试和 API dump；隔离 ClassLoader fixture 验证共享 API 类身份与真实 `PluginContext` Logger 恰好一次到达 Host Context；不迁移真实插件。 |
| 执行与 UI 投影 | `app/src/main/kotlin/org/lsposed/lsprivilege/core/run/RunSessionCoordinator.kt`、`app/src/main/kotlin/org/lsposed/lsprivilege/domain/run/{RunSessionState,RunSessionPort,RunBackendUseCase}.kt`、`app/src/main/kotlin/org/lsposed/lsprivilege/ui/viewmodel/RunViewModel.kt`、`app/src/main/kotlin/org/lsposed/lsprivilege/ui/screen/run/{RunUiState,RunPage}.kt`：执行状态仍由 coordinator 产生；日志投影保留固定前缀、稳定行 key、清屏只清 UI 的可见行为，不再借 LogHub 存状态。花括号按每个文件名展开。 |
| 旧处理删除 | `app/src/main/kotlin/org/lsposed/lsprivilege/core/log/{LogHub,KotlinLogConnector}.kt`、`app/src/main/kotlin/org/lsposed/lsprivilege/domain/run/{LogRecord,LogSink,LogDocumentFormatter,LogConnector}.kt`、`app/src/main/kotlin/org/lsposed/lsprivilege/core/run/LogSinkProvider.kt`：删除 LogHub、双流和无消费者的旧日志专属 API；保留 RunHost 完整性所需的 source 合同/映射，不因名字相近一并删除。花括号按每个文件名展开。 |
| RunHost / KRPC / PFD | `app/src/main/kotlin/org/lsposed/lsprivilege/core/run/RunDispatchPort.kt`、`app/src/main/kotlin/org/lsposed/lsprivilege/core/runhost/{RunHostController,RunHostProtocol}.kt`、`app/src/main/kotlin/org/lsposed/lsprivilege/data/log/FdLogConnector.kt`、`app/src/main/kotlin/org/lsposed/lsprivilege/data/runhost/client/{AndroidRunHostDispatchAdapter,RunHostLogConnector,RunHostLogCursor,AppRunHostClient,ShizukuRunHostClient}.kt`、`app/src/main/kotlin/org/lsposed/lsprivilege/data/runhost/wire/RunHostBinderEndpoint.kt`：保留每session独立 `RunHostLoggingRpc.connect(runId, generation, ...)` 的现有实现事实；Session owner在归属producer前建立，并在Cleaning中统一关闭logging call。run execution/control待AttackRun bounded Session exact mapping，不由日志设计规定。Android Binder/Shizuku实现 `KrpcTransport`，平台文件托管actual单独交接PFD并仅向RPC提供Host逻辑引用。删除旧日志sequence/cursor/terminal marker与自研通用EVENT/REQUEST/RESPONSE；JNA/native ABI不变。花括号按每个文件名展开。 |
| Android 输出/消费者 | `app/src/main/kotlin/org/lsposed/lsprivilege/data/run/{AndroidLogSinkFactory,AndroidRunPresentationAdapter}.kt`、`app/src/main/kotlin/org/lsposed/lsprivilege/data/diagnostics/AndroidDiagnosticReportBuilder.kt`：将 UI/private/MediaStore/Logcat 输出和 share/diagnostic 前缀接到 Log4j2；保留导出目录、URI 清理、故障可见语义。花括号按每个文件名展开。 |
| Host 其它来源 | `app/src/main/kotlin/org/lsposed/lsprivilege/ui/MainActivity.kt`、`app/src/main/kotlin/org/lsposed/lsprivilege/ui/util/AppIconCache.kt`、`app/src/main/kotlin/org/lsposed/lsprivilege/ui/component/dialog/Dialog.kt`、`app/src/main/kotlin/org/lsposed/lsprivilege/ui/component/markdown/GithubMarkdown.kt`、`app/src/main/kotlin/org/lsposed/lsprivilege/data/settings/{DataStoreAppSelectionRepository,DataStoreOperationalPreferencesRepository,DataStoreUiPreferencesRepository}.kt`：把现有 `android.util.Log` 生产调用接到各组件 Logger，覆盖非 run 来源；花括号按每个文件名展开。 |
| 验证与图 | `logging-runtime/src/jvmTest/kotlin/org/lsposed/lsprivilege/logging/runtime/Log4jRuntimeTest.kt`、`plugin/host/src/jvmTest/kotlin/org/lsposed/lsprivilege/plugin/host/SdkHostPackageIntegrationTest.kt`、现有 `app/src/test` 的 LogHub/connector/coordinator/RunHost 测试、`app/src/androidTest` 的 MediaStore/RunPage/App-Shizuku 测试、`tools/kotlin_architecture_d0.py`、`docs/development/full-process-uml.md`：改为新链的行为断言及删除边界；当前 UML 只在源码落地同批更新。 |

`FlowLuaImpl`、`SequentialFlow`、`BackendFlowInput`、`PluginBackendFlow` 与现有 Diagnose/JNA/native/插件源码只在真实 Host 接口改动导致编译必需时做机械调用适配；不重设计其内部日志策略。旧 `GLLOG2`、`commitId`、raw/processed 队列与 barrier 是历史实现；仅保留真实消费者需要的查看、保存、自动导出、分享、来源和失败行为。SDK 新方法虽暂未由现有插件使用，其消费者是已批准的 SDK 调用者合同；必须在 Host 集成测试中由真实 `PluginContext` 调用，不能留下只编译不接线的空接口。

#### C 的验证矩阵与门禁

| 层 | 要证明的可观察结果 |
| --- | --- |
| JVM/SDK | 同一 Host 配置下，从 Host 组件及 JVM 隔离 ClassLoader fixture 的真实 `PluginContext` 取得不同命名的原生 Logger，各发一条，均只到已配置测试 Appender 一次；`log4j-api` 由 Host/platform loader 提供单一类身份，插件包不含第二份 `org.apache.logging.log4j` API；机械适配 plugin/host-fixture 所有 `PluginLogSink` 调用，更新 SDK ABI dump 和 Host 集成测试。停止/重启后不落入旁路默认 Context。验证 level/filter、字段冻结、中央与 sink 无固定容量队列、drain/timeout、慢/失败 sink 隔离和等待者终结。 |
| App unit/architecture/build | 真实 RunSessionPort→coordinator→RunHost adapter 的 accepted/reject/cancel/typed terminal；`RunHostLoggingRpc.connect`双向Flow只含`WorkerLogItem.LogRecord/BarrierRequest`与`HostLogReply.BarrierResult`；App reader按Flow顺序快速投递LogRecord，在BarrierRequest后插入local barrier并继续读，所有参与sink ack/fail后回同ID结果；peer death/call cancel令未决barrier incomplete，不重连/重放/改typed结果。Warn 阈值过滤 Info 摘要而不改 typed report；无 LogHub产品caller、专用日志cursor/pending状态及无消费者旧接口。按工程规范 §8.1 执行适用host、Kotlin/API、architecture和Android debug/release build；仅涉及native/构建的实际改动才跑对应门。 |
| API 35 ARM64 AVD | 同一APK的App/Shizuku worker、Android KrpcTransport actual与绑定runId+generation的每session logging call；验证call先于execute建立、RunSessionOwner持有；单waiter取消、run cancel/deadline、peer death与worker close语义及正常关闭次序；SDK Host Logger及隔离ClassLoader fixture；普通worker日志先于BarrierRequest被App接受，App reader不等sink继续收件，所有sink ack/fail后回BarrierResult；barrier message保留同一Log4j AsyncAppender path并到所有leaf，快sink继续、慢sink只堵自己，file force/fsync后才ack。其余既有覆盖：应用文件有run/非run，run private file与MediaStore从同一run-filtered事件按同编码规则生成字节一致结果但独立异步、不互读；各sink慢/失败隔离；拒绝启动零I/O；PrefixBarrier活动/结束分享和诊断只复制稳定path/exact byte length完整行前缀；>10 MiB、UI清屏和进程死亡partial。记录APK与设备条件，不把UI/文件存在当端到端成功。 |
| 真机 | `gl-f47` 的 automatic export/最终产品验收及任何设备依赖行为仍须在指定真机取得原判据证据；AVD/JVM/设计审查不替代。未运行保持 `NOT_RUN`，不宣称真攻击 backend 或 root 成功。 |

**作者自检反例**：非 run UI 事件与两条 RunHost run 事件并发进入 App，慢 MediaStore 排队，用户随即分享该 run。若中央链在执行接收前预过滤一条、把跨进程 terminal 当成所有 Appender 已写完、或分享扫描未固定 private 文件长度，消费者会看到缺行、半行或非 run 混入；若 MediaStore 从 private file 复制，则其延迟/失败会错误耦合分享与私有保存。批次 A/C 必须分别证明事件字段在交接前冻结、源终结前 drain、App 单一接收序、run private 与 MediaStore 同源同编码且独立异步/失败、慢 MediaStore 隔离及 private 完整前缀；不足时停止 C 的删除门，不将 typed terminal 改成等待最慢 sink。当前尚无这些产品实验 PASS。

## Decisions

<a id="record-gl-s7q"></a>

## P-LOG-X-001 / P-LOG-IO-001：v3双流、独立sink与LogConnector

<!-- migrated-source: 043fdf6a Beads gl-s7q description -->
2026-11-21迁入的共享设计记录，不是新的执行任务。closed仅表示该记录收录完毕，不表示业务实现、新批准或门禁通过。
现行v3加LogConnector，旧v2.1 journal/GLLOG1/旧容量拓扑不再现行；真实设备与最终automatic export验收仍见gl-f47。积压OOM/host死亡/慢sink拖累的实测重访条件完整保留。

<!-- migrated-source: design gl-s7q -->
<!-- source: f882e670:docs/plan/backend-root-execution-unification-plan.md:L1622-L1741 -->
###### 2026-11-06 用户裁定：v3 双流＋独立 sink 积压（当前唯一实施候选）

用户明确采用全流式双流模型，进一步要求未处理流和已处理/分发流尽最快速度推进，慢 sink 的积压归各 sink 自己；`RunReport` 的日志展示只是一组普通 Info 行，用户的全局阈值高于 Info 时不显示也不导出这些行。此裁定定点取代 v2.1 的 64 KiB/15-slot chunk、staging/finalized journal、bounded viewport、terminal后二次 MediaStore copy、恢复状态机及其 45 行旧 candidate ledger；旧 design-critic 的零阻断结论不自动批准 v3。

```text
Kotlin / Native / Shell -> RunHost typed onLog -> raw Channel.UNLIMITED
    -> one LogHub processor: validate, threshold, monotonic commit order, encode once
    -> processed Channel.UNLIMITED
    -> one nonblocking dispatcher
         |-> UI sink Channel.UNLIMITED -> full append-only rows + keyed LazyColumn
         |-> private file sink Channel.UNLIMITED -> buffered append stream
         `-> optional MediaStore sink Channel.UNLIMITED -> buffered append stream
```

这里的两个主流分别是 raw 与 processed；dispatcher 只做同一 immutable processed event 的非阻塞 `trySend` fan-out，不等待任何 sink `write/flush/close`，也不运行第三套 formatter/排序。不能用零缓冲 `SharedFlow.emit()`：它会等待最慢订阅者，违背用户要求。各 sink worker 是各自 I/O/展示资源的 owner；积压队列属于各 sink，不设人为记录数/累计字节上限。`Channel.UNLIMITED` 仍受进程实际内存约束，持续慢于 producer 的 sink 会在自身队列积压；这项成本是用户在获知 raw 无界积压与最慢 sink 代价后选定的不同权衡，不把它写成固定容量或吞吐保证。技术债 owner=`P-LOG-X-001/批次02`；若 >10 MiB gate出现OOM、应用/host因积压死亡或慢sink阻塞其它sink，下一批必须以实测trace重新裁定容量/磁盘spool，而非悄悄加隐藏阈值；本批不得把这种故障写成产品成功。

1. **接入与顺序控制**：保留现有 RunHost 的 runId/generation、单 record 8 KiB、单 parcel 12 KiB、source sequence递增与非法record诊断；删除 `MAX_QUEUED_LOGS=256` 及 producer/client/snapshot的累计条数上限。唯一raw FIFO事件联合为`Start(token, immutable SinkSet)`、`Record(token, validated record)`、`UiClear(token)`、`FileBarrier(token, completion)`、`End(token, phase)`；所有操作，包括clear/share/terminal，都经同一raw→processed→dispatcher顺序，没有第二控制队列。`SinkSet`仅含本次run的UI、private-file、可选MediaStore producer handles，不是registry；不把 Binder callback、native fd 或 typed report对象当作 sink。
2. **处理与跨run**：唯一 processor以 raw channel 的接收线性化顺序分配 commitId和 elapsed、应用冻结的 level阈值、调用一次 formatter 得到 immutable record row，再 `trySend` 到 processed channel。整个步骤不等待 sink，也不按不同进程的 source timestamp重排。LogHub必须在释放旧active run槽之前把旧run全部Info摘要及`End`按序写入raw；下一run的`Start`只能随后入队。processed dispatcher在匹配token的`Start..End`区间按 FIFO 把同一个event引用`trySend`到该run的SinkSet；`End` fan-out后立即detach该集合，但旧worker自行排空自己的queue，新`Start`必须在processed FIFO中旧`End`之后生效。每个sink发布、first-failure warning与UI state更新都带token，旧run迟到worker不能污染新run；同一encoded bytes不按sink重复复制。
3. **`RunReport`**：Flow继续拥有 typed `RunReport`，供 terminal、产品成功及非日志的执行结果读取；它不能改成仅靠文本重解析。LogHub在收到 Flow 完成事实后把既有 capability/diagnostic/primitive/dispatch/Payload/Finish/cleanup/terminal/product-success 摘要转成**九条普通 Kotlin/Info raw records**，按完全相同的 threshold、commitId、formatter和fan-out处理。没有独立 report renderer、report bypass或 report 专用 sink event；阈值为 Warn/Error 时，这九条 Info 在 UI、private file、MediaStore 与manual/diagnostic日志中都不存在。terminal phase与typed `RunReport` 本身仍独立于日志阈值。
4. **文件格式**：旧 GLLOG1 的 typed report trailer不能在 Info 被过滤后偷偷保留完整 report。新写入的日志使用下述唯一`GLLOG2`物理语法，`LogDocumentFormatter`独占所有row literal/escape规则；已有GLLOG1文件只按首行识别为历史版本，当前app不解析、不迁移，也不混用GLLOG2 formatter。File与MediaStore接收相同ordered encoded rows，各自写自己的buffered stream；不再构造完整文档`ByteArray`或terminal后二次copy。
5. **sink 生命周期与failure**：run接受时先创建 UI 与private-file sink，按 frozen setting决定是否创建 MediaStore sink，再投递 Start。每个sink按自己的 queue FIFO消费；失败只锁存本sink首次故障、取消并丢弃未消费积压，逐一完成其中等待的Barrier/End completion为失败，其他sink和两个主流继续。dispatcher无法投递Barrier时立即完成其completion为失败；成功/失败/取消/关闭都exactly-once完成，share/diagnostic不会无限等一个已死sink。processor或dispatcher意外终止时停止接受并关闭关联channels/等待者，不留下继续积压而没有consumer的流。End使每个sink写剩余记录、session/end、一次flush、一次close；LogHub/Flow terminal发布不等待最慢sink。输出是streaming prefix；`terminal_received`只表示该sink收到End，不证明close成功或已持久化。
6. **UI增量存储**：UI sink保留本次run全部已处理行，不设viewport淘汰。一个app-scoped append-only `ArrayList<LogRecord>`由UI sink独占写入，按批`addAll`；它只向`RunSessionState`发布普通只读view `LogRowsSnapshot(backingRows, fixedSize, token, revision)`，snapshot固定旧prefix长度、只能按index读取，不暴露可变集合。`LogRowsSnapshot`的identity/equality/hashCode只使用token/revision/size等O(1)标量，不递归比较或打印完整backingRows。旧snapshot的prefix从不修改，`UiClear`在UI sink FIFO位置切换到新的backing list，因此旧snapshot仍稳定；读写通过同一个轻量锁保护。`RunViewModel`只透传snapshot，不对完整历史`map`；两个renderer的keyed `LazyColumn.items(count)`按index读取，只转换/解析可见行。append摊销O(1)/record，snapshot O(1)，visible get O(1)，没有每条`entries + record`或全量重映射。页面重建直接订阅最新snapshot，无incremental handshake漏行。`UiClear(token)`在UI sink FIFO内清除其前全部rows；clear后的新row正常出现，private/MediaStore不清。UI queue与历史使用相应内存，不作固定容量承诺。
7. **分享/诊断**：private-file sink始终启用。活动期请求`FileBarrier(token, completion)`，file sink在此前row写完后flush并完成`{stablePath, exactByteLength}`；文件位于app-private稳定路径，本批不rename、不rotate、不在本次run可能的reader前删除。分享/诊断只复制这个长度的前缀到自己的目标，后续append不会进入本次快照，copy使用`use`在取消/错误时关闭文件handle。terminal后异步等待file sink处理End，再分享/复制文件；这些等待只发生在发起操作的coroutine，绝不阻塞processor、dispatcher、Flow或其它sink。sink失败时所有未完成barrier请求显式失败。不需要staging/rename/refcount/recovery状态机；进程死亡可能留下partial文件。
8. **导出**：自动导出只在本次run启用时订阅processed stream，直接写MediaStore buffered output，不读取private file。慢provider仅让MediaStore sink queue积压，不拖慢UI/file或processor。保留已有失败独立于产品结果的原则；失败文件允许是不完整prefix，不将其解释为攻击失败。无额外 logcat sink、数据库、Paging、PFD/batch wire、第二日志中枢或测试专用spam backend。

**当前验收**：用正常run路径发送16,384条640-byte ASCII记录（大于10 MiB）并确认全部合法记录和唯一terminal按顺序进入各启用sink；再以100,000短记录证明snapshot构造、StateFlow发布与ViewModel投影不复制旧prefix，ArrayList整体扩容搬迁总量为O(N)、每条append摊销O(1)，可见行只按index读取。Warn阈值下九条Info report行在所有日志sink均为零而typed `RunReport`与产品成功值不变；阻塞MediaStore fake时，processor/dispatcher可继续把terminal投递给UI/file并完成两者，不等待MediaStore；再检查旧run End排队后立即新run Start、UiClear前积压行不复现、手动Barrier成功/失败/取消exactly-once、文件/media成功时byte identity、每个sink故障隔离、进程死亡partial与close失败不伪称成功。App与Shizuku真实Diagnose smoke分别证明执行域链路，不能代替10 MiB端到端transport证明。性能以无逐行flush、无O(n²) UI append与慢sink不阻塞其它sink的可复现测试为判据，不引入任意吞吐数字或隐藏容量上限。

`GLLOG2` exact grammar（UTF-8、每个物理row恰好一个结尾LF，字段顺序固定）：

```text
GLLOG2
meta\trun_id=<runId>\tgeneration=<generation>\tbackend=<backendKey>
entry\tcommit_id=<positive Long>\torigin=<Kotlin|Native|Shell>\tlevel=<Verbose|Debug|Info|Warn|Error>\telapsed_ms=<nonnegative Long or ->\tmessage=<escaped body>
session\tphase=<RunSessionPhase.name>
end\tterminal_received=true
```

上述代码框每个显示行实际都以单个LF结束，显示的`\t`表示文件中的TAB而不是反斜杠+t；真实文件按该顺序写入header、零或多条entry、terminal时的session/end，最后也有LF且不插入空行。`runId`/`backendKey`与message沿用唯一formatter的反斜杠、CR、LF、TAB转义（分别为`\\`、`\r`、`\n`、`\t`），允许既有受验证SGR原字节；其他内容不被重新解析。未接受run的手动分享沿用`run_id=-/generation=0/backend=-`及两条既有greeting的相同formatter，greeting的commitId固定为1、2且后续idle条目递增，避免让原有idle分享失效。活动期Barrier prefix可以没有session/end；close失败即使已经写入`terminal_received`也仍只是failed/partial sink产物，绝不把marker当持久化证明。formatter/unit、private sink与MediaStore parity都用同一逐字节authority。

**exact source scope**：用户批准后，同批将存活的 `RunLogLevel/Origin/Draft/Record/Emitter`、`RunLogSink*`、`RunLogFormatConfig/DocumentIdentity/DocumentFormatter`、`RunLogMediaStoreGateway` 机械更名为相应 `Log*`；保留有运行域语义的 `RunHost*`、`RunSession*`、`RunReport`、`RunUi*`、`RunCancellationView`。4个日志源码文件和2个同名测试文件随符号更名，额外8个caller已加入ledger；定点只读复评（2026-11-06）无新增架构阻断。只按本计划同名 batch 的 v3 ledger 行实施：`LogSink.kt`、`LogDocumentFormatter.kt`、`LogRecord.kt`、`RunSessionState.kt`、`LogHub.kt`、`AndroidLogSinkFactory.kt`、`BackendRunSessionAdapter.kt`、`AndroidDiagnosticReportBuilder.kt`、`RunSessionPort.kt`、`RunBackendUseCase.kt`、`AppContainer.kt`、`RunHostProtocol.kt`、`RunHostLogCursor.kt`、`RunHostSnapshot.kt`、`RunHostService.kt`、`LSPrivilegeUserService.kt`、`RunViewModel.kt`、`RunUiState.kt`、`RunPage.kt`，以及 ledger逐路径列出的现有测试、architecture fixture、wire/UML和当前进度文档。发现额外caller先补ledger并定点复审；本批不触碰真实攻击 backend。

**v3 design-critic沿革**：`2026-11-06 v3首轮 | 总判=仍需修订 | 阻断=3`；V3-01=跨run旧worker/clear/Barrier终结，V3-02=UI全量List复制，V3-03=GLLOG2字节语法。`2026-11-06 v3定点复评 | V3-01..03 CLOSED | 总判=可进入用户最终确认及production source gate | 阻断=0 | 重要=1`；V3-PERF-01要求把“旧row零复制”限定于snapshot/StateFlow/ViewModel并使用O(1)标量identity，本节已定点修订。此评审只有设计证据，不包含Gradle、AVD或>10 MiB运行PASS。

- 原已完成步骤、批准与运行证据：见 Beads `gl-s7q` notes 的迁移前记录；本设计不维护进度checkbox。

**2026-11-06 统一 sink 定点更正（用户直接授权立即实施且明确免评审）**：上一实现的单个`LogSinkFactory`打包`file/mediaStore`，UI由`LogHub`单独构造，导致生命周期和fan-out仍硬编码三个字段；这与“各sink独立积压、统一分发”的模型不一致。本更正只改当前批次已列出的`LogSink.kt`、`LogHub.kt`、`AndroidLogSinkFactory.kt`、`AppContainer.kt`、三个相应单元/设备测试、Diagnose smoke、§11.14 UML及本计划/进度投影，不修改GLLOG2字节语法、RunHost wire、Flow/Report语义、真实backend或构建系统。`LogHub`构造器改为`List<LogSinkFactory>`；每个factory代表UI/private-file/MediaStore之一并在run接受时至多创建一个sink。UI也经factory创建，三者以带role的同一binding列表由dispatcher分发Start/Entry/End；`UiClear`只到UI、`FileBarrier`只到private-file。private-file的completion仍由具名role取得而非第二日志通道，MediaStore关闭则不创建sink；单sink失败不阻塞其它worker。验证沿用104项debug/release unit、architecture、10 MiB MediaStore/两皮肤UI/App-Shizuku AVD gate，并补核factory列表缺失/重复role、active barrier和慢sink隔离。免评审决定仅覆盖本次sink结构更正，不放宽LS-V1的既有未关闭门。

- 原已完成步骤、批准与运行证据：见 Beads `gl-s7q` notes 的迁移前记录；本设计不维护进度checkbox。

**2026-11-06 用户二次简化裁定（LS-I3，直接实施）**：LS-I2把统一分发误推成LogHub构造器必须持有factory列表，增加了`LogSinkFactory`/`LogSinkContext`及factory-role校验。实际每次run的file/MediaStore由Android data adapter依据冻结的`LogSinkRequest`创建好，再作为`List<LogSinkBinding>`直接传给`LogHub.start`；LogHub仅在接受run后创建与自身StateFlow相连的UI sink，并将它加入同一列表。LogHub构造器只接收formatter，不保留factory；分发、End、UiClear、FileBarrier仍走原双流/role规则。`start`拒绝时必须abort预构造的外部sink，Android worker在收到Start前不得打开文件/MediaStore，以免拒绝run产生副作用；接受后单sink故障仍只报普通Warn，不改变Flow或产品结果。范围限于本批已列出的LogSink/LogHub/Android sink/BackendRunSessionAdapter/AppContainer、对应unit/AndroidTest、backend README、§11.14 UML与本计划进度投影；GLLOG2/RunHost/Native/真实backend均不动。验证覆盖拒绝run零I/O与abort、active barrier、慢MediaStore、>10 MiB parity、双皮肤及App/Shizuku AVD。此裁定取代LS-I2的**构造器factory**形态，但保留其**统一binding列表分发**结果。

- 原已完成步骤、批准与运行证据：见 Beads `gl-s7q` notes 的迁移前记录；本设计不维护进度checkbox。

**2026-11-06 用户对 LS 准出更正**：`verifyDebugNativeArtifacts`、`verifyReleaseNativeArtifacts` 被裁定为不必要检查，直接删除 Gradle task/class、CMake target manifest 生成及 AGP 参数，不以空 manifest 或跳过标志伪造 PASS；`nativeBuildAndroid` 改为实际构建 debug/release 两个 variant 并保留现有 JNA distribution gate。历史 `NATIVE_ARTIFACTS=PASS` 与 manifest 缺失失败均保留为发生过的证据，不再作为当前 LS-V1/V2/V3 的待修 producer 工作。LS 准出继续要求已有 debug/release 104项 unit XML、native host 30项、architecture、>10 MiB 私有文件与 MediaStore parity、双皮肤 UI 以及 App/Shizuku Diagnose AVD 证据；本次 build-logic 变更后重新执行双 variant 构建与适用 source gate，不把 assemble 叫作 ELF/ABI/JNI 精确核验。范围仅 app/root Gradle KTS、app CMake manifest 尾段、AGENTS 当前普通门、§11.8 UML、introduction 当前指针及主/剩余/roadmap 进度投影；不修改 Diagnose JNA ABI、日志流或真实攻击 backend。

**LS-I3本轮证据（2026-11-06）**：`./gradlew :app:compileDebugKotlin :app:compileDebugAndroidTestKotlin --console=plain` exit=0；`./gradlew :app:testDebugUnitTest :app:testReleaseUnitTest :app:verifyDebugUnitTestXml :app:verifyReleaseUnitTestXml nativeTestHost --console=plain` exit=0，debug/release各`UNIT_TEST_XML=PASS FILES=34 TESTS=104 FAILURES=0 ERRORS=0 SKIPPED=0`、native=`NATIVE_TEST_HOST=PASS TOTAL=30 FAILED=0`；architecture verify exit=0、`D0_VERIFY=PASS ARCH_VIOLATIONS=0 ... UNCLASSIFIED=0`；debug/test APK构建与安装均exit=0。首次AVD storage测试是测试迁移遗漏MediaStore `Start`事件，literal=`FAILURES!!! Tests run: 7, Failures: 2`（`adb`自身exit=0）；补齐测试Start后重建、重装，最终storage/MediaStore/两皮肤UI exact class=`OK (7 tests)`，App和Shizuku Diagnose exact class分别=`OK (1 test)`，三者`adb` exit=0。新增测试核对预构造并abort的Android sink未创建私有目录、未调用MediaStore insert。`nativeBuildAndroid`的manifest producer缺口未修改，LS-V3普通门保持未关闭；本轮没有真攻击backend和root成功主张。

**统一sink更正的最终树验证（2026-11-06）**：clean后`./gradlew :app:assembleDebug :app:assembleDebugAndroidTest --console=plain`=`BUILD SUCCESSFUL in 7s`、exit=0；`./gradlew :app:testDebugUnitTest :app:testReleaseUnitTest :app:verifyDebugUnitTestXml :app:verifyReleaseUnitTestXml nativeTestHost --console=plain`=`NATIVE_TEST_HOST=PASS TOTAL=30 FAILED=0`且debug/release各`UNIT_TEST_XML=PASS FILES=34 TESTS=104 FAILURES=0 ERRORS=0 SKIPPED=0`、exit=0；architecture verify=`D0_VERIFY=PASS ... ARCH_VIOLATIONS=0 ... UNCLASSIFIED=0`、exit=0。AVD重新安装本次debug/test APK，storage/MediaStore/两皮肤UI exact class=`OK (6 tests)`，App/Shizuku Diagnose exact class各=`OK (1 test)`，三命令均exit=0。现有unit同时拒绝缺失/重复role，证明`UiClear`/`FileBarrier`不会泄漏至MediaStore。`nativeBuildAndroid`的两个manifest路径在本次clean+assemble后仍缺失；未动该build producer，原失败门继续开放。


历史审批/实际证据见 Beads [gl-s7q](design.md#record-gl-s7q) notes（原文保留，不作为实时状态副本）。

**历史普通门失败（已按用户裁定退役）**：`./gradlew nativeTestHost nativeBuildAndroid verifyDebugUnitTestXml verifyReleaseUnitTestXml --console=plain`及重试`./gradlew nativeBuildAndroid --console=plain`均exit≠0，Gradle `VerifyNativeArtifactsTask.manifestFile`输入`build/app/native-artifacts/{debug,release}/manifest.tsv`不存在。CMake的`file(GENERATE)`只在configure时产出该路径，而AGP的`app/.cxx` configure cache在`./gradlew clean`后仍在、`build/`下manifest已被清除；单独`externalNativeBuildDebug/Release --rerun-tasks`不会恢复该输入。此段仅保留当时失败事实；本次用户已删除这两个 verifier 与仅服务它们的 manifest，不再排队修 producer，也不把历史失败改写为 PASS。

**LS 最终收口证据（2026-11-06）**：旧任务在本轮 `./gradlew clean --console=plain` exit=0 后，`./gradlew nativeBuildAndroid --console=plain` exit=0、`JNA_DISTRIBUTION=PASS VERSION=5.19.1 ABI=arm64-v8a LICENSE=3 NOTICE=ABSENT`、`:app:assembleDebug`/`:app:assembleRelease`/`:nativeBuildAndroid` 均实际执行、`BUILD SUCCESSFUL in 31s`；构建任务图不再出现 `verifyDebugNativeArtifacts` 或 `verifyReleaseNativeArtifacts`。`./gradlew :app:testDebugUnitTest :app:testReleaseUnitTest :app:verifyDebugUnitTestXml :app:verifyReleaseUnitTestXml nativeTestHost :app:assembleDebugAndroidTest --console=plain` exit=0，debug/release 各 `UNIT_TEST_XML=PASS FILES=34 TESTS=104 FAILURES=0 ERRORS=0 SKIPPED=0`、`NATIVE_TEST_HOST=PASS TOTAL=30 FAILED=0`。architecture verifier exit=0、`D0_VERIFY=PASS ARCH_VIOLATIONS=0 ... UNCLASSIFIED=0`。本次 debug/test APK 重新安装到 `emulator-5556` 均为 `Success`；storage/MediaStore/两皮肤 UI exact class=`OK (7 tests)`，App 与 Shizuku Diagnose exact class各=`OK (1 test)`，三次 adb 命令 exit=0。新的 build gate 只证双版 APK 构建与 JNA distribution，不证被删除 verifier 的 ELF/ABI/JNI 精确集合；LS-V1/V2/V3 按用户修订准出关闭，真攻击 backend 和产品 root 仍未接通。

<a id="p-log-x-001-batch-03"></a>

##### P-LOG-X-001/批次03 LogConnector、动态 source 与全局顺序（已完成）

**沿革/取代说明（2026-12-04）**：本节原来的 RunHost sequence、cursor、terminal marker 及其 connector验收不再是当前目标；由上方“Host 内部 kotlinx-rpc 日志服务”合同取代。保留以下内容仅记录此前日志 ingress/sink合同与证据，不得据此实现旧日志wire，也不与新的单一worker→App logging Flow并行保留第二套顺序authority。

###### 取代与保留

本批只重构日志 ingress，不改已经完成的双流/sink 结果：仍只有一个应用 `LogHub`，raw 与 processed 使用 `Channel.UNLIMITED`，每个 sink 有独立 unlimited queue；`RunReport` 摘要仍只是普通 Info 行并服从统一阈值，typed report 仍是产品结果 authority。旧的 Flow/RunHost client 直接调用 `(LogRecord) -> Unit` 入口被统一 connector 取代。

###### 最小 connector 合同

```kotlin
sealed interface LogConnectorEnd {
    data object Drained : LogConnectorEnd
    data class Incomplete(val reason: String) : LogConnectorEnd
}

interface LogConnector : AutoCloseable {
    suspend fun collect(emit: suspend (LogDraft) -> Unit): LogConnectorEnd
}
```

- `LogDraft` 是尚未全局提交的来源记录；只有LogHub single processor创建 `LogRecord`、`commitId` 与run-relative `elapsedMs`。`LogConnectorEnd` 只报告日志source是否完整drain，不进入 `RunReport` 或产品成功。
- LogHub拥有独立run-scoped `CoroutineScope(SupervisorJob + background dispatcher)`。attach为connector启动一个collect job；**正常detach不先调用 `close()`**，而由producer owner先停止新写入并形成该source的完成条件，LogHub/forwarder等待collect返回 `Drained/Incomplete`，随后才调用 `close()` 释放reader/transport资源并移除job。`close()` 是终结释放，不是正常stop请求；只有run abort/coroutine cancel才允许取消collect并提前close，此时结果视为partial/incomplete。
- `KotlinLogConnector` 的producer/write-side owner是Flow或producer coroutine group；owner调用implementation-private `finishInput()` 关闭内部channel写端，collect排空channel后返回 `Drained`。producer throw/cancel先关闭写端并保存reason，collect排空已接受draft后返回 `Incomplete`。
- `FdLogConnector` 的write-side owner是native binding或shell child；正常顺序固定为stop producer→join thread/reap child→关闭write fd→reader读至EOF并处理完整尾行→collect返回→关闭read fd。reader不得为normal detach主动关闭read fd；EOF前peer/error、残缺尾行或read失败返回 `Incomplete`。RunHost forwarder可动态attach/detach多个FD connector，但它不是第二hub，只给每条转发记录分配source-private transport sequence。
- `RunHostLogConnector` 的远端producer owner是App/Shizuku RunHost，应用侧connector只读typed transport。RunHost必须在全部本地Kotlin/FD source drain后发送连续final sequence与terminal-delivery marker；应用collect仅在序列连续且marker到达时返回 `Drained`。typed terminal snapshot仍由callback/poller独立取得，但poller看到terminal不能立即关闭transport：client现有唯一completion deadline负责等待terminal snapshot与日志marker两者；deadline届满、gap/inversion/duplicate、Binder peer death或lifecycle关闭transport而无marker时，connector排空已接收prefix后返回 `Incomplete`。LogHub不另建第二deadline。
- LogHub不认识FD/PFD、AIDL、JNA、shell grammar或具体backend；connector/forwarder负责边界解析与origin/level校验。`Incomplete`或connector throw只提交一条普通Warn/Error draft并继续关闭该source，不改变攻击流程或产品成功。
- reader、raw、processed与sink queue都不设累计记录/字节上限；实际进程资源是唯一物理边界。每行仍服从现有单条wire/parcel/ASCII规则，不把“不限累计”解释成单条消息无限大。

###### 顺序 authority

1. 每个 connector 必须保留自身 source FIFO；同一 native FD、Kotlin channel 或 RunHost transport 内不重排。
2. RunHost transport sequence 只在 `RunHostLogConnector` 内检测 drop、duplicate、inversion 与 terminal delivery，不参与不同 source 的排序，也不成为 UI/file commit ID。
3. 多 connector 的全局顺序以 draft 被 raw ingress 接受的先后为唯一 authority；single processor 按该顺序分配连续 `commitId`。
4. source Unix timestamp、native clock、transport arrival timestamp只作为可选元数据展示/诊断；不回溯重排，不增加 watermark、reorder window 或跨时钟校准。
5. 结束run时，producer owner先停止新写入并关闭write side/发送terminal marker；connector collect先drain并返回end状态，随后owner关闭reader资源。single processor再提交剩余draft、任何Incomplete warning、普通Info `RunReport` 行与End；dispatcher把同一processed order交给所有sink。慢sink只积压自己的queue，不能拖慢connector、processor或其它sink。

###### 批次边界与验收

本批修改 `LogHub`、日志 source contract、App/Shizuku client/RunHost forwarder、Diagnose现有短日志 adapter、相应 unit/AVD fixtures、architecture guard 与唯一日志 UML；不加入 async stress producer、不改变 JNA ABI、不接回真攻击 backend。

验收必须证明：动态attach/detach前缀不丢不重；Kotlin与RunHost两source并发时各自FIFO、global `commitId`连续且只按raw acceptance；Unix时间倒退不导致重排；Kotlin channel partial buffer、FD read suspend/EOF/残缺尾行、transport gap/duplicate/inversion、Binder peer death、close与collect并发均得到唯一Drained/Incomplete结果；terminal snapshot早于callback marker时client仍等待marker，唯一completion deadline届满才把已接收prefix终结为Incomplete；单connector异常不终止其它connector；>10 MiB累计日志经UI/private/MediaStore启用sink保持同一committed order；正常结束必须stop writer→drain collect→close reader→report/End；Info阈值过滤report行时typed `RunReport`不变。

- 原已完成步骤、批准与运行证据：见 Beads `gl-s7q` notes 的迁移前记录；本设计不维护进度checkbox。


历史审批/实际证据见 Beads [gl-s7q](design.md#record-gl-s7q) notes（原文保留，不作为实时状态副本）。



#### 沿用的 Android MediaStore 边界（按 v3 执行）

以下迁自原 R4B/§15.3 中仍有效的平台行为，不重建旧拓扑，不增加验收门。来源：f882e670:docs/plan/backend-root-execution-unification-plan.md，R4B Current contract/runtime 与 §15.3；后继 v3/LogConnector（本文上段）和 typed DataStore（gl-zgp）覆盖旧实现细节。

1. **admission 与平台 I/O 隔离**：sink 创建/接入不得在 run admission、coordinator/LogHub 锁或 producer 路径内执行或等待 MediaStore insert/open/write/flush/close。被拒绝或 already-running 的启动不创建导出资源、不替换当前 run 日志 owner；正常 terminal/abort 与 active slot 释放不等待 provider。
2. **URI/stream 故障清理**：insert 失败没有 URI 可删；insert 成功、open 失败时清理同一孤儿 URI 一次。正常 End 在 open 阻塞期间已入队，open 最终成功后按 v3 FIFO 处理已接受前缀及 End，关闭 stream 一次。此正常 End 路径不覆盖 sink 已失败的情况：失败后仍按 v3 丢弃未消费积压、失败完成等待者。write/flush 后 close 再失败保留首个失败，不重试 close、不产生第二次导出失败通知。provider 已暴露字节只保证有序输出前缀，末行允许不完整；永久阻塞的真实边界仍见 gl-8dj，不伪造 bounded 终结。
3. **结果与诊断分离**：自动导出失败对该 sink 最多发一次 presentation warning，不修改 typed RunReport 或 root/Payload/Finish/cleanup/terminal/product-success 事实；旧 run 迟到通知不污染新 run。
4. **平台可见性/命名**：异常或进程死亡后已写前缀允许可见，不用 IS_PENDING 隐藏 partial；同秒不同 run 的 display name 按 runId/generation 区分。保留实际 text/plain 对应 .log.txt 命名；真实 MediaStore 验收只清理测试自己创建的唯一 URI。
5. **路径与选择器**：新安装默认启用自动导出，目录为 Download/lsprivilege-log；当前值 false 不因归一化变 true。合法 Downloads-relative path 保持，普通相对目录补 Download/，重复 slash 归一；空串和 . / .. traversal 回默认。picker 接受 primary:Download 及合法子目录，拒绝 volume root、Pictures、dot traversal；拒绝时原选择不变。持久化只按 gl-zgp 的 typed DataStore，不恢复旧 SharedPreferences key 或迁移分支。

旧 capacity=512/256 events、QUEUE_FULL 固定容量、同一 coordinator lock 中 append/format/enqueue、全系统单 channel/worker、out-of-band finish、GLLOG1/report trailer、canonical document ByteArray、失败后继续 drain、固定 expectedTests/XML 统计和旧类名/fixture membership 均不随本段恢复为合同。历史 PASS/NOT_RUN 只绑定当轮输入；当前未关闭设备/最终验收仍由 gl-f47 承担。


<a id="acceptance-gl-s7q"></a>

### 验收定义与原边界：gl-s7q

<!-- migrated-source: acceptance_criteria gl-s7q -->
保留原文各行为判据、当轮证据和未关闭设备门。此decision收录完成不关闭任何关联业务任务。

沿用原自动导出验收样例：admission reject/already-running；insert/open/write/flush/close故障；正常End-before-open；write/flush后close再失败；旧token迟到；路径normalization/picker拒绝；真实MediaStore partial、唯一命名、成功输出byte identity及只删除自身URI。按现行v3/LogConnector解释生命周期/顺序，不恢复旧容量/工具细节。真实设备和最终产品验收仍是gl-f47的原未关闭门，NOT_RUN。

批准/审核/实际结果：Beads `gl-s7q` notes；本段不维护实时勾选或新PASS。

<a id="record-gl-f47"></a>

## P-LOG-IO-001：automatic export 真机与最终产品验收

<!-- migrated-source: 043fdf6a Beads gl-f47 description -->
本节是迁入OpenSpec的现行设计/验收正文；Beads只保存执行状态、原批准和实际证据。历史来源仅作追溯。
UNFINISHED / NOT_RUN：保留既有source/AVD证据；真实设备automatic-export与最终验收按原判据，不把清理旧实现当能力删除。
原始来源（已归档/承接）：docs/archive/20261121-1301-backend-root-execution-unification-plan.md#p-log-io-001

<!-- migrated-source: design gl-f47 -->
共享OpenSpec设计位置（仅按当前任务疑点展开，不复读所有依赖）：
- OpenSpec [gl-s7q](design.md#record-gl-s7q)；对应Beads只查执行/证据。

<a id="acceptance-gl-f47"></a>

### 验收定义与原边界：gl-f47

<!-- migrated-source: acceptance_criteria gl-f47 -->
UNFINISHED / NOT_RUN：保留既有source/AVD证据；真实设备automatic-export与最终验收按原判据，不把清理旧实现当能力删除。

批准/审核/实际结果：Beads `gl-f47` notes；本段不维护实时勾选或新PASS。

<a id="record-gl-8dj"></a>

## MediaStore provider 调用不可中断

<!-- migrated-source: 043fdf6a Beads gl-8dj description -->
本节是迁入OpenSpec的现行设计/验收正文；Beads只保存执行状态、原批准和实际证据。历史来源仅作追溯。
观察到永久阻塞，或获批导出终结有时限需求时，设计可证明取消或进程隔离并补URI/FD设备证据；不用timeout/monitor伪造终结。 未触发，不扩大当前承诺。
原始来源（已归档/承接）：docs/archive/20261121-1301-backend-root-execution-unification-plan.md#active-technical-debt

<!-- migrated-source: design gl-8dj -->
共享OpenSpec设计位置（仅按当前任务疑点展开，不复读所有依赖）：
- OpenSpec [gl-s7q](design.md#record-gl-s7q)；对应Beads只查执行/证据。

#### 原触发与偿还责任（主计划基线L2465）
| MediaStore provider调用不可中断 | `data/run` | 单worker可在insert/open永久阻塞；finish关闭channel但cleanup/callback只能等provider返回或进程死亡；不增timeout/monitor伪造完成 | 观察到provider永久阻塞，或产品批准“导出终结必须有时限”的新需求 | 独立Android平台设计；只接受可证明取消provider调用或隔离进程的方案，并补URI/FD设备证据 |

<a id="acceptance-gl-8dj"></a>

### 验收定义与原边界：gl-8dj

<!-- migrated-source: acceptance_criteria gl-8dj -->
观察到永久阻塞，或获批导出终结有时限需求时，设计可证明取消或进程隔离并补URI/FD设备证据；不用timeout/monitor伪造终结。 未触发，不扩大当前承诺。

批准/审核/实际结果：Beads `gl-8dj` notes；本段不维护实时勾选或新PASS。
