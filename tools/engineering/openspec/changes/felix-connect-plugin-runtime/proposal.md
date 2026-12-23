## Why

现有插件 runtime 自研模块连接、两平台加载和组件装配。资格实验已证明当前 Felix 8.1.0/SCR 2.3.0 可通过公开 Connect SPI 在 Android 承载外部 DEX、多版本、独立冻结 framework 与具体 native 依赖链，无需 fork。真实消费者是普通 typed Operation caller、扩展贡献作者、Host domain activation 与 Container worker。

本变更是独立的底层架构替换决定，承接而不复写 [SDK精确合同](../plugin-sdk-exact-design/design.md)、[Host runtime合同](../host-integration-exact-design/specs/host-runtime-loading/spec.md)和[非UI完成设计](../complete-plugin-host-non-ui/design.md)。与原设计的差异仅在模块/组件实现及打包生成物；原合同、执行授权和未关闭门保持。用户明确不考虑迁移成本，本方案不设计旧runtime双轨兼容。

## What Changes

设计、能力边界、删除映射与验证定义已交付并获用户明确实施批准，执行归Beads `gl-luo`。目标为当前Felix+DS、标准JVM原生加载、Android公开Connect后端；Atomos不是必需依赖。本设计替代旧设计中自研通用模块连接和实例容器的实现选择；调用者合同仍由原SDK设计唯一维护，实际切换与删除须通过对应验证门。

已批准修订：对合同与实现同包的既有源码形态，允许打包器生成指向canonical合同的精确私有Require-Bundle；作者任意Require-Bundle仍禁止。原因、Android公开wire承接和新增验收见design.md §1/2/5/9；该差异已获用户单独明确批准，继续实施且调用者体验保持不变。

## Capabilities

- 新增 `managed-plugin-runtime`：受限模块模型、exact绑定、DS生命周期、平台加载/native与冻结执行的可观察约束。
- 不新增调用者API，不把普通Operation变为远程调用，不改变Outcome/基础设施失败合同。

## Impact

涉及plugin-devel打包/KSP、Host模块与组件runtime、Android/JVM加载后端、Container内runtime装配；具体scope与验收定义见design.md。目标图表达已批准目标，当前图随实际实现更新，不把生成器或资格实验进展写成产品运行时已切换。授权与设计审查归Beads `gl-l4k`，实施与验证归 `gl-luo`，不创建tasks.md。
