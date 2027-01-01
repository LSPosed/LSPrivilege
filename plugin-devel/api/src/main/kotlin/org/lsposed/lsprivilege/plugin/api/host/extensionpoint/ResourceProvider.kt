package org.lsposed.lsprivilege.plugin.api.host.extensionpoint

interface ResourceProvider<T : Any> {
    suspend fun prepare(scope: ResourceProviderScope<T>)
}
