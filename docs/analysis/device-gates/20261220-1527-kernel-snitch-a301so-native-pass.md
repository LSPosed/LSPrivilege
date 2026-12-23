# P-TOOL-NATIVE-001 真机门禁：KernelSnitch native exact 与步进 size（A301SO）— PASS

生产实现对应提交 `47d994c4`
（`feat(plugin): add bundled KernelSnitch tool`）。本记录对应的
device-only driver 为
`bundled-plugins/kernel-snitch/src/test/cpp/glks_a301so_device_test.c`。

## 设备与入口

- 最终重跑与清理完成时间：`2026-12-20 16:04:52 -0500`
- 设备：Sony A301SO，fingerprint `Sony/A301SO/A301SO:15/67.2.A.3.178/067002A003017800602211349:user/release-keys`
- Kernel：`5.15.189-android13-8-00016-g51bba4309aac-ab14546557`，
  CPU possible/online 均为 `0-7`
- SELinux：`Enforcing`
- USB ADB：KernelSU root daemon，`uid=0(root)`，`u:r:ksu:s0`
- 被测进程：由 USB root 以 `su 2000 -c` 显式降权启动，`uid=2000(shell)`；SELinux context 仍为 `u:r:ksu:s0`
- 设备 uptime：清理后 `58143.73 s`；KernelSU 已加载，不满足冷机/KernelSU 未加载的攻击门禁前置条件
- 入口：device-only driver 直接调用 production
  `glks_find_mm_struct_exact`；没有复制 KernelSnitch 算法，没有 payload
  preparation、route、写入或 profile 更新

USB root 仅用于读取设备真值、部署 driver、显式切到 UID 2000
和运行后清理。它不是被测 native 查找的调用身份。当前 root `adbd`
同时服务 USB 和无线 transport，因此 transport 名称本身不能证明进程 UID；
本次以显式 `su 2000 -c` 为身份约束。

## 输入与 43499 profile 对照

设备 root-only sysfs 真值：

|项目|实测值|
|---|---:|
|`/sys/kernel/slab/mm_struct/slab_size`|`1024`|
|`/sys/kernel/slab/mm_struct/object_size`|`1000`|
|`/sys/kernel/slab/mm_struct/order`|`3`|
|`/sys/kernel/slab/mm_struct/objs_per_slab`|`32`|

Git 历史中的 43499 A301SO profile 固定
`kernelsnitch.collisions=8`、`kernelsnitch.mm_struct_sz=1024`，release
与本机 kernel 完全相同。该 profile 已不在当前 production tree，本次只把它
作为历史对照，不恢复 profile，也不据此声明当前 `supported`。

最终 driver 输入固定为：`slab_size=1024`、`order=3`、`threads=8`、
`collisions=8`、`waiters=1024`、`possible_cpu_count=8`、CPU 0、
direct-map `[0xffffff8000000000, 0xffffff9000000000)`、canonical
mask/value `0x0f00000000000000`。步进候选按调用顺序为
`768, 832, 896, 960, 1024`；每个候选均新建一次 exact 调用，不共享 native
调用状态。scan-deadline case 从 exact 命中地址所在 half 的反侧选择 32 GiB
区间，以排除已知地址并确保实际进入 scan 后由 deadline 终止。

单一 plugin/module 纠正后的 producer 入口是：

```text
ANDROID_HOME=/Users/nickji/Library/Android/sdk ./gradlew \
  :bundled-plugins:kernel-snitch:stageKernelSnitchA301soDeviceTest \
  --console=plain
```

该 task 使用 AGP/NDK 30 与同一 plugin module 的 CMake target，把同时编译
production `kernel_snitch.c` 的 executable 固定到
`bundled-plugins/kernel-snitch/build/outputs/deviceTest/androidArm64/`。本记录的
真机运行发生在单一 module 纠正之前；纠正只迁移 build owner/path，没有修改
native 源码，但新路径重编的 ELF 未在本记录中重新部署，不能据此冒充新的产物
身份 PASS。原门禁最终被测 ELF SHA-256 为
`f5b70e19c0597909073db67ef668b660f8427a85c53209445e35f0cc2724eead`；
设备端 `sha256sum` 一致。

## 结果

显式 UID 2000 重跑退出码为 `0`：

|operation / size|status / stage|cleanup|地址|elapsed|
|---|---|---:|---|---:|
|exact `1024`|`FOUND / COMPLETE`|`1`|`0xffffff8036b59000`|`2,420,786,770 ns`|
|probe `768`|`NOT_FOUND / SCAN`|`1`|`0`|`15,422,354,161 ns`|
|probe `832`|`NOT_FOUND / SCAN`|`1`|`0`|`14,401,635,203 ns`|
|probe `896`|`NOT_FOUND / SCAN`|`1`|`0`|`13,472,483,589 ns`|
|probe `960`|`NOT_FOUND / SCAN`|`1`|`0`|`12,764,880,203 ns`|
|probe `1024`|`FOUND / COMPLETE`|`1`|`0xffffff8036b59000`|`2,441,034,739 ns`|
|collision deadline|`DEADLINE / COLLISIONS`|`1`|`0`|`213,601,511 ns`|
|scan deadline|`DEADLINE / SCAN`|`1`|`0`|`4,013,559,426 ns`|

