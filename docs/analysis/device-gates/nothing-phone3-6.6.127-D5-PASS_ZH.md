[English](nothing-phone3-6.6.127-D5-PASS.md) | 简体中文

# NOTHING3-6.6.127-D5 真机门禁：Nothing Phone 3，PASS（前端 + 启用模块后处理）

提交 `58337bd7`（`fix(native): keep the 98260 ptimer W2 uid protocol`）；app
`LSPrivilege 1.2+649`（D4 APK）；分支 `feat/oneplus-414-43499`。日期
2026-12-08。这是前端/后处理门禁，不是又一次攻击门禁：设备已有 root，
native 正确跳过攻击。D4 攻击与 D5 后处理是两次独立运行。

## 设备与入口

- Nothing Phone 3，product `Metroid`，model `A024`，Android 17，
  `uname -r` `6.6.127-android15-8-gf0987337fa35-ab15756704-4k`；serial
  `00020159N000284`。
- 根管理器选择 `com.sukisu.nova`（SukiSU Nova）；CPU 对 2/3；Shizuku
  `已就绪`。
- 设备模块存在且启用：`hybrid_mount`、`im.angry.openeuicc`、
  `zygisk_lsposed`、`zygisksu`；`lspd` 运行；SELinux `Enforcing`。app 的
  安全模式开关保持默认（关闭）。
- 本次启用 app 的 `force_post_process` 偏好；由于管理器已经拥有 root，
  native 预期跳过。

## 管理器前端

从 OnePlus 拉取 Magisk `com.topjohnwu.magisk` 并安装，以观察 GKI 选择器：

- 选择器显示 `自动（推荐）`、`APatch`、`KernelSU`、`SukiSU Nova`；
  该 app 构建中 Magisk 不在列表。D6 之后改为在 GKI 的“显示全部应用”
  中显示 Magisk 为暂不支持且不可选。
- `显示全部应用` 展开为任意已安装应用，并显示“未检测到
  libksud.so/libapd.so”提示；Magisk 仍未出现。自动管理器保持 SukiSU
  Nova。
- 手动选择 APatch（`me.bmax.apatch`）：app 日志为 `manager: apatch`，
  解析 `/data/app/.../libapd.so`，但设备 APatch 未激活
  （`/data/adb/apatch` 不存在，`/system/bin/kp` 不存在）。native 随后
  记录 `APatch already has root; skipping exploit`；实际 root 提供者是
  SukiSU。跳过行为正确，但选择的管理器标签是问题。因此 APatch `kp`
  **未**执行。
- 选择 SukiSU 后下一次运行记录 `KernelSU already has root; skipping
  exploit`，native exit 0。

记录为前端发现：选择器列出了已安装但未激活的 APatch，而 native 的
“already has root”标签跟随选中包，而不是实际提供者。修复需要 provider
检测或未激活管理器 guard；本测试批次未修改。

## D5 结果

跳过攻击后，强制后处理执行。保存的 session 日志：

```
==> post-process: mode=gki builtin=0 modules=1 lsp=1 lsp_running=1 services=1 force=1 apply=1 need=1
==> post-process: soft reboot
```

`session.status`：

```
state=done
mode=gki
zygisk_builtin=0
zygisk_modules=1
lsp_module=1
lsp_running=1
enforce=Enforcing
```

GKI soft-reboot 路径执行 `setprop ctl.restart zygote`；app 进程按预期结束，
设备保持可用，`getenforce` 仍为 `Enforcing`，无 panic。保存的 debug 日志
`20261208-184936/lsprivilege-shizuku-0.log.txt` 承载了 app 面板在 soft
reboot 前显示的内容；由于 app 进程在 soft reboot 时结束，面板本身没有再
dump。保存的 `session.log` 与 `session.status` 已读取。

## 日志

- `Download/lsprivilege-debug-log/20261208-184936/lsprivilege-shizuku-0.log.txt`
  （66 行；`KernelSU already has root; skipping exploit`；native exit 0）
- `/data/local/tmp/lsprivilege/session.log`（post-process force=1、soft reboot）
- `/data/local/tmp/lsprivilege/session.status`（上面的 modules/lsp/enforce）
- APatch 前端运行：`Download/lsprivilege-debug-log/20261208-182337`
  （`manager: apatch`、`apd resolved`、`APatch already has root`）

## 边界

启用模块后处理已在 6.6.127 + SukiSU/Zygisk Next/LSPosed 设备验证。
APatch `kp`、32 位 ashmem compat、43499 route 仍不在本门禁内。D4 攻击
门禁独立保留；D5 因管理器已拥有 root 而没有重跑攻击。
## 后续：有效管理器 label（app 1.2+663）

“选择的管理器”这个 finding 已通过修正会话 label 解决，而不是从选择器里
隐藏 APatch（选择 APatch 正是激活未激活 APatch 的路径）。
`RuntimeConfig::manager_name()` 现在扫描 `/proc/modules`：有 `kernelpatch`
报 APatch，有 `kernelsu` 报 KernelSU，读不到时才回退到所选 daemon。

同一设备、SukiSU root、选中但未激活的 APatch
（`me.bmax.apatch`）验证：native 日志为

```
[-] KernelSU already has root; skipping exploit
```

而不是 `APatch already has root`。选择器/日志仍显示所选包作为偏好；
effective provider 行以及 `ready`/`already has root` label 使用已加载模块。
app `1.2+663`，native 构建 `28.2.13676358`，`lint-tidy` 干净。

与 label 修改前的 `bf27fcfa` 构建运行 `cmp_disasm`：PASS；`owner_thread`
IDENTICAL，另外五个为 `LAYOUT-SHIFT`，只有带注解的地址操作数不同。本
Windows host 没有运行 host tests：MinGW `c++` 缺少 POSIX 头
（`sys/mman.h`）；这是 label-only 改动的显式 host-test 门禁缺口。
