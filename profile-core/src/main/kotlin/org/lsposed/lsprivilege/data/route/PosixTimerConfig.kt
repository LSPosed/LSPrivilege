package org.lsposed.lsprivilege.data.route

/** One profile field and its unsigned width. */
data class RouteFieldSpec(val name: String, val wide: Boolean)

/** Preserves optional native `route.posix_timer_uaf` fields without deriving layout values. */
data class PosixTimerConfig(
    val timerCreateLow: ULong? = null,
    val timerSiteOffset: ULong? = null,
    val timerAllocSize: UInt? = null,
    val credReqSize: UInt? = null,
    val credAllocSize: UInt? = null,
    val taskAllocSize: UInt? = null,
    val copyProcessLow: ULong? = null,
    val panicOnWarn: ULong? = null,
    val rootUser: ULong? = null,
    val initUserNs: ULong? = null,
    val initUcounts: ULong? = null,
    val initGroups: ULong? = null,
    val credUidOff: UInt? = null,
    val credCapsOff: UInt? = null,
    val credSecurityOff: UInt? = null,
    val credUserOff: UInt? = null,
    val credUserNsOff: UInt? = null,
    val credUcountsOff: UInt? = null,
    val credGroupsOff: UInt? = null,
    val fakeTsecOff: UInt? = null,
    val selinuxBlobOff: UInt? = null,
    val sysExitTpFuncsOff: ULong? = null,
) : RouteConfig {
    override fun entries(): List<Pair<String, ULong>> = buildList {
        timerCreateLow?.let { add("timer_create_low" to it) }
        timerSiteOffset?.let { add("timer_site_offset" to it) }
        timerAllocSize?.let { add("timer_alloc_size" to it.toULong()) }
        credReqSize?.let { add("cred_req_size" to it.toULong()) }
        credAllocSize?.let { add("cred_alloc_size" to it.toULong()) }
        taskAllocSize?.let { add("task_alloc_size" to it.toULong()) }
        copyProcessLow?.let { add("copy_process_low" to it) }
        panicOnWarn?.let { add("panic_on_warn" to it) }
        rootUser?.let { add("root_user" to it) }
        initUserNs?.let { add("init_user_ns" to it) }
        initUcounts?.let { add("init_ucounts" to it) }
        initGroups?.let { add("init_groups" to it) }
        credUidOff?.let { add("cred_uid_off" to it.toULong()) }
        credCapsOff?.let { add("cred_caps_off" to it.toULong()) }
        credSecurityOff?.let { add("cred_security_off" to it.toULong()) }
        credUserOff?.let { add("cred_user_off" to it.toULong()) }
        credUserNsOff?.let { add("cred_user_ns_off" to it.toULong()) }
        credUcountsOff?.let { add("cred_ucounts_off" to it.toULong()) }
        credGroupsOff?.let { add("cred_groups_off" to it.toULong()) }
        fakeTsecOff?.let { add("fake_tsec_off" to it.toULong()) }
        selinuxBlobOff?.let { add("selinux_blob_off" to it.toULong()) }
        sysExitTpFuncsOff?.let { add("sys_exit_tp_funcs_off" to it) }
    }

    override fun apply(key: String, value: ULong): RouteConfig = when (key) {
        "timer_create_low" -> copy(timerCreateLow = value)
        "timer_site_offset" -> copy(timerSiteOffset = value)
        "timer_alloc_size" -> copy(timerAllocSize = value.toUIntChecked())
        "cred_req_size" -> copy(credReqSize = value.toUIntChecked())
        "cred_alloc_size" -> copy(credAllocSize = value.toUIntChecked())
        "task_alloc_size" -> copy(taskAllocSize = value.toUIntChecked())
        "copy_process_low" -> copy(copyProcessLow = value)
        "panic_on_warn" -> copy(panicOnWarn = value)
        "root_user" -> copy(rootUser = value)
        "init_user_ns" -> copy(initUserNs = value)
        "init_ucounts" -> copy(initUcounts = value)
        "init_groups" -> copy(initGroups = value)
        "cred_uid_off" -> copy(credUidOff = value.toUIntChecked())
        "cred_caps_off" -> copy(credCapsOff = value.toUIntChecked())
        "cred_security_off" -> copy(credSecurityOff = value.toUIntChecked())
        "cred_user_off" -> copy(credUserOff = value.toUIntChecked())
        "cred_user_ns_off" -> copy(credUserNsOff = value.toUIntChecked())
        "cred_ucounts_off" -> copy(credUcountsOff = value.toUIntChecked())
        "cred_groups_off" -> copy(credGroupsOff = value.toUIntChecked())
        "fake_tsec_off" -> copy(fakeTsecOff = value.toUIntChecked())
        "selinux_blob_off" -> copy(selinuxBlobOff = value.toUIntChecked())
        "sys_exit_tp_funcs_off" -> copy(sysExitTpFuncsOff = value)
        else -> this
    }

    companion object {
        val EMPTY = PosixTimerConfig()

        /** App validation/editor metadata; keep in sync with [entries].
         * `sys_exit_tp_funcs_off` is deliberately absent: it is optional
         * (absent = no vr.ko de-tag stage) and must not be forced non-null. */
        val Fields: List<RouteFieldSpec> = listOf(
            RouteFieldSpec("timer_create_low", true),
            RouteFieldSpec("timer_site_offset", true),
            RouteFieldSpec("timer_alloc_size", false),
            RouteFieldSpec("cred_req_size", false),
            RouteFieldSpec("cred_alloc_size", false),
            RouteFieldSpec("task_alloc_size", false),
            RouteFieldSpec("copy_process_low", true),
            RouteFieldSpec("panic_on_warn", true),
            RouteFieldSpec("root_user", true),
            RouteFieldSpec("init_user_ns", true),
            RouteFieldSpec("init_ucounts", true),
            RouteFieldSpec("init_groups", true),
            RouteFieldSpec("cred_uid_off", false),
            RouteFieldSpec("cred_caps_off", false),
            RouteFieldSpec("cred_security_off", false),
            RouteFieldSpec("cred_user_off", false),
            RouteFieldSpec("cred_user_ns_off", false),
            RouteFieldSpec("cred_ucounts_off", false),
            RouteFieldSpec("cred_groups_off", false),
            RouteFieldSpec("fake_tsec_off", false),
            RouteFieldSpec("selinux_blob_off", true),
        )

        fun from(value: (String) -> Long?): PosixTimerConfig = PosixTimerConfig(
            timerCreateLow = value("route.posix_timer_uaf.timer_create_low")?.toULong(),
            timerSiteOffset = value("route.posix_timer_uaf.timer_site_offset")?.toULong(),
            timerAllocSize = value("route.posix_timer_uaf.timer_alloc_size")?.toULong()?.toUIntChecked(),
            credReqSize = value("route.posix_timer_uaf.cred_req_size")?.toULong()?.toUIntChecked(),
            credAllocSize = value("route.posix_timer_uaf.cred_alloc_size")?.toULong()?.toUIntChecked(),
            taskAllocSize = value("route.posix_timer_uaf.task_alloc_size")?.toULong()?.toUIntChecked(),
            copyProcessLow = value("route.posix_timer_uaf.copy_process_low")?.toULong(),
            panicOnWarn = value("route.posix_timer_uaf.panic_on_warn")?.toULong(),
            rootUser = value("route.posix_timer_uaf.root_user")?.toULong(),
            initUserNs = value("route.posix_timer_uaf.init_user_ns")?.toULong(),
            initUcounts = value("route.posix_timer_uaf.init_ucounts")?.toULong(),
            initGroups = value("route.posix_timer_uaf.init_groups")?.toULong(),
            credUidOff = value("route.posix_timer_uaf.cred_uid_off")?.toULong()?.toUIntChecked(),
            credCapsOff = value("route.posix_timer_uaf.cred_caps_off")?.toULong()?.toUIntChecked(),
            credSecurityOff = value("route.posix_timer_uaf.cred_security_off")?.toULong()?.toUIntChecked(),
            credUserOff = value("route.posix_timer_uaf.cred_user_off")?.toULong()?.toUIntChecked(),
            credUserNsOff = value("route.posix_timer_uaf.cred_user_ns_off")?.toULong()?.toUIntChecked(),
            credUcountsOff = value("route.posix_timer_uaf.cred_ucounts_off")?.toULong()?.toUIntChecked(),
            credGroupsOff = value("route.posix_timer_uaf.cred_groups_off")?.toULong()?.toUIntChecked(),
            fakeTsecOff = value("route.posix_timer_uaf.fake_tsec_off")?.toULong()?.toUIntChecked(),
            selinuxBlobOff = value("route.posix_timer_uaf.selinux_blob_off")?.toULong()?.toUIntChecked(),
            sysExitTpFuncsOff = value("route.posix_timer_uaf.sys_exit_tp_funcs_off")?.toULong(),
        )
    }
}

private fun ULong.toUIntChecked(): UInt {
    require(this <= UInt.MAX_VALUE.toULong()) { "POSIX timer allocation size exceeds UInt range" }
    return toUInt()
}
