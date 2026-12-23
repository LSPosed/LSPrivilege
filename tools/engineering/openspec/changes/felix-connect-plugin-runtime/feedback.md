# 设计意见

## 最新方向：保留业务概念，底层使用 DS Component

状态：用户明确要求据此重新评估设计。本节取代下文直接以标准 DS 注解替换业务声明的推荐；下文资格证据保留，不因方向调整失效。本意见不直接修改正式设计或授权删除生产接口。

- **保留清晰区分**：`@Operation` 直接标记供调用者使用的业务实现，不强制拆成接口与实现，也不额外标 `@Contribution`；extension point 定义插件参与的扩展合同，`@Contribution` 标记该扩展点的贡献实现。不能为了统一底层，把开发者面对的概念全部改成无差别的 Component。
- **保留显式发布规则**：仅发布明确声明的 Operation 能力或扩展点贡献；实现类额外实现的普通接口不能自动成为公开服务。薄适配明确生成发布类型列表，不能沿用裸 `@Component` 默认发布全部直接实现接口的行为，也不能把 Operation 的发布前提改成必须存在单独接口。此处指服务发布，不等同包导出或不可信代码隔离。
- **底层交给 DS**：组件创建、依赖注入、绑定、激活和停用由 SCR 承担；作者默认使用业务注解，不必重复填写等价的标准组件声明。
- **KSP 只保留必要薄适配**：业务声明翻译为标准 DS 描述、显式发布接口选择和必要的 Kotlin 构造形态适配；不再以删光 KSP 为目标，也不因此保留重复的实例容器、生命周期系统或通用方法分发器。
- **调用体验保持简单**：保留 `resolve<T>()` 后普通方法调用，以及清楚的贡献集合获取入口。Host 继续负责 caller/domain 选择、调用准入、完整集合、冻结及资源 owner；通用 Container 独立评估。
- **兼容与隔离不因换底层丢失**：保留基于 contract 的兼容性和原隔离域业务语义；`SINGLE` 由 Host 显式检查歧义，不使用 DS 服务排名替代业务选择。具体规则及多版本验证见下文。

主线评估要求：以真实 Kotlin 的 Operation、扩展点、多贡献聚合和 PluginContext 注入示例，重新核对作者理解成本、重复声明及最小适配职责，列出可删与必留逻辑后再决定正式设计调整。既有标准 DS 资格测试可作为底层可行性证据，不能作为必须删除业务标记的理由。

### 补充纠正：Operation 直接标记实现

旁支上一版示例把 Operation 写成接口，再用 `@Contribution` 发布实现，增加了用户不要求的拆分；用户明确纠正为直接标记实现。目标示意如下，不代表当前工具链已验证支持：

```kotlin
@ExtensionPoint
interface TextCheck {
    fun inspect(text: String): List<Finding>
}

@Contribution
class TodoCheck : TextCheck {
    override fun inspect(text: String): List<Finding> = TODO("业务检查")
}

@Operation
class ScanOperations(private val context: PluginContext) {
    suspend fun scan(text: String): List<Finding> =
        context.extensions<TextCheck>().flatMap { it.inspect(text) }
}

// 调用者不需要额外合同接口或显式调用包装。
val findings = context.operations.resolve<ScanOperations>().scan(text)
```

主线须验证具体类服务发布、类型化 resolve 和调用准入如何共同成立，特别是 Kotlin 默认 final 的类/方法、suspend 真正完成前的在途持有及关闭后拒绝新调用。不能直接套用接口代理结论，也不能为方便代理强制作者拆接口、额外标 Contribution 或手写准入包装。底层实现选择、必要薄适配及尚未证明的形态应明确列出；冻结、选择和资源 owner 要求不降低。

### 补充要求：contract 兼容性、隔离域与 SINGLE 冲突

