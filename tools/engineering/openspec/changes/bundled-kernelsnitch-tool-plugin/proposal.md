## Why

当前 `9a15abc14af717e8bea59fcf75d087ea94122bbd` 已有 P-BACKEND-X-002 的 bundled package、typed Operation、Android worker 与 `NATIVE` artifact 装载能力，但生产树没有 KernelSnitch 实现；最后一个 Kotlin/native 边界已在 `64a56cd6` 删除。历史实现内部包含 `create`、`findCollisions`、`bruteforce`、`state`、`destroy`、`run` 六个步骤，删除前实现、哈希修复、扫描边界及设备记录仍可从 Git 与 `docs/analysis/kernelsnitch-history-audit.md` 追溯。

真实消费者是需要取得 `mm_struct` 地址的 plugin caller，而不是 43499 Attack Host 特判。用户要求将 KernelSnitch 作为独立 bundled 工具插件，并加入 `/Users/nickji/Downloads/kernel-snitch-mm-struct-slab-stride-probe_ZH.md` 所记录的 `mm_struct` SLUB stride 候选探测。附件只作为实验事实来源：BTF `sizeof(struct mm_struct)` 不是 SLUB stride，候选必须隔离执行；附件中的 payload-page preparation 不进入本工具，因为用户已明确公共结果只需取得并验证 `mm_struct`。

本 change 使用 CDA `EVOLUTION`，新分配 P-TOOL-NATIVE-001：KernelSnitch 工具插件与准备探测。它细化 P-BACKEND-X-002 已允许的低层 native/JNA Operation，不让 Host 识别 KernelSnitch 名称。现行工程规范仍把 `kernelsnitch/` 的 backend leak 归位列为保留边界；独立工具 owner 与该条存在实质差异，必须在设计审查后由用户知情批准，未获批准前不得实施。

## What Changes

- 新增 Android ARM64 bundled `kernel-snitch` plugin，随 package 同时交付 typed Kotlin Operation contract、实现 code root 与 plugin-owned native library；App 只把 archive 加入现有 bundled index。
- 公开两个彼此独立、无状态、同步、阻塞的 typed Operation：`findMmStruct(request)` 只使用确定的 `mmStructSlabSize` 查找地址；`probeMmStructSlabSize(request)` 在一次调用内按步进尝试不同 size。正常终态在返回前完成内部步骤与全部清理；若 join 等终结无法证明，则返回 `Unknown/HELD`、保留仍可能被线程引用的资源并由 one-shot RunHost 进程兜底，不公开状态机、session handle 或可续接 API。
- native library 只向 JNA adapter 导出一个 exact-size 阻塞 primitive；历史 `create → findCollisions → bruteforce → state → destroy` 作为该 primitive 的内部实现步骤，不能被 Host 或其它插件分别调用。两个 Operation 复用它，不复制 KernelSnitch 算法。
- slab-size probe 优先把 `/sys/kernel/slab/mm_struct/slab_size` 作为首候选，也接受显式候选，或从调用者提供的 seed/BTF type size、`stepBytes` 与上下步数生成有序候选。每个不同 size 使用全新 invocation-local native context，上一轮的 waiter、scan thread 与 mapping 完整终结后才开始下一轮。
- 某候选只有在 KernelSnitch 取得非 sentinel、规范化后落在调用者声明 direct-map 区间且满足全部 collision-hash predicate 的 `mm_struct` 地址时才记为 native match。A301SO 真机证实错误 stride 也可能枚举到位于 slab base 的同一有效对象，因此 native match 不等于已确定 SLUB stride；probe 尝试全部候选并返回 `matchingCandidates` 与逐候选证据，`mmStructSlabSize` 保持空。工具不执行 payload-page preparation、PI route、W1/W2/W3 或内核写入，也不把一次 match 写成设备长期支持。
- 从 Git 历史定点恢复仍需的 KernelSnitch 与哈希/边界逻辑，保留原许可/署名并按当前 plugin/native 边界改写；不恢复旧 App/JNI、payload preparation、profile、backend、构建脚本或兼容入口。

明确非目标：不实现 43499 Attack、payload preparation、route、payload 或提权；不公开 KernelSnitch 内部函数；不接入 KSE，也不由插件把 BTF size 宣称为 stride；不新增 Host 专用 registry/loader；不实现 UI；不支持 Android ARM64 之外的 target；不新增 profile 或 supported-device 声明；不恢复 v1/旧 JNI 兼容层。

## Capabilities

- `kernel-snitch-tool-operations`：一个 bundled 工具插件以 exact-size `findMmStruct` 返回经过验证的 `mm_struct` 地址；内部阶段不公开，调用间不保存状态。
- `kernel-snitch-stride-probe`：独立 `probeMmStructSlabSize` 以 sysfs、显式候选或 seed/BTF 起点按显式步长生成不同 size 并逐个尝试，返回全部 native match 与可追溯证据，不把单次 KernelSnitch match 伪报为已确定 `mmStructSlabSize`，不进入 payload preparation。

## Impact

主要影响 `bundled-plugins/kernel-snitch`、plugin package/native producer 构建接线、`settings.gradle.kts`、`androidApp` bundled archive 列表、对应 contract/API 测试、native host/NDK 测试与全局目标 UML。通用 Host、RunHost wire 与 plugin API 如现有同步 Operation 合同足够则不改；调用内 deadline 由 native parent 强制，Host stop 不新增可续接 handle 或临时接口。

实现任务与批准/门禁证据进入本 change 对应 Beads；`spec_id` 指向本 change 的稳定锚点。真机验收必须保留设备、kernel、候选顺序、每轮资源终态、sysfs 对照、是否触及非 KernelSnitch 阶段及实际日志；host/NDK/package 通过不替代真机 KernelSnitch 或 stride 结论。
