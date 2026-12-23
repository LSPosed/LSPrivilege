# P-TOOL-NATIVE-001 AVD smoke：单 module package 与 size 步进结果 — PARTIAL

本记录验证提交 `ac04c4b0` 的单 Gradle module 和 production native primitive，
以及随后本批增加的 device-only step driver。driver 在 ARM64 AVD 上对六个候选
size 逐个同步阻塞调用。AVD 不是物理真机，本记录不替代 P-TOOL-NATIVE-001
真机门禁，不新增 device profile，也不声明 KernelSnitch 在 Android Emulator 上
受支持。

## 环境与产物身份

- AVD：`GhostLock_6_6`，system image
  `android-35/google_apis_playstore/arm64-v8a`
- ABI/API：`arm64-v8a` / 35
- Kernel：`6.6.30-android15-8-gdd9c02ccfe27-ab11987101-4k`
- page size：4096
- CPU possible/online：`0-3` / `0-3`
- 执行身份：`uid=2000(shell)`，`u:r:shell:s0`，SELinux Enforcing
- image：`ro.debuggable=0`，没有 `su`；sysfs slab 与 BTF 对 shell 拒绝读取
- AVD step evidence executable SHA-256：
  `beea21af66653699dd76e3b48736cbe19cd782daf1c1fc1d0c07b3cc37f5a03d`
- `kernel-snitch.glplugin.zip` SHA-256：
  `afdc0e6c359adfc41195fd4f4250f55611ebdcbd84b4cc86a84dad217cb62a7e`

host 与 AVD 上的 device executable SHA-256 一致。APK
`LSPrivilege-v2.0.12(1600)-arm64-v8a-debug.apk` 内
`assets/lsprivilege-plugins/archives/0002.glplugin.zip` 的 SHA-256 与工作树
KernelSnitch archive 一致。

## AVD slab 观测

虽然 sysfs 被拒绝，shell 可读取 `/proc/slabinfo`：

```text
mm_struct 200 200 1280 25 8 : tunables 0 0 0 : slabdata 8 8 0
```

该镜像报告 `mm_struct` object size 1280、每 slab 25 objects、每 slab 8
pages；因此 A301SO driver 固定的 exact size 1024 不代表这个 AVD 报告的
`mm_struct` object size。`/proc/slabinfo` 的 object size 是独立观测，但不自动成为
本工具所需的 SLUB stride authority。

## Native exact-size 基线

执行入口是同一 `:bundled-plugins:kernel-snitch` module 产出的
`glks_a301so_device_test`。该基线 ELF 的 SHA-256 是
`d0c0d10e1f7d0728e4e3eafbd9a919326676362264a7f646e5d9615aa3a5d6c4`。
driver 首轮使用 A301SO 固定几何，只执行
`findMmStruct(size=1024)`；该轮完成后因断言未找到预期地址而退出，未进入后续
probe/deadline cases：

<!-- markdownlint-disable MD013 -->

```text
GLKS_DEVICE operation=findMmStruct size=1024 transport=0 status=NOT_FOUND stage=SCAN cleanup=1 errno=0 raw=0x0000000000000000 canonical=0x0000000000000000 elapsed_ns=1569452084 owner_pid=4084 owner_start=4539 attempted=67108864 table=2048 collisions=8 threads=1/1/1 settle_ns=125 fds=5/5 maps64g=0/0 affinity=1 probe_error=0
GLKS_AVD exit=10
```

判定：

- native call 同步返回 `NOT_FOUND/SCAN`，不是 crash、hang 或 ABI failure；
- `cleanup=1`；threads `1/1/1`、fd `5/5`、大映射 `0/0`、affinity 恢复；
- 退出码 10 是 device driver 对“固定 1024 未找到”的预期断言码；
- AVD object size 已证明 A301SO 的 1024 输入不适用于此镜像，不能把本轮
  `NOT_FOUND` 归因于 KernelSnitch 算法不支持 6.6。

## Native size 步进结果

测试 driver 增加 `--probe-only <possible-cpu-count> <mm-slab-order> <size...>`
入口。它不改变 product ABI；每个候选都以 fresh native context 调用 production
`glks_find_mm_struct_exact`，前一次同步返回且完成 cleanup 后才尝试下一项。driver
只汇总候选命中，不计算或声明 stride。

对上述已记录 SHA 的 ELF 执行
`1024 1088 1152 1216 1280 1344`，完整候选状态是：

<!-- markdownlint-disable MD013 -->