用户明确要求保留基于 contract 的兼容性，而非以插件/Bundle 版本或 Felix resolve 成功代替。沿用原 contract identity/shape 语义：相同 ID、相同 shape 表示结构兼容；相同 ID、不同 shape 在需统一该合同的有效合同空间中报告冲突。结构兼容不证明业务语义兼容，也不意味着不同加载器的 Class 自动成为同一类型。原规则入口为 [SDK 合同与兼容](../plugin-sdk-exact-design/design.md) 和 [架构设计](../plugin-architecture/design.md)。主线须据此重评当前设计中删除全方法 shape 判据的决定，不把包版本/uses 检查当作等价替代。

保留原隔离域业务语义：精确入口安装与 Host domain 标识、全局启用与 domain 启用同时满足、按 caller/domain/contract 选择精确实现；准备期完成绑定，执行固定该集合，后续更新/启停只影响新执行。同一 domain 的不同 caller 可选同一合同的不同实现。持久 domain、执行会话、Bundle 类空间与 framework 实例是不同概念，不应简单一一对应。原语义见 [生命周期与隔离域规范](../plugin-sdk-exact-design/specs/plugin-lifecycle-trust/spec.md)。

`SINGLE` 在当前 caller/domain 的有效候选和显式 binding 上检查：无显式选择且多个有效候选时报告冲突；有显式选择时核验并绑定该精确贡献；选定贡献缺失、禁用或不兼容时报告绑定失效，不按 DS ranking、加载顺序或其它候选自动回退。必需项无候选则报告缺失。合同兼容与贡献唯一性分别检查：两个贡献即使 shape 相同，仍是两个候选，不能合并实现以掩盖 SINGLE 歧义。Host 确定选择后再配置标准服务绑定，并核对实际获得的组件。

主线重点验证 Operation 直接标记具体实现时：

1. 同 contract/shape 的多个实现版本如何保持正确的调用类型身份；不能以相同类名或 shape 哈希冒充同一 Class。
2. 同一 domain 的不同 caller 如何精确绑定不同版本，以及单个 caller 的静态类型与实际对象如何一致；不能为方便代理强制拆接口。
3. 不同 shape 的合同冲突和 SINGLE 候选歧义分别在哪里发现、如何报告，显式绑定失效不得回退。
4. 更新、禁用或卸载后，旧执行继续使用原绑定、类空间、配置及晚加载资源，新执行使用新选择。

Host 保留业务兼容检查、显式选择和结果核验；Felix 承担通用包依赖解析及类空间连接，DS 承担组件管理。需要的合同描述/薄适配不等于恢复整套旧 dispatcher 或自研加载器。以上是要求与验收方向，不声明现有实现已经通过。

## 先前意见：接口作为扩展点，标准 DS 组件作为贡献（推荐已被取代）

状态：旁支讨论提出，待主线评估；不代表已修改设计或实施授权。

建议直接用接口识别扩展点，用标准 `@Component` 声明贡献。贡献名称默认采用 DS 组件名（实现类全限定名）；只有需要稳定名称、选择发布接口或区分同接口的不同用途时，才显式填写 `name`、`service` 或限定属性。

普通作者只需写接口和 `@Component class TodoCheck : TextCheck`，无需重复声明 `@ExtensionPoint`、`@Contribution`、point/id。由 bnd 生成标准 DS 描述，删除对应的自研 KSP 翻译和推断逻辑。依赖注入使用标准 `@Activate`／`@Reference`；调用者继续普通方法调用，按类型获取贡献集合可由薄 SDK 门面提供，无需 KSP。

保留边界：Host 仍负责 caller/domain 选择、完整集合、冻结与生命周期；组件名不能单独作为跨插件版本的精确身份。Operation 准入桥、object／factory 适配和通用 Container 单独评估，不因本意见直接删除全部生成器。

评估重点：用真实 Kotlin 作者工程验证标准注解、聚合和调用体验，比较剩余自研量；不为了保留现有 KSP 而强制保留重复声明。

## 先前主线评估与资格结果（保留证据，推荐按最新方向重评）

结论：推荐下一次作者合同修订采用标准 DS 作为普通贡献的默认入口。此处记录建议与证据，不修改当前已批准作者合同，不授权删除生产 API/KSP。标准 Bundle、Feature、Repository、Android发行链继续适用。

