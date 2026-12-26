## Why

用户要求按真实现有功能重评插件运行架构：保留最简业务标记、精确选择、contract兼容、多版本与冻结，不再将OSGi包级求解、Felix必留或高级DS当作需求。优先比较精确依赖图＋自研Android加载器＋Koin与独立Resolver/Felix的同功能职责和成本；历史投入、资格与标准能力不能反推产品需要。

## What Changes

推荐Host从真实构建产物、同源业务声明与同次caller/domain选择生成并核验精确依赖及类型来源图，Android loader只执行固定路由，caller私有Koin按精确publication key创建/注入。删除Framework/Connect/默认DS中转及SCR/ConfigAdmin平台作为目标必需层；保留完整集合、shape/SINGLE、Class可赋值性、平台/工件身份检查、管理事务、Context及材料owner。高级DS不是核心需求，不为它保留整个平台；不宣称新链支持任意DS输入。成熟D8、字节码、Feature/Repository描述工具按价值保留。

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

当前仅授权本轮设计修订、自检和独立审查，**生产实施与产品构建暂停**。此前保留Felix实施方向在本差异被重开，SDK隔离树及主树实施暂停；历史批准和DS/Connect/IR/Koin资格保留原范围，新固定图及具体类多版本未实现未验证。Beads由Lead同步，路线图仍在design.md#roadmap，不用文档修订恢复实施。