两次命中的 `owner_pid=25315`、`owner_start_time_ticks=5797529` 一致。
最终重跑的五个 probe candidate 全部执行，只有 `1024` match；报告语义为
`CANDIDATE_MATCHES / slab_size_inference=UNPROVEN`，不把该轮唯一 match
写成已确定 slab size。sysfs 和历史 43499 profile 是另行读取的 `1024` 真值。

production primitive 现在记录自己创建的 TID；`pthread_join` 后还要求对应
`/proc/self/task/<tid>` 条目消失，才允许 clean return，100 ms 内不消失则走
既有 `Unknown/HELD` 保留路径。driver 在每次返回前后独立采样
`/proc/self/task`、`/proc/self/fd`、`/proc/self/maps` 与 affinity。最终所有
case 都是 `threads=1/1/1`（before/at-return/settled）、FD `5/5`、大于等于
64 GiB 的 mapping `0/0`、affinity 相等、resource probe 无错误。
collision-stage 和 scan-stage deadline 均由同一最终 ELF 固定并通过这些
独立终结检查。

显式 UID 2000 最终重跑原始日志位于本工作树忽略的
`build/device-gates/kernel-snitch-a301so/a301so-shell-run-explicit-uid2000.log`，
SHA-256 为
`c63b19fcb4d4bbfa4110690896ec062a4e214cf295cc96dc70df61bb978438f3`；
逐项值已固化在上表。

下列部署命令已按当前单一 module 的 producer path 更新；本记录中的 stdout 与
设备 SHA 仍属于上段明确的原门禁产物，本次结构纠正没有重新执行这些设备命令：

<!-- markdownlint-disable MD013 -->

```sh
adb -s QV770MFGJ1 push \
  bundled-plugins/kernel-snitch/build/outputs/deviceTest/androidArm64/glks_a301so_device_test \
  /data/local/tmp/glks_a301so_device_test
adb -s QV770MFGJ1 shell \
  'chown shell:shell /data/local/tmp/glks_a301so_device_test; chmod 0755 /data/local/tmp/glks_a301so_device_test; sha256sum /data/local/tmp/glks_a301so_device_test'
adb -s QV770MFGJ1 shell su 2000 -c \
  '/data/local/tmp/glks_a301so_device_test; code=$?; echo GLKS_DEVICE explicit_uid=2000 exit=$code; exit $code'
adb -s QV770MFGJ1 shell \
  'toybox unlink /data/local/tmp/glks_a301so_device_test; test ! -e /data/local/tmp/glks_a301so_device_test'
```

最终原始 stdout（完整）：

```text
GLKS_DEVICE operation=findMmStruct size=1024 transport=0 status=FOUND stage=COMPLETE cleanup=1 errno=0 raw=0xffffff8036b59000 canonical=0xffffff8036b59000 elapsed_ns=2420786770 owner_pid=25315 owner_start=5797529 attempted=7575169 table=2048 collisions=8 threads=1/1/1 settle_ns=573 fds=5/5 maps64g=0/0 affinity=1 probe_error=0
GLKS_DEVICE operation=probeMmStructSlabSize size=768 transport=0 status=NOT_FOUND stage=SCAN cleanup=1 errno=0 raw=0x0000000000000000 canonical=0x0000000000000000 elapsed_ns=15422354161 owner_pid=25315 owner_start=5797529 attempted=90177536 table=2048 collisions=8 threads=1/1/1 settle_ns=573 fds=5/5 maps64g=0/0 affinity=1 probe_error=0
GLKS_DEVICE operation=probeMmStructSlabSize size=832 transport=0 status=NOT_FOUND stage=SCAN cleanup=1 errno=0 raw=0x0000000000000000 canonical=0x0000000000000000 elapsed_ns=14401635203 owner_pid=25315 owner_start=5797529 attempted=83886080 table=2048 collisions=8 threads=1/1/1 settle_ns=781 fds=5/5 maps64g=0/0 affinity=1 probe_error=0
GLKS_DEVICE operation=probeMmStructSlabSize size=896 transport=0 status=NOT_FOUND stage=SCAN cleanup=1 errno=0 raw=0x0000000000000000 canonical=0x0000000000000000 elapsed_ns=13472483589 owner_pid=25315 owner_start=5797529 attempted=77594624 table=2048 collisions=8 threads=1/1/1 settle_ns=573 fds=5/5 maps64g=0/0 affinity=1 probe_error=0
GLKS_DEVICE operation=probeMmStructSlabSize size=960 transport=0 status=NOT_FOUND stage=SCAN cleanup=1 errno=0 raw=0x0000000000000000 canonical=0x0000000000000000 elapsed_ns=12764880203 owner_pid=25315 owner_start=5797529 attempted=73400320 table=2048 collisions=8 threads=1/1/1 settle_ns=625 fds=5/5 maps64g=0/0 affinity=1 probe_error=0
GLKS_DEVICE operation=probeMmStructSlabSize size=1024 transport=0 status=FOUND stage=COMPLETE cleanup=1 errno=0 raw=0xffffff8036b59000 canonical=0xffffff8036b59000 elapsed_ns=2441034739 owner_pid=25315 owner_start=5797529 attempted=7535911 table=2048 collisions=8 threads=1/1/1 settle_ns=781 fds=5/5 maps64g=0/0 affinity=1 probe_error=0
GLKS_DEVICE operation=probeMmStructSlabSize matching_candidates=1 expected_sysfs=1024 expected_found=1
GLKS_DEVICE operation=probeMmStructSlabSize result=CANDIDATE_MATCHES slab_size_inference=UNPROVEN expected_sysfs=1024
GLKS_DEVICE operation=collisionDeadlineCleanup size=1024 transport=0 status=DEADLINE stage=COLLISIONS cleanup=1 errno=0 raw=0x0000000000000000 canonical=0x0000000000000000 elapsed_ns=213601511 owner_pid=25315 owner_start=5797529 attempted=0 table=2048 collisions=0 threads=1/1/1 settle_ns=885 fds=5/5 maps64g=0/0 affinity=1 probe_error=0
GLKS_DEVICE operation=scanDeadlineCleanup size=768 transport=0 status=DEADLINE stage=SCAN cleanup=1 errno=0 raw=0x0000000000000000 canonical=0x0000000000000000 elapsed_ns=4013559426 owner_pid=25315 owner_start=5797529 attempted=17771807 table=2048 collisions=8 threads=1/1/1 settle_ns=886 fds=5/5 maps64g=0/0 affinity=1 probe_error=0
GLKS_DEVICE explicit_uid=2000 exit=0
```

