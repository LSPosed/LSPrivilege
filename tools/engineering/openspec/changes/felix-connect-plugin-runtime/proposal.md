## Why

原方案把既有API、构造限制、通用生成holder和专有分发模型都当作必须保持的约束，限制了成熟框架能接管的职责。用户现已明确要求按真实需求重新设计：调用者体验可变但最简，不考虑迁移成本，最大采用成熟标准、减少自研；Android-first路线图已获实施批准；最新作者方向保留业务标记与显式发布，按此重评薄适配。

## What Changes

候选目标以扩展点→独立contribution→发现/使用→owner聚合→普通caller为核心，以现有开发者API为简单基线。Felix/DS没有迫使resolve或extensions改名；上版默认要求双注解与借用块的方向撤回。进一步简化优先评估固定依赖构造注入、一次贡献声明生成注册、适用的集合注入，而非保留一切或只换名字。

作者保留Operation、ExtensionPoint与Contribution的显眼业务区分及PluginContext/已有查询。Operation直接标记实现，不强制接口或Contribution；普通本地方法保留Kotlin签名，不为关闭拦截限制final或改成调用块。未声明为业务合同的辅助接口不因被实现而自动发布；薄适配生成明确发布事实。按用户最新所有权裁定，同源声明目录直接定位精确Bundle的definition provider，caller私有Koin的factory承接普通class构造/注入，特殊factory/object保留必要适配；交付的Operation/Contribution实例由调用者通过普通引用持有，框架不以长期缓存延长其寿命，删除普通方法关闭准入桥与typed本地通用method-key dispatcher。对象GC、类加载器卸载和外部资源终结分别判定。默认底层为Felix + caller私有Koin；SCR/DS + ConfigAdmin仅显式高级输入按需启动，分发为Feature/Repository。Host继续负责选择/冻结/执行owner、Android Connect、显式worker及数据业务；不声称零自研、不复制完整旧运行系统。

放开默认选择阶段的标准ranking/版本范围、声明式注入、受信任高级API；执行开始后仍固定实际实现和产物。domain不预设为framework单位，推荐按执行会话在参与进程创建framework。离线ZIP只是容器，旧.glplugin/plugin.conf/catalog通用协议退出；项目扩展不得复制旧通用模型。

Container按用户纠正改为通用`execute { ... }`，可执行普通/suspend代码，不要求Operation root。工具承担入口、捕获及原返回类型映射；IR是候选，运行时/打包字节码路线留给资格任务比较；作者不写OperationCalls、ScanRun、Request/Report或Serializable。Attack/session同步移除仅为传输存在的root/Q约束。成熟免注解对象图首选资格候选Kryo，Fory作为比较；代码运输、SDK句柄重绑定及精确类身份仍需自研适配，未验证能力不宣称可用。

## Capabilities

- 修改 managed-plugin-runtime：以点作者、贡献作者和最终caller的连续用法验收扩展能力，直接定义/标准分发、精确选择及冻结为其支撑。
- 保留数据原始bytes与事务、Provider保存顺序、native自由、显式Container和业务结果语义；具体类型可重新设计。
- 无实现上下文agent独立提出ServiceLoader/工厂方案，差异与真实自研成本在design.md §8比较，不以已有实现成本决定选型。

## Impact

影响plugin-devel公共API/生成与构建、Host模块/组件/安装分发/执行owner、Android Connect、Container与数据/脚本适配。删除/保留清单、未知、验证与替代条件见design.md。原规范中被重审的技术限制不能作为新方案前提。Beads gl-l4k保留批准沿革，gl-luo及子任务按路线实施；本次重评不授权删业务标记或全部KSP，未裁定细节只暂停受影响决策。

H6后继路线图以design.md#roadmap为唯一顺序入口，按SDK/Android产物、加载、组件、管理、冻结、context、数据、Container、其他插件能力、双域worker、native/审计、Android UI逐模块交付；全部Android功能完成后才补Desktop actual。主机JVM测试不构成Desktop产品前置，工具选择留在Container任务内。后继严格按已验依赖推进。

当前仅授权本设计差异修订与独立审查，生产实施暂停，既有未提交WIP保留。唯一公开SDK构建入口为android-plugin，真实源码/配置归plugin-devel，根buildSrc只作薄入口。默认生成DS XML、自动extender要求、provider tracker/借还与默认SCR/CM staging退出；显式高级DS保留标准输入、平台依赖、服务owner和失败诊断。新默认链未实现未验证，旧DS通过不算新链PASS；测试业务场景只用真实bundled Diagnose及独立Provider，KernelSnitch直接标记具体Operation类，不恢复example。