`StandardDsAuthorQualificationTest` 使用真实 Kotlin 源码、独立 API/两个贡献/聚合工程，无自研声明注解，也不配置自研 processor；经过正常 Android 插件入口、bnd 和 D8 生成发行物。主机 probe 使用 Felix 8.1.0/SCR 2.3.0 实际构造组件并调用普通方法。隔离已提交源码及本批差异的测试退出0；具体命令和提交证据归 gl-luo.1。当前构建 convention 仍应用 KSP 插件，这个资格只证明不需要自研声明 processor，不把尚未删除的工具依赖说成已删除。

最小 Kotlin 作者形态如下，接口可直接放在独立 API 工件：

```kotlin
interface TextCheck { fun inspect(text: String): List<Finding> }

@Component
class TodoCheck : TextCheck {
    override fun inspect(text: String) = listOf(Finding("todo"))
}

@Component
class ScanService @Activate constructor(
    @param:Reference(cardinality = ReferenceCardinality.MULTIPLE)
    private val checks: List<TextCheck>,
) : Scan {
    override fun scan(text: String) = checks.flatMap { it.inspect(text) }
}
```

另一个真实组件用 `@Activate constructor(@param:Reference private val context: PluginContext)` 注入上下文。XML中的服务类型、构造参数索引和多重引用由bnd从真实Kotlin字节码推导，未手写对应XML。普通无参贡献只需一个标准注解；上下文构造注入比当前单个 `@Contribution` 多 `@Activate` 与 `@param:Reference`，是需要明确接受的作者体验取舍，不宣称每种用法都减少字符。

| 职责 | 建议处理 | 边界 |
| --- | --- | --- |
| 普通接口的扩展点声明、贡献扫描/合同推断、DS XML生成 | 采用标准接口与Component；删StandardDsProcessor/Renderer对应翻译 | 尚未执行删除；同接口不同用途仍需标准属性/filter或具名门面 |
| 组件构造、依赖注入、激活和标准描述 | 交给bnd/DS/SCR | service默认取直接实现接口；继承、限定发布或稳定配置名需要显式service/name |
| 调用者resolve及集合获取 | 保留薄SDK门面；按类型的便利重载无需代码生成 | 现有Operations.resolve(Class)本身不依赖注解；Host实际接线未因此自动完成 |
| 普通Operation调用准入、在途许可和关闭后的调用拒绝 | 保留语义，单独评估最小代理实现 | 不能因DS取得原始服务对象成功就删掉该语义；当前全量method-key dispatcher不是必须保留的实现 |
| object、顶层/static factory或既有实例发布 | 分别评估标准显式适配或限定生成 | DS ComponentFactory不是接管任意Kotlin factory返回对象；本资格未证明这些形态 |
| caller/domain选择、完整集合、冻结、精确身份与资源owner | Host继续负责 | 组件名只是一部分身份，仍需实际工件/revision/configuration |
| 通用Container与映射工具 | 独立按原路线评估 | 此意见既不要求它依赖Operation，也不证明其生成工具能删除 |

资格特意观察A先就绪、聚合构造后B才到达：默认static reluctant MULTIPLE仍消费A；重启聚合后才消费A/B。这证明直接标准注解可完成构造与本地调用，也证明不能用服务可见数量或owner已激活替代实际完整集合检查。测试中的重启是反例验证手段，不是有状态冻结执行的恢复方案。

证明范围：Android工件与标准描述生成、主机JVM的真实SCR构造和普通调用。尚未证明Android Connect加载、Host caller/domain配置绑定、精确PluginContext目标、多版本冻结、晚加载native、调用准入/取消/清理以及object/factory适配。JVM probe为语言/组件资格使用的共享exports和模拟Android capability不作为生产后端政策。

若采纳，正式差异应集中修改design的作者声明主线、对应规范/示例及步骤1、3的适用任务，不重开已验证的通用发行链；具体差异按原设计审查与批准规则处理。当前不因这份评估替换生产接口。
