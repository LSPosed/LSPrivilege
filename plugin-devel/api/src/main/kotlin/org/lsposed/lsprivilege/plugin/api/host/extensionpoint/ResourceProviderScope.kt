package org.lsposed.lsprivilege.plugin.api.host.extensionpoint

interface ResourceProviderScope<T : Any> {
    fun publish(value: T)
}
