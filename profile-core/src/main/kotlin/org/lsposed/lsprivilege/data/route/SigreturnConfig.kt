package org.lsposed.lsprivilege.data.route

/**
 * `route.sigreturn_stack` section. Mirrors native `SigreturnLayout`: the
 * rt_sigreturn vregs overlay, the select fd_set stack table and the ashmem fops
 * swap are build-shaped, so every value is optional and absence is preserved.
 */
data class SigreturnConfig(
    val waiterShift: Int? = null,
    val waiterOff: Int? = null,
    val rtSigreturnOff: ULong? = null,
    val probeLow: ULong? = null,
    val probeHigh: ULong? = null,
    val holderGetFdSetOff: ULong? = null,
    val holderCoreSelectOff: ULong? = null,
    val holderDoSelectOff: ULong? = null,
    val ashmemMiscFops: ULong? = null,
    val ashmemFops: ULong? = null,
    val credUidOff: UInt? = null,
    val credSecurebitsOff: UInt? = null,
    val credCapsOff: UInt? = null,
    val credSecurityOff: UInt? = null,
    val capsSlots: UInt? = null,
    val futexWakeOff: ULong? = null,
    val futexWakeSize: UInt? = null,
    val kaslrAlign: ULong? = null,
    val configfsReadOff: ULong? = null,
    val configfsWriteOff: ULong? = null,
    val ashmemIoctlOff: ULong? = null,
    val ashmemCompatIoctlOff: ULong? = null,
    val ashmemMmapOff: ULong? = null,
    val ashmemOpenOff: ULong? = null,
    val ashmemReleaseOff: ULong? = null,
    val noopLlseekOff: ULong? = null,
    val genericSpliceReadOff: ULong? = null,
) : RouteConfig {
    override fun entries(): List<Pair<String, ULong>> = buildList {
        waiterShift?.let { add("waiter_shift" to it.toLong().toULong()) }
        waiterOff?.let { add("waiter_off" to it.toLong().toULong()) }
        rtSigreturnOff?.let { add("rt_sigreturn_off" to it) }
        probeLow?.let { add("probe_low" to it) }
        probeHigh?.let { add("probe_high" to it) }
        holderGetFdSetOff?.let { add("holder_get_fd_set_off" to it) }
        holderCoreSelectOff?.let { add("holder_core_select_off" to it) }
        holderDoSelectOff?.let { add("holder_do_select_off" to it) }
        ashmemMiscFops?.let { add("ashmem_misc_fops" to it) }
        ashmemFops?.let { add("ashmem_fops" to it) }
        credUidOff?.let { add("cred_uid_off" to it.toULong()) }
        credSecurebitsOff?.let { add("cred_securebits_off" to it.toULong()) }
        credCapsOff?.let { add("cred_caps_off" to it.toULong()) }
        credSecurityOff?.let { add("cred_security_off" to it.toULong()) }
        capsSlots?.let { add("caps_slots" to it.toULong()) }
        futexWakeOff?.let { add("futex_wake_off" to it) }
        futexWakeSize?.let { add("futex_wake_size" to it.toULong()) }
        kaslrAlign?.let { add("kaslr_align" to it) }
        configfsReadOff?.let { add("configfs_read_off" to it) }
        configfsWriteOff?.let { add("configfs_write_off" to it) }
        ashmemIoctlOff?.let { add("ashmem_ioctl_off" to it) }
        ashmemCompatIoctlOff?.let { add("ashmem_compat_ioctl_off" to it) }
        ashmemMmapOff?.let { add("ashmem_mmap_off" to it) }
        ashmemOpenOff?.let { add("ashmem_open_off" to it) }
        ashmemReleaseOff?.let { add("ashmem_release_off" to it) }
        noopLlseekOff?.let { add("noop_llseek_off" to it) }
        genericSpliceReadOff?.let { add("generic_splice_read_off" to it) }
    }

    override fun apply(key: String, value: ULong): RouteConfig = when (key) {
        "waiter_shift" -> copy(waiterShift = value.toLong().toIntChecked())
        "waiter_off" -> copy(waiterOff = value.toLong().toIntChecked())
        "rt_sigreturn_off" -> copy(rtSigreturnOff = value)
        "probe_low" -> copy(probeLow = value)
        "probe_high" -> copy(probeHigh = value)
        "holder_get_fd_set_off" -> copy(holderGetFdSetOff = value)
        "holder_core_select_off" -> copy(holderCoreSelectOff = value)
        "holder_do_select_off" -> copy(holderDoSelectOff = value)
        "ashmem_misc_fops" -> copy(ashmemMiscFops = value)
        "ashmem_fops" -> copy(ashmemFops = value)
        "cred_uid_off" -> copy(credUidOff = value.toUIntChecked())
        "cred_securebits_off" -> copy(credSecurebitsOff = value.toUIntChecked())
        "cred_caps_off" -> copy(credCapsOff = value.toUIntChecked())
        "cred_security_off" -> copy(credSecurityOff = value.toUIntChecked())
        "caps_slots" -> copy(capsSlots = value.toUIntChecked())
        "futex_wake_off" -> copy(futexWakeOff = value)
        "futex_wake_size" -> copy(futexWakeSize = value.toUIntChecked())
        "kaslr_align" -> copy(kaslrAlign = value)
        "configfs_read_off" -> copy(configfsReadOff = value)
        "configfs_write_off" -> copy(configfsWriteOff = value)
        "ashmem_ioctl_off" -> copy(ashmemIoctlOff = value)
        "ashmem_compat_ioctl_off" -> copy(ashmemCompatIoctlOff = value)
        "ashmem_mmap_off" -> copy(ashmemMmapOff = value)
        "ashmem_open_off" -> copy(ashmemOpenOff = value)
        "ashmem_release_off" -> copy(ashmemReleaseOff = value)
        "noop_llseek_off" -> copy(noopLlseekOff = value)
        "generic_splice_read_off" -> copy(genericSpliceReadOff = value)
        else -> this
    }

    companion object {
        val EMPTY = SigreturnConfig()

        /** App validation/editor metadata; keep in sync with [entries]. */
        val Fields: List<RouteFieldSpec> = listOf(
            RouteFieldSpec("waiter_shift", true),
            RouteFieldSpec("waiter_off", true),
            RouteFieldSpec("rt_sigreturn_off", true),
            RouteFieldSpec("probe_low", true),
            RouteFieldSpec("probe_high", true),
            RouteFieldSpec("holder_get_fd_set_off", true),
            RouteFieldSpec("holder_core_select_off", true),
            RouteFieldSpec("holder_do_select_off", true),
            RouteFieldSpec("ashmem_misc_fops", true),
            RouteFieldSpec("ashmem_fops", true),
            RouteFieldSpec("cred_uid_off", false),
            RouteFieldSpec("cred_securebits_off", false),
            RouteFieldSpec("cred_caps_off", false),
            RouteFieldSpec("cred_security_off", false),
            RouteFieldSpec("caps_slots", false),
            RouteFieldSpec("futex_wake_off", true),
            RouteFieldSpec("futex_wake_size", false),
            RouteFieldSpec("kaslr_align", true),
            RouteFieldSpec("configfs_read_off", true),
            RouteFieldSpec("configfs_write_off", true),
            RouteFieldSpec("ashmem_ioctl_off", true),
            RouteFieldSpec("ashmem_compat_ioctl_off", true),
            RouteFieldSpec("ashmem_mmap_off", true),
            RouteFieldSpec("ashmem_open_off", true),
            RouteFieldSpec("ashmem_release_off", true),
            RouteFieldSpec("noop_llseek_off", true),
            RouteFieldSpec("generic_splice_read_off", true),
        )

        fun from(value: (String) -> Long?): SigreturnConfig = SigreturnConfig(
            waiterShift = value("route.sigreturn_stack.waiter_shift")?.toIntChecked(),
            waiterOff = value("route.sigreturn_stack.waiter_off")?.toIntChecked(),
            rtSigreturnOff = value("route.sigreturn_stack.rt_sigreturn_off")?.toULong(),
            probeLow = value("route.sigreturn_stack.probe_low")?.toULong(),
            probeHigh = value("route.sigreturn_stack.probe_high")?.toULong(),
            holderGetFdSetOff = value("route.sigreturn_stack.holder_get_fd_set_off")?.toULong(),
            holderCoreSelectOff = value("route.sigreturn_stack.holder_core_select_off")?.toULong(),
            holderDoSelectOff = value("route.sigreturn_stack.holder_do_select_off")?.toULong(),
            ashmemMiscFops = value("route.sigreturn_stack.ashmem_misc_fops")?.toULong(),
            ashmemFops = value("route.sigreturn_stack.ashmem_fops")?.toULong(),
            credUidOff = value("route.sigreturn_stack.cred_uid_off")?.toULong()?.toUIntChecked(),
            credSecurebitsOff = value("route.sigreturn_stack.cred_securebits_off")
                ?.toULong()?.toUIntChecked(),
            credCapsOff = value("route.sigreturn_stack.cred_caps_off")?.toULong()?.toUIntChecked(),
            credSecurityOff = value("route.sigreturn_stack.cred_security_off")
                ?.toULong()?.toUIntChecked(),
            capsSlots = value("route.sigreturn_stack.caps_slots")?.toULong()?.toUIntChecked(),
            futexWakeOff = value("route.sigreturn_stack.futex_wake_off")?.toULong(),
            futexWakeSize = value("route.sigreturn_stack.futex_wake_size")
                ?.toULong()?.toUIntChecked(),
            kaslrAlign = value("route.sigreturn_stack.kaslr_align")?.toULong(),
            configfsReadOff = value("route.sigreturn_stack.configfs_read_off")?.toULong(),
            configfsWriteOff = value("route.sigreturn_stack.configfs_write_off")?.toULong(),
            ashmemIoctlOff = value("route.sigreturn_stack.ashmem_ioctl_off")?.toULong(),
            ashmemCompatIoctlOff = value("route.sigreturn_stack.ashmem_compat_ioctl_off")
                ?.toULong(),
            ashmemMmapOff = value("route.sigreturn_stack.ashmem_mmap_off")?.toULong(),
            ashmemOpenOff = value("route.sigreturn_stack.ashmem_open_off")?.toULong(),
            ashmemReleaseOff = value("route.sigreturn_stack.ashmem_release_off")?.toULong(),
            noopLlseekOff = value("route.sigreturn_stack.noop_llseek_off")?.toULong(),
            genericSpliceReadOff = value("route.sigreturn_stack.generic_splice_read_off")
                ?.toULong(),
        )
    }
}

private fun ULong.toUIntChecked(): UInt {
    require(this <= UInt.MAX_VALUE.toULong()) { "sigreturn route value exceeds UInt range" }
    return toUInt()
}

private fun Long.toIntChecked(): Int {
    require(this in Int.MIN_VALUE.toLong()..Int.MAX_VALUE.toLong()) {
        "sigreturn route value exceeds Int range"
    }
    return toInt()
}
