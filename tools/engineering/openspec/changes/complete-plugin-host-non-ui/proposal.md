## Why

现有 `plugin-architecture`、`plugin-sdk-exact-design` 与 `host-integration-exact-design` 已冻结插件包、SDK、首个 Diagnose 纵切及 Registry 管理基座，但仍把外部导入、分发更新、完整 activation 管理、插件 Context 服务、Artifact/Exporter、Custom/Extractor/data-only/toolchain、Desktop Host adapter、决策 KRPC、日志 writer 与对外 contract 发布分散标为 deferred。用户现明确要求：**先完成完整插件系统的 Host 侧非 UI 工作，完成后才能继续 UI**。继续按 consumer 到达才零散补 Host 的旧排序已不满足该目标。

本 change 以 P-BACKEND-X-002 为主语义根，采用 CDA `EVOLUTION`：保留现有安装目录权威、可信 in-process 插件自由、固定 PluginSet、typed Operation、exact binding、ResourceLibrary、Container/RunHost 与 Registry；补齐 Host 非 UI 产品能力和验证闭环，不重写已通过的首个纵切。既有合同仍由其当前 OpenSpec 持有，本 change 只拥有“完整 Host 非 UI”的边界、尚缺合同、实施顺序与整体验收。执行、批准和证据进入本 change 对应的 Beads，不恢复旧 Markdown 计划或 `tasks.md`。

真实消费者包括：本地导入和仓库安装的第三方插件、同一插件的多版本/多 domain activation、plugin-owned localization/settings/files/storage/logging、Document/Artifact/Exporter、动态 Custom、外部 Extractor、data-only/profile/toolchain package、Android Host、未来 Desktop adapter 可复用的共享 JVM core，以及需要 worker decision/log/stop 的真实 Attack。具体 43499/43284/98260 攻击算法和插件内容不是 Host 实现，但 Host 必须先提供承载它们所需的通用能力。

## What Changes

- 暂停 Host UI 页面、视觉、导航和 Compose 页面接线；保留当前未提交 UI 工作树，不用 UI DTO 或 screen 反向定义业务合同。
- 将 `PluginManager` 提升为唯一 Host 管理应用边界：独立 management refresh、安装/启停/选择/卸载、per-domain activation/binding mutation、显式 repair 和可审计失败事实都通过同一事务 owner；管理读取不得打开或关闭 Runtime。
- 完成外部 archive import、repository catalog、下载、更新、来源 provenance、签名/信任、降级与 READY/active object 保护；本地可信导入仍允许，不以仓库签名政策变相禁止用户插件。
- 完成 plugin locale/messages、settings、files、storage/cache、logging 等非 UI `PluginContext` 服务。Host App 文案继续使用 Compose Multiplatform Resources；插件可选 Fluent，不建立 Host/plugin 共用消息 authority。
- 完成 ResourceLibrary 后续业务、external import、ArtifactStore、Exporter、codec/matcher/CRUD hooks、事务和发布后迁移；大文件保持 stream/path/ref，不塞入 Document。
- 完成 Host 对 Custom、Extractor、data-only/profile、toolchain 与 contract artifact 的通用承载和发布合同；不把具体攻击、提取算法、profile 内容或第三方仓库服务端纳入 Host。
- 完成 Android 非 UI platform adapters，并保证共享 Host core、manifest/package target 与 toolchain 选择不依赖 Android API；Desktop 产品入口、Container、进程与专属 actual 继续按上层裁定延期并保持 `NOT_RUN`，不得用空壳冒充支持。Desktop UI/window 同样不在本 change。
- 完成高级 Host↔worker decision KRPC、plugin log writer、D8/外部打包工具闭环、App UID/Shizuku双域的stop/death/late response/flush失败语义及相应验证；现有Shizuku client-death上游阻断继续保留，不以Host第二watchdog绕过。
- 将所有当前 Host 非 UI deferred 条目重映射到独立可验收批次；已有 blocked 设备门保持原判据，不用新单元测试覆盖声明替代真机或上游证据。

明确非目标：Host 页面/视觉/导航、plugin Compose 页面宿主与 runtime overlay 呈现、ResourceSelector 视觉、在线仓库服务端、具体 Attack/Provider/Extractor/profile/toolchain 的业务内容、43499/43284/98260 exploit 实现、v1 兼容层、插件 sandbox、全局 denylist、为类型安全或安全感添加的通用能力限制。可信插件仍可使用普通 Kotlin/JVM/JNA/JNI/native 能力；任何新增校验只保护包来源/事务/物理边界，并在设计中说明收益和代价。

## Capabilities

- `host-plugin-management`：运行时独立管理、activation/binding mutation、显式 repair、线性化和取证事实。
- `host-plugin-distribution`：本地导入、仓库/下载/更新、provenance、签名信任、降级及 active object 保护。
- `host-plugin-context-services`：locale/messages、settings、files、storage/cache、logging 与生命周期明确的 Host 服务。
- `host-plugin-values`：Resource/Artifact/Exporter、import、codec/matcher/hooks、事务和迁移。
- `host-plugin-runtime-kinds`：Custom、Extractor、data-only/profile、toolchain、公开 contract artifact、Android runtime 与可供未来 Desktop adapter 复用的共享 Host core/package target 语义。
- `host-worker-services`：decision KRPC、日志 writer、D8/tooling、stop/death/flush 终结语义与跨进程验证。

## Impact

主要影响 `plugin-devel/api`、package Gradle plugin/KSP/contract artifacts、`shared/.../plugin/host`、Android platform adapters、RunHost/KRPC/logging、构建工具和架构 fixtures；不修改 Host UI 页面或以 `ui-api` 承载非视觉业务合同。现有 bundled Diagnose 继续作为回归 consumer，但不允许 Diagnose 名称或路径进入通用 Host owner。

本 change 将创建一个父 Beads epic 和按上述 capability 拆分的实施任务；每个任务的 `spec_id` 直达本 change 的稳定锚点。UI 任务 `gl-75t` 保持暂停/不实施，直到整体验收证明所有 Host 非 UI capability 完成。既有 `gl-dt8`、`gl-tz3`、`gl-r8h`、`gl-9lz`、RunHost/logging/设备任务保留历史和证据，但实施入口按本设计重新映射，不复活其 superseded 接口。
