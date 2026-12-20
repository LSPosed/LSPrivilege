# 仓库目录归位：Android 出包、KMP 共享、插件开发入口

<a id="layout-target"></a>

## 目标与不变量

Android 用户只安装一个 LSPrivilege APK；产品维护者在共享模块维护产品逻辑；插件作者只需要公共合同、编译期工具及可直接编入的源码。采用 [Kotlin 推荐的入口与共享模块分离](https://kotlinlang.org/docs/multiplatform/multiplatform-project-recommended-structure.html)：根模块 `:androidApp → :shared`，不套产品分组，不以空模块模拟 KMP。下树是**整理完成后的目标**，不是当前检出或提前接线授权。展示全部受版本控制的一级入口、有关模块与源码集；省略不变的叶文件、生成物和本地缓存。

```text
lsprivilege-app/
├── androidApp/                         :androidApp · Android application，唯一产品 APK
│   ├── build.gradle.kts                应用 ID、变体、签名、APK 装配
│   ├── proguard-rules.pro
│   └── src/
│       ├── main/
│       │   ├── AndroidManifest.xml
│       │   ├── kotlin/                 Application、启动 Activity、平台入口装配
│       │   ├── aidl/                   Android IPC 声明和使用它的入口适配同侧
│       │   ├── res/                    应用入口资源
│       │   └── assets/                 APK 自带的静态资产；生成物不回写这里
│       ├── test/                       应用入口与装配的本机测试
│       └── androidTest/                安装后从真实 APK 入口进入的测试
├── shared/                             :shared · KMP 产品库，Android 与 JVM 目标，不出 APK
│   ├── build.gradle.kts
│   └── src/
│       ├── jvmSharedMain/
│       │   ├── kotlin/                 Android/JVM 共用的产品、Host 与 Compose 实现
│       │   ├── composeResources/       Android/JVM 共用的 Compose Multiplatform 资源
│       │   └── resources/              含日志运行时配置
│       ├── androidMain/kotlin/         Android 平台 actual、适配与 Host carrier
│       ├── jvmMain/kotlin/             JVM 平台 actual；不是桌面应用入口
│       ├── jvmTest/kotlin/             模型、宿主和日志的 JVM 行为测试
│       ├── androidHostTest/            KMP 库的 Android 本机测试
│       └── androidDeviceTest/          KMP 库的设备测试，不替代实际 APK 的测试
├── plugin-devel/                       只收插件作者直接使用的内容
│   ├── api/                            公共 JVM API；build.gradle.kts、api/ 基线、src/{main,test}/
│   ├── ui-api/                         可选 KMP UI API；构建文件、api/ 基线、src/{jvmSharedMain,jvmTest}/
│   ├── operation-ksp/                  插件工程用的 JVM 编译期处理器；构建文件、src/{main,test}/
│   ├── package-gradle-plugin/          插件作者的 Gradle 打包插件；独立 included build，不进 APK
│   └── native-source/common/           native 插件直接编入的公共源码，非 Gradle 模块
├── bundled-plugins/
│   └── diagnose/                       随附但独立产包；构建文件、src/{main,test}/
├── tools/
│   ├── tests/
│   │   ├── testkit/                    内部测试支撑库，只进测试依赖
│   │   ├── host-fixture/               独立生成供宿主测试加载的 fixture JAR
│   │   └── …                           已有 CMake/Python 回归、测试资源
│   ├── engineering/
│   │   ├── openspec/                   设计与规范
│   │   ├── .beads/                     执行任务、依赖与证据
│   │   ├── skills/
│   │   ├── install/
│   │   └── package.json、package-lock.json
│   └── …                               其余现有工程工具原位
├── gradle/                             wrapper、Gradle 配置
├── docs/{development,analysis,profile,archive}/
├── .github/{workflows,scripts}/
├── settings.gradle.kts、build.gradle.kts、gradle.properties
├── gradlew、gradlew.bat
└── AGENTS.md、README.md、README_ZH.md、LICENSE、.gitattributes、.gitignore
```

库用 KMP 和 Android KMP library 插件，入口用 Android application 插件。目标生产依赖为 `:androidApp → :shared`；共享库中的宿主按需依赖 `:plugin-devel:api` 和 `:plugin-devel:ui-api`，后者依赖前者。SDK 声明双方使用的公共合同，宿主实现或消费合同；两个 SDK 模块均不反向依赖 `:shared`。按 `src/<源码集>/` 发现手写源码，不重定向旧目录、不建空目录凑树。`jvmSharedMain` 是本项目 Android/JVM 两目标的唯一共享生产源码与 Compose resource owner；不保留手写或生成的 `commonMain`/`commonTest` 内容。`androidMain` 与 `jvmMain` 只承接无法共享的平台 actual、adapter 与 carrier。两个模块的 Android 测试按被测对象区分，不为改名删、复制或降级已有用例。保留应用 ID、签名/发布身份、公共包名、API/ABI、插件合同、生成资产与产物交付约定；**Gradle 工程路径会变，外部身份不随目录名重命名**。

2026-12-20 用户确认：纯 Kotlin Host 的 KMP 目标是可由 Android 与未来 Desktop 共同消费，不能因 Desktop 尚未交付而把 Host 本体或共享 UI 退回 Android owner。Desktop 产品入口、Container 和尚未需要的平台 actual 可以延期；延期状态必须保持 `NOT_RUN`，不得用空壳 actual、虚假能力或 Android import 进入共享层来伪装 Desktop 已支持。某项 `expect` 一旦进入两个已编译 target 的共享合同，两端仍须提供能通过真实编译的对应 `actual`；尚未进入 Desktop 实现批的产品能力不提前建立假合同。

<a id="plugin-cutover"></a>

## APK、共享代码与插件开发入口（gl-877.1）

- **产品。** 原 `:app` 的 APK 入口、资源装配与打包职责迁至 `:androidApp`；非入口代码按实际平台依赖进入 `:shared`。原 `:plugin:core` 的包模型不对插件作者发布，进入共享库；平台专属实现不降入 common。库不反向引用 APK 的生成类或资源。原 KSP/testkit 对模型的使用仍限测试，不能把整个产品库暴露为 SDK 生产依赖。
- **宿主边界。** 旧 `:plugin:host` 测试隔离和 `androidTestImplementation` 入口已被后继 Host 通用化取代，不再是当前模块或依赖。纯 Kotlin Host 的生产 owner 是 `shared/src/jvmSharedMain`，由 Android 与 JVM target 共用；`androidApp`/`androidMain`只持有 Binder、PFD、Service、Shizuku等平台 carrier 与不可共享适配。Host 仍须遵守[既有宿主设计与批准边界](../host-integration-exact-design/design.md)，不得因 Desktop actual 延期复制实现、恢复退役构件或把共享 Host 退回 Android owner；尚未实现的 Desktop Container 继续为 `NOT_RUN`。
- **对外与对内。** SDK、UI API、KSP 从 `plugin/` 切到 `plugin-devel/`，目标 Gradle 项目为 `:plugin-devel:{api,ui-api,operation-ksp}`；随模块原样迁移 API 基线，不重生成以过门。`native-source/common` 迁到同名新根下，修正实际源码消费者。原 testkit、host-fixture 在 `tools/tests/` 下独立构建；原 packages/diagnose 变为 `:bundled-plugins:diagnose`，交付现有插件包，由 APK 装配，不进产品编译/运行类路径。
- SDK 四层是 `plugin-devel/api` 内的逻辑 API surfaces/namespaces；不新增 `advanced/` 或 `generated-spi/` Gradle module，KSP processor 仍留在 `operation-ksp`。
- **打包插件。** 将根 `build-logic/` 迁至 `plugin-devel/package-gradle-plugin/`，仍由根 settings 的 `pluginManagement.includeBuild("plugin-devel/package-gradle-plugin")` 引入；保留插件 ID `org.lsposed.lsprivilege.plugin-package`，不变成 SDK 或产品的运行时依赖。根 `clean` 按迁后的 included build 身份找到其清理任务。KSP 测试的打包器源码输入及测试工程引用改指新目录；打包插件查找处理器改用 `:plugin-devel:operation-ksp`。TestKit 仍读取真实仓库根，不把新目录的父目录当仓库根；从新位置运行原消费者测试，确认仍能用原 ID 打包。不要求 Diagnose 更换打包实现。
- **直接消费者同批切。** 核对根 settings、CI 的版本/构件定位、构建逻辑、architecture 检查器及其回归、打包输入和活跃文档。SDK 移动当批即修复日志 JVM 测试的 `../plugin/api`：从新 API 项目的 projectDirectory 声明输入；日志模块合并前也要可运行。第一批仍从现有日志构件取得运行时，下一批再退役它。不留软链接、旧 Gradle 工程别名或双份权威源码。

**本批交接与验收。** 从无旧输出兜底的检出，确认 Gradle 解析真实的 `:androidApp`、`:shared` 和插件开发模块；`:androidApp:assembleDebug` 得到具有原应用身份的 APK，验证内置独立包及类路径隔离，未获准的宿主代码不得进入 APK。两侧编译、原 API/ABI 基线、KSP、原模型/宿主用例（含实际加载独立 fixture）、插件包校验与原 APK 测试均在各自的新入口执行，核对实际用例及结果；没有用例或只跑了 JVM 测试不算 Android 通过。CI、构建输入和 architecture 回归须确实读到新源码且仍识别原违规。新作者根仅含目标树列出的作者入口。若宿主还只准用于测试，验证其独立构件可加载且未进入产品 APK；这满足本批宿主隔离判据。共享模块、SDK 及其余本批判据满足后即可交接日志批，不等暂停事项恢复。仓外受支持消费者受影响时先交接该入口，不靠兼容副本通过。

<a id="logging-cutover"></a>

## 日志运行时合入 shared（gl-877.2）

消费第一批已经可编译的共享库和 SDK 新入口。将原 `:logging-runtime` 的 JVM 实现、Log4j 配置与 JVM 测试分别并入 `shared/src/jvmSharedMain/{kotlin,resources}/`、`shared/src/jvmTest/kotlin/`；Android/JVM 两个目标都仍能消费它，不建立平行 common source owner。APK 依赖共享库，不再直接拉旧日志模块；插件 API 仍只依赖公开日志 API，不依赖产品运行时。本批不更换日志系统或改变其行为。

**实施验收。** 在无旧输出的构建中运行共享库 JVM 测试（核对原日志用例真实执行，能读取迁后的 API 输入）及 APK 装配，核对配置资源在产物中且只装配一份；Android 编译、原行为和设备门保持原判据。移除旧根目录、settings 条目、项目依赖及活动任务引用后，仍从新入口构建和运行；不以编译通过代替运行证据。

<a id="navigation-cutover"></a>

## 文档与工具：区分日用入口和历史（gl-877.3）

**切换。** 在现有中英文 README 的开发入口分别直达当前 UML、目标 UML 和现有开发环境/工程工具入口；当前图和目标图各留一份。把 `docs/development/old-full-process-uml.md` 按现有归档命名规则归位到 `docs/archive/`，保留历史原文、原路径和原快照来源，改归档头及现行直接引用（含当前图、`docs/archive/INDEX-plans.md`）。两份 README 的 `core/lib/mpack` 链接当前无对应目录；核实实际依赖/分发来源后修链接或改正 vendored 说法，不因目录失效删除必要署名或许可证。

**不搬的部分。** 不逐篇重编 `docs/analysis/`，不批改历史证据中的旧路径；`tools/engineering/` 和 Gradle wrapper 保持原位。`tools/tests/` 的 CMake 测试与 Python 工具回归用途不同：只在现有开发环境相应命令旁说明各自入口，不挪已被构建消费的目录。不趁此重分 App 包、重新发布 SDK 或扩建文档索引。

**旧入口与验收。** 从两份 README 分别能找到当前、目标和工程操作入口，从当前图与归档索引能打开旧快照；现行相对链接从所在文件解析正确。按最终 mpack 说法核对来源和署名。若文档批先于源码批，文档不把拟议目录写成已存在；各源码批切换时同步其直接指针。文档批不触发产品构建。

## 执行依赖与完成定义

- 本次用户决定的是目标布局和计划同步，不是源码搬迁、宿主接线、业务审批或真机验证。OpenSpec 保存唯一目标树；Beads 保存执行、依赖、历史批准及证据。
- 现有依赖不变：`gl-at4 → gl-877.1 → gl-877.2`。第一批等既有文件交接；第二批消费第一批可用的共享模块与新 SDK 路径。文档线 `gl-877.3` 不依赖源码搬迁，文档要区分当前与目标。
- 每批先交付新入口和可观察结果，再按同一批次约定移除旧入口及直接消费者；批准条件未到的部分不提前合入产品。母任务除三批验收外，还须确认旧模块、任务与路径已无活动消费者并退出。仅作测试的独立宿主若仍暂留，在原母任务记明该待退役项；不阻塞日志批，也不把整树标成已完成。历史记录不重写；未运行的产品与设备门保持 `NOT_RUN`。
