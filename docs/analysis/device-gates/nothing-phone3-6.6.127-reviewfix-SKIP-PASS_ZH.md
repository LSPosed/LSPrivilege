[English](nothing-phone3-6.6.127-reviewfix-SKIP-PASS.md) | [简体中文](nothing-phone3-6.6.127-reviewfix-SKIP-PASS_ZH.md)

# NOTHING3-6.6.127-REVFIX-SKIP 真机门禁：Nothing Phone 3 GKI 跳过路径冒烟，PASS

提交 `2991dec75d`..`a3790b89b5`，基于 `5bb0a5d8`；app
`versionCode=671`。日期 2026-12-12。

## 设备与入口

- Nothing Phone 3 `A024`（Metroid），Android 17，`uname -r`
  `6.6.127-android15-8-gf0987337fa35-ab15756704-4k`，序列号
  `00020159N000284`；热机（`uptime` 5 h 42 min），SELinux `Enforcing`。
- 根管理器：`com.sukisu.nova`；`kernelsu` 模块已加载；`su -c 'id -u'` 返回
  `0`。App 显示的 CPU 对为 `2,3 · 3.01 GHz`。
- Shizuku 13.x 服务通过 Shizuku app 的 ADB 启动器（`libshizuku.so`）重启，
  pid 17650；app 显示 `Shizuku 已就绪`。

## 结果

- app 671 安装并启动；能解析内置 6.6.127 profile 与 sukiSU Nova 管理器，无报错。
- 运行在“已有 root”守卫处停止：
  `[-] KernelSU already has root; skipping exploit (cold boot for a clean run,
  or enable the forced test)`；app 记录
  `post-process: skipped because the exploit did not run`，退出码 0，主界面
  没有后处理卡片。
- 未执行漏洞、未重启 zygote、未重启设备；`getenforce` 仍为 `Enforcing`。

## 日志

- 宿主机证据（未跟踪）：`build/review/ui-nothing3.xml`（就绪状态）、
  `build/review/ui-nothing4.xml`（跳过日志页）。
- 设备：本次运行未产生新的 debug-log 目录（native 在守卫处退出）；原有
  `Download/lsprivilege-debug-log/` 记录未改动。

## 范围

这是跳过路径冒烟，不是攻击门禁：本批不改 GKI 的 native 攻击路径（共享 setup
阶段与 98260/43499 流水线保持字节一致；只改了 app 的后处理决策与状态失效化，
这两项已在 OnePlus 4.14 门禁中验证）。本次确认安装/启动、profile 与管理器
解析，以及 GKI 设备上的通用跳过分支。