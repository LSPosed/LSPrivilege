[English](oneplus-7-pro-4.14-app-postprocess-PASS.md) | [简体中文](oneplus-7-pro-4.14-app-postprocess-PASS_ZH.md)

# ONEPLUS-414 app 后处理门禁：OnePlus 7 Pro 4.14，PASS

> 出处说明（2026-12-11 复核）：当时未记录被测提交；应用为
> `versionCode=660`。本记录由 `ca1e3219`（`docs(session): record the integration plan, audit and post-process gate`）加入。

> 来源注记（2026-12-07 审查）：保留记录未写明实际 CPU 对；本设备验证过的复现对为 4/5。后续 C 修复门禁在 4/5 上 3/3 PASS。本历史 PASS 早于审查修复。


分支 `feat/oneplus-414-43499`；日期 2026-12-06。承接 B2/B3 门禁
（`oneplus-7-pro-4.14-B2-B3-PASS.md`）。

## 设备与构建

- OnePlus 7 Pro `GM1910`，Android 11，`4.14.190-perf+`，bootloader 锁定。
- app debug 构建 `LSPrivilege-v1.2(630)`；Shizuku `13.6.0` shell；Magisk 31.1。
- UI 验证期间设备处于活动的 Magisk/Zygisk/LSPosed 会话（`Enforcing`）。

## 管理器选择器与日志标签

- 4.14 上，**“显示全部应用”前**只显示“自动（推荐）”和 **Magisk**
  （`com.topjohnwu.magisk`）。
- 点开后显示 Magisk、**KernelSU-Next**（`com.rifsxd.ksunext`，通过 ksud 库
  识别，属于下游管理器）以及其余用户应用。
- 会话输出统一为 `[mag]`，并带 `manager: magisk`：
  设备日志 `Download/lsprivilege-debug-log/20261206-134528/lsprivilege-shizuku-0.log.txt`
  中为 `[mag] ==> post-process: mode=magisk ...`。
- 已存在 Magisk root 且关闭强制攻击时，native 日志现在为
  `[-] Magisk already has root; skipping exploit`（不再误写 KernelSU）。

## 首次使用卡片与倒计时

停掉 `lspd` 并删除 `session.status` 后，一次跳过运行（已有 Magisk root）执行
仅检测路径并写出：

```text
state=done
magisk=31.1:MAGISK:R
zygisk_modules=1
lsp_module=1
lsp_running=0
enforce=Enforcing
```

主界面顶部出现后处理卡片：

```text
会话后处理
Zygisk/LSPosed 已安装但尚未生效，重启后应用。
伪重启（重启 zygote）
```

点击后出现 10 秒对话框（抓取到 `6 秒后执行后处理`）。取消后 zygote pid 不变
（`11024 -> 11024`），脚本未执行。

## 执行

第二次触发让倒计时走完；root 侧脚本经 `/debug_ramdisk/magisk su` 运行，重启
一次 zygote 并启动模块服务。结果：

```text
zn-daemon、zn-nsdaemon-zygote、zn-zygisk-companion64、lspd、新的 zygote/system_server
zygisk_modules=1
lsp_module=1
lsp_running=1
bootloop=0
getenforce=Enforcing
```

## 发现并修复的回归

本批调试中反复的手动/强制 daemon 重启触发了 Magisk bootloop 保护：
`bootloop=3`，`/data/adb/modules/zygisk_lsposed` 与
`/data/adb/modules/zygisksu` 出现 mode-000 `disable` 标记，`zn-daemon`/`lspd`
消失。最终脚本：

- `lspd` 已存活时跳过后处理重阶段；
- 唯一需要的 daemon 重启前重置 `bootloop=0`；
- 恢复时只删除 mode-000 安全模式标记（保留可读的用户 disable）；
- setup 的冷启动 daemon 启动保持条件化，不会重启健康 daemon。

修复后卡片执行恢复活动会话，`bootloop` 保持 0。

## 范围

- GKI 软重启（`setprop ctl.restart zygote`）已实现但未验证：本批没有 GKI 真机。
- direct app-UID 仍在 `perf_event_open` 处失败；本设备使用 Shizuku。