```text
GLKS_DEVICE operation=probeMmStructSlabSize size=1024 transport=0 status=NOT_FOUND stage=SCAN cleanup=1 errno=0 raw=0x0000000000000000 canonical=0x0000000000000000 elapsed_ns=1564667501 owner_pid=3272 owner_start=1733 attempted=67108864 table=1024 collisions=8 threads=1/1/1 settle_ns=41 fds=5/5 maps64g=0/0 affinity=1 probe_error=0
GLKS_DEVICE operation=probeMmStructSlabSize size=1088 transport=0 status=NOT_FOUND stage=SCAN cleanup=1 errno=0 raw=0x0000000000000000 canonical=0x0000000000000000 elapsed_ns=1452036835 owner_pid=3272 owner_start=1733 attempted=65011712 table=1024 collisions=8 threads=1/1/1 settle_ns=125 fds=5/5 maps64g=0/0 affinity=1 probe_error=0
GLKS_DEVICE operation=probeMmStructSlabSize size=1152 transport=0 status=NOT_FOUND stage=SCAN cleanup=1 errno=0 raw=0x0000000000000000 canonical=0x0000000000000000 elapsed_ns=1356982708 owner_pid=3272 owner_start=1733 attempted=60817408 table=1024 collisions=8 threads=1/1/1 settle_ns=125 fds=5/5 maps64g=0/0 affinity=1 probe_error=0
GLKS_DEVICE operation=probeMmStructSlabSize size=1216 transport=0 status=NOT_FOUND stage=SCAN cleanup=1 errno=0 raw=0x0000000000000000 canonical=0x0000000000000000 elapsed_ns=1257078917 owner_pid=3272 owner_start=1733 attempted=56623104 table=1024 collisions=8 threads=1/1/1 settle_ns=125 fds=5/5 maps64g=0/0 affinity=1 probe_error=0
GLKS_DEVICE operation=probeMmStructSlabSize size=1280 transport=0 status=FOUND stage=COMPLETE cleanup=1 errno=0 raw=0xffffff813430a300 canonical=0xffffff813430a300 elapsed_ns=402605334 owner_pid=3272 owner_start=1733 attempted=16503674 table=1024 collisions=8 threads=1/1/1 settle_ns=125 fds=5/5 maps64g=0/0 affinity=1 probe_error=0
GLKS_DEVICE operation=probeMmStructSlabSize size=1344 transport=0 status=NOT_FOUND stage=SCAN cleanup=1 errno=0 raw=0x0000000000000000 canonical=0x0000000000000000 elapsed_ns=1145412959 owner_pid=3272 owner_start=1733 attempted=52428800 table=1024 collisions=8 threads=1/1/1 settle_ns=125 fds=5/5 maps64g=0/0 affinity=1 probe_error=0
GLKS_DEVICE operation=probeMmStructSlabSize result=CANDIDATE_MATCHES matching_candidates=1 not_found_candidates=5 inconclusive_candidates=0 matching_address=0xffffff813430a300 attempts=6 slab_size_inference=UNPROVEN
GLKS_AVD_EXIT=0
```

<!-- markdownlint-enable MD013 -->

本轮只有 1280 命中，且与 `/proc/slabinfo` 的独立 object-size 观测相同；一次
address match 仍不能单独证明输入就是真实 slab stride，因此 driver 保持
`slab_size_inference=UNPROVEN`。本轮六个候选均为 `cleanup=1`、threads
`1/1/1`、fd `5/5`、大映射 `0/0`、affinity 恢复，owner PID/start 一致；未出现
超时、crash 或 ABI failure。另一次仅含 `-1` 的负向调用在进入 native 前以退出码
42 拒绝。

代码审查后，driver 又增加整批候选预校验、ordered-distinct 去重以及更严格的
status/address 一致性检查；这些修订及随后命名清理只通过 host/NDK 门禁，未在
AVD 重跑，本记录不把上述旧 ELF 结果归属于修订后的 executable。

## APK 与 Host bootstrap

`:androidApp:installDebug` 成功，`MainActivity` 冷启动成功。APK bundled index
包含三个 archive，第三个 archive 与当前 KernelSnitch archive 哈希一致。

App runtime 实际只安装并启用了 `diagnose` 与 `diagnose-plan-provider`。当前
activation 没有声明 KernelSnitch consumer，因此 bootstrap 没有安装或加载
KernelSnitch package。这证明 archive 已进入 APK，但不证明 generic Host 已执行
KernelSnitch Operation；本轮没有改 activation、伪造 caller 或增加临时入口。

## 命令与边界

重命名前的实际运行命令：

```sh
ANDROID_HOME=/Users/nickji/Library/Android/sdk ./gradlew \
  :bundled-plugins:kernel-snitch:stageKernelSnitchA301soDeviceTest \
  :androidApp:installDebug --console=plain

ELF=bundled-plugins/kernel-snitch/build/outputs/deviceTest/androidArm64/\
glks_a301so_device_test
adb push "$ELF" /data/local/tmp/glks_a301so_device_test
adb shell \
  'chmod 0755 /data/local/tmp/glks_a301so_device_test; \
   timeout 130 /data/local/tmp/glks_a301so_device_test \
     --probe-only 4 3 1024 1088 1152 1216 1280 1344'
```

<!-- markdownlint-enable MD013 -->

本轮没有运行以下项目，均保持 `NOT_RUN`：

- packaged Kotlin Operation 经 generic Host/RunHost 的调用；
- 物理设备 APP_UID SELinux domain、冷机或无 KernelSU 真机门禁；
- payload preparation、route、write、handoff 或任何 Attack 阶段。

最终运行后 `/data/local/tmp/glks_a301so_device_test` 已删除；kernel log 中未观察到
匹配 panic、oops、kernel fault 或 watchdog 的记录。AVD 已正常关闭且未保存
snapshot。先前的 `installDebug` 更新了 AVD userdata 中的 debug APK，并保留既有
App data；本轮步进没有再次安装、卸载或清除应用数据。
