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
    }

    override fun apply(key: String, value: ULong): RouteConfig = when (key) {
        "waiter_shift" -> copy(waiterShift = value.toLong().toInt())
        "waiter_off" -> copy(waiterOff = value.toLong().toInt())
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
        )

        fun from(value: (String) -> Long?): SigreturnConfig = SigreturnConfig(
            waiterShift = value("route.sigreturn_stack.waiter_shift")?.toInt(),
            waiterOff = value("route.sigreturn_stack.waiter_off")?.toInt(),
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
        )
    }
}

private fun ULong.toUIntChecked(): UInt {
    require(this <= UInt.MAX_VALUE.toULong()) { "sigreturn route value exceeds UInt range" }
    return toUInt()
}
