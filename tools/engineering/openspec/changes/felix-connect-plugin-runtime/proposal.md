## Why

用户要求按真实现有功能重评插件运行架构：保留最简业务标记、精确选择、contract兼容、多版本与冻结，不再将OSGi包级求解、Felix必留或高级DS当作需求。优先比较精确依赖图＋自研Android加载器与独立Resolver/Felix的同功能职责和成本；历史投入、资格与标准能力不能反推产品需要。

## What Changes

推荐Host从真实构建产物、同源业务声明与同次caller/domain选择生成并核验精确依赖及类型来源图，Android loader只执行固定路由，构造层本轮推荐直接生成factory，按精确publication key执行既有构造与注入事实，待差异批准。删除Framework/Connect/默认DS中转及SCR/ConfigAdmin平台作为目标必需层；保留完整集合、shape/SINGLE、Class可赋值性、平台/工件身份检查、管理事务、Context及材料owner。高级DS不是核心需求，不为它保留整个平台；不宣称新链支持任意DS输入。成熟D8、字节码、Feature/Repository描述工具按价值保留。

Operation直接标记具体实现，扩展点与Contribution清晰区分，普通resolve/extensions及sync/suspend调用保持，不强制接口、Component、Koin注解或手填注册表。唯一公开SDK入口android-plugin真实源码/配置归plugin-devel，根buildSrc只薄bootstrap；KernelSnitch直接Operation，业务验证统一真实bundled Diagnose及独立贡献。

同一caller bundle内不同caller选择同contract/shape同FQN Operation v1/v2的实际Class可赋值路线仍UNKNOWN。canonical具体API及版本实现投影只是候选，构造/初始化、字段/self-type、继承、static/inline/suspend及DTO/metadata闭包需实证；固定图、独立Resolver、Felix共同承担这项成本。真实SDK/Diagnose接线先回答具名未知，不能用接口demo或拆caller bundle替代；无关SDK整理不增加独立资格工程或全局前置门。

普通实例由调用者引用持有，图不可达后才具GC条件，不承诺立即回收；管理更新/禁用/逻辑撤出及准备结束不使旧对象失效。完整冻结材料经互斥transfer交给loader/对象图及实际工作owner，覆盖晚加载class/resource/native；对象GC、loader回收与物理资源终结分别验证。

Container通用execute { ... }、原返回R与自动捕获/映射保持后续需求；不要求Operation root/DTO/Serializable。Android全部功能及UI完成后才补Desktop actual。

## Capabilities

- 修改managed-plugin-runtime：显式业务发布、完整贡献聚合、精确绑定及固定图执行；保留普通对象与材料寿命、数据/物理运行合同。
- 删除不再作为需求的OSGi运行平台；标准分发描述与成熟构建工具不因此自动重写。
- 同功能删除/保留/新增职责、测试成本、未知及推翻条件统一见design.md §2、§7–§10。

## Impact

影响plugin-devel SDK/生成及构建、Android加载与准备、Host组合根/Context、类型身份及材料owner；管理/Repository/数据与物理执行未变职责复用。旧.glplugin及旧runtime入口在真实消费者切换时断开并按删除映射退役，不先清空WIP。

用户已批准3c6167a4的固定图/Android加载器/Koin设计并曾恢复实施；后续最新纠正仅重开构造层比较并暂停生产。本轮只设计与独立审查，推荐直接生成factory尚未获实施批准，固定图加载架构不重开。新实现接替原职责，随批退役旧入口及重复层；历史批准和DS/Connect/IR/Koin资格保留原范围，新固定图及具体类多版本未实现未验证。Beads由Lead同步，路线图仍在design.md#roadmap，批准不等于实现或产品验证完成。

构造层比较见design.md §4：现有Koin只消费exactKey factory和递归get，生成器已决定Context、普通参数、完整贡献列表与具体构造表达式。直接桥删除容器注册、Scope/qualifier ABI及仅绑定它们的依赖；新增精确factory索引、同次构造重入循环诊断、并发独立路径及失败清栈，保持每次请求构造和显式object/factory身份，不缓存半成品或擅自关闭已逸出依赖。未发现默认single/scope/lazy消费者不等于禁止插件自用DI；KSP、绑定、SINGLE、类型和材料不计作DI删除收益。替换同一内部入口并迁走消费者后退役旧桥，不并排新建第二链。
