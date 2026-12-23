# P-TOOL-NATIVE-001 AVD smoke：单 module package 与 exact-size 负向结果 — PARTIAL

本记录验证提交 `ac04c4b0` 的单 Gradle module 构建在 ARM64 AVD 上可安装、
启动和执行 production native primitive。AVD 不是物理真机，本记录不替代
P-TOOL-NATIVE-001 真机门禁，不新增 device profile，也不声明 KernelSnitch 在
Android Emulator 上受支持。

## 环境与产物身份

- AVD：`GhostLock_6_6`，system image
  `android-35/google_apis_playstore/arm64-v8a`
- ABI/API：`arm64-v8a` / 35
- Kernel：`6.6.30-android15-8-gdd9c02ccfe27-ab11987101-4k`
- page size：4096
- CPU possible/online：`0-3` / `0-3`
- 执行身份：`uid=2000(shell)`，`u:r:shell:s0`，SELinux Enforcing
- image：`ro.debuggable=0`，没有 `su`；sysfs slab 与 BTF 对 shell 拒绝读取
- device executable SHA-256：
  `d0c0d10e1f7d0728e4e3eafbd9a919326676362264a7f646e5d9615aa3a5d6c4`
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
pages；因此 A301SO driver 固定的 exact size 1024 不可能代表这个 AVD 的
`mm_struct` object size。`/proc/slabinfo` 本身不把 object size 提升为本工具所需
SLUB stride authority，本轮也没有用猜测值继续执行。

## Native exact-size 结果

执行入口是同一 `:bundled-plugins:kernel-snitch` module 产出的
`glks_a301so_device_test`。driver 首轮使用 A301SO 固定几何，只执行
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

## APK 与 Host bootstrap

`:androidApp:installDebug` 成功，`MainActivity` 冷启动成功。APK bundled index
包含三个 archive，第三个 archive 与当前 KernelSnitch archive 哈希一致。

App runtime 实际只安装并启用了 `diagnose` 与 `diagnose-plan-provider`。当前
activation 没有声明 KernelSnitch consumer，因此 bootstrap 没有安装或加载
KernelSnitch package。这证明 archive 已进入 APK，但不证明 generic Host 已执行
KernelSnitch Operation；本轮没有改 activation、伪造 caller 或增加临时入口。

## 命令与边界

核心命令：

```sh
ANDROID_HOME=/Users/nickji/Library/Android/sdk ./gradlew \
  :bundled-plugins:kernel-snitch:stageKernelSnitchA301soDeviceTest \
  :androidApp:installDebug --console=plain

adb push \
  bundled-plugins/kernel-snitch/build/outputs/deviceTest/androidArm64/glks_a301so_device_test \
  /data/local/tmp/glks_a301so_device_test
adb shell \
  'chmod 0755 /data/local/tmp/glks_a301so_device_test; timeout 40 /data/local/tmp/glks_a301so_device_test'
```

<!-- markdownlint-enable MD013 -->

本轮没有运行以下项目，均保持 `NOT_RUN`：

- 用 1280 或其它候选调用 exact primitive；
- 在 AVD 上执行 `probeMmStructSlabSize`；
- packaged Kotlin Operation 经 generic Host/RunHost 的调用；
- 物理设备 APP_UID SELinux domain、冷机或无 KernelSU 真机门禁；
- payload preparation、route、write、handoff 或任何 Attack 阶段。

运行后 `/data/local/tmp/glks_a301so_device_test` 已删除，未观察到 kernel log 中
匹配 panic、oops、kernel fault 或 watchdog 的记录，AVD 已正常关闭且未保存
snapshot。`installDebug` 更新了 AVD userdata 中的 debug APK，并保留既有 App
data；未卸载或清除应用数据。