## stride 推断反例与合同纠正

一次中间重跑中，exact `1024` 与 probe `768` 都取得相同地址
`0xffffff8036a66c00`，尽管 sysfs `slab_size=1024`。当目标对象位于 slab
base 等共享候选边界时，错误 stride 仍可能枚举到真实对象；因此
“首个 `FOUND` candidate 就是 slab size”的原假设被真机证伪。该反例日志
SHA-256 为
`9c0be7a894b8f06aa54c2f2f65481df84d6419492d40b70c7a3b0147af4d4ff5`。

反例原始 stdout（完整）：

```text
GLKS_DEVICE operation=findMmStruct size=1024 transport=0 status=FOUND stage=COMPLETE cleanup=1 errno=0 raw=0xffffff8036a66c00 canonical=0xffffff8036a66c00 elapsed_ns=1798921093 owner_pid=32651 owner_start=5682862 attempted=7475422 table=2048 collisions=8 threads=1/2/1 settle_ns=2142136 fds=5/5 maps64g=0/0 affinity=1 probe_error=0
GLKS_DEVICE operation=probeMmStructSlabSize size=768 transport=0 status=FOUND stage=COMPLETE cleanup=1 errno=0 raw=0xffffff8036a66c00 canonical=0xffffff8036a66c00 elapsed_ns=2219391041 owner_pid=32651 owner_start=5682862 attempted=10081530 table=2048 collisions=8 threads=1/2/1 settle_ns=1185469 fds=5/5 maps64g=0/0 affinity=1 probe_error=0
GLKS_DEVICE operation=probeMmStructSlabSize first_found=768 expected_sysfs=1024
GLKS_DEVICE explicit_uid=2000 exit=23
```

<!-- markdownlint-enable MD013 -->

OpenSpec correction `1539f205` 和同批实现据此让
`probeMmStructSlabSize` 尝试所有候选，返回 `matchingCandidates` 和逐项证据，
但保持 `mmStructSlabSize=null`。本插件不公开附件中的 payload preparation，
所以不能单靠 KernelSnitch address match 完成 stride 判定；调用者仍需 sysfs
或其职责内的额外 preparation validator。

运行后检查未发现残留 `glks_a301so_device_test` 进程；`dmesg` 尾部 300
行没有匹配 `panic|oops|BUG:|hung task|refcount|futex|glks` 的行。设备上的
`/data/local/tmp/glks_a301so_device_test` 已用 `toybox unlink` 删除并确认不存在。

## 结论边界

`PASS` 只适用于该 A301SO kernel 上 production C primitive 的 exact-size
查找、全部候选独立尝试、地址 match 证据以及 collision/scan deadline
终结：确定的 `1024` 可取得当前调用进程的 `mm_struct` 地址；每轮资源在下一轮
前回到独立观测基线。步进 operation 不再声称由 address match 确定 SLUB
stride；设备真值 `1024` 来自 root-only sysfs，并与历史 profile 一致。

以下仍为 `NOT_RUN`，不能由本记录外推：

- packaged Kotlin `findMmStruct` / `probeMmStructSlabSize` 经 generic Host、
  RunHost 与 plugin-owned `NATIVE` entry 的真机端到端调用；
- APP_UID 与正常 Android SELinux domain 下的执行；本次 UID 为 2000，但 context 为 KernelSU domain；
- 冷机、KernelSU 未加载、单 route、写验证、handoff 或任何 43499 攻击成功；
- 当前 production profile 的支持声明。
