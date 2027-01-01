## Why

用户讨论已确定：执行环境保持内建模块化；Payload/Finish 的新类型由独立插件提供，支持脚本以外的产物，交由后端执行。旧稿将 App/Shizuku 插件化并把所有动作限制为脚本，不再符合需求。本 change 原位重写，目录名仅保留为既有任务入口。

承接 P-RUN-X-001、P-PAYLOAD-CORE-001、P-FINISH-CORE-001、P-RUN-IO-001；共享约束见 [插件/Container](../felix-connect-plugin-runtime/design.md)、[业务语义](../runtime-foundations/design.md)。原 gl-luo.5/gl-c84.8 执行资格不被本稿重新批准。

## What Changes

Container 管理内建 App/Shizuku 环境：Attack 由 Host 用户选择，工具可独立选择。Payload/Finish 各自拥有类型 EP，插件解释配置并生成产物，公共层匹配后端支持的合同并组合。后端可支持多种形式，只消费运行前完整生成的产物。

共享执行内容可为 C++，根据后端声明在准备阶段选择用户态 syscall 或内核态执行约定及编译期适配，调用 LLVM 工具链插件；不重复维护业务内容，不承诺任意 C++ 只改 triple 即可跨执行位置。旧单脚本限制收窄为脚本合同的实现，统一业务语义保留。

本轮只正式设计及修订原交接任务，不改实现，不新增权限来源，不重写 Operation，不实现通用内核执行器或运行时编译系统。

## Capabilities

### New Capabilities

- `container-execution-extensions`：内建环境选择、Payload/Finish 类型扩展、运行前目标匹配与完整产物交付。保留原 capability 路径，正文替换未批准草稿。

## Impact

原任务 gl-f3x 与 gl-f3x.1–.4 原位更新；涉及 Container 内建模块、类型插件、共享合同、LLVM 接线、后端消费与旧 UI/配置/生成入口。完整归属、范围与验收只在 design；目标图同步，当前事实图不变。旧稿审查不覆盖新差异，需非作者定点审查；实施仍待用户批准。
