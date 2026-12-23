## Why

原方案把既有API、构造限制、通用生成holder和专有分发模型都当作必须保持的约束，限制了成熟框架能接管的职责。用户现已明确要求按真实需求重新设计：调用者体验可变但最简，不考虑迁移成本，最大采用成熟标准、减少自研；本轮只设计、调研和审查，不继续生产代码。

## What Changes

候选目标为普通接口 + 原生DS组件/注入 + Felix模块框架 + ConfigAdmin配置 + Feature/Repository标准工件。普通调用不再要求Operation/Contribution注解、全方法shape/proxy/dispatcher或generated holder。跨插件API由作者作为独立标准工件发布，不自动从任意实现代码抽取合同。具名扩展点→多个声明贡献→owner收集全部适用项并提供聚合服务是核心模型，以DS Whiteboard承接；声明目录与按需实例化分开，第三方也可定义点。Host保留必要扩展点业务schema/目录薄适配，以及真实业务选择、执行借用/冻结/工件保留、Android Connect、物理worker及数据/UI适配。

放开默认选择阶段的标准ranking/版本范围、声明式注入、受信任高级API；执行开始后仍固定实际实现和产物。domain不预设为framework单位，推荐按执行会话在参与进程创建framework。离线ZIP只是容器，旧.glplugin/plugin.conf/catalog通用协议退出；项目扩展不得复制旧通用模型。

## Capabilities

- 修改 managed-plugin-runtime：标准组件与分发、最简本地调用、实际类空间、选择/执行分离、冻结与物理边界。
- 保留数据原始bytes与事务、Provider保存顺序、native自由、显式Container和业务结果语义；具体类型可重新设计。
- 无实现上下文agent独立提出ServiceLoader/工厂方案，差异与真实自研成本在design.md §8比较，不以已有实现成本决定选型。

## Impact

影响plugin-devel公共API/生成与构建、Host模块/组件/安装分发/执行owner、Android Connect、Container与数据/脚本适配。删除/保留清单、未知、验证与替代条件见design.md。当前代码不改变；原规范中被重审的技术限制不能作为新方案前提。新方案待审查和用户裁定，原实施批准不自动覆盖；Beads gl-l4k记录沿革与审查，gl-luo及上层继续暂停。
