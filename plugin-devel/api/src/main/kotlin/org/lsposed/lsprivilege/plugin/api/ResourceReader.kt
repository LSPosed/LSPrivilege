package org.lsposed.lsprivilege.plugin.api

@ExtensionPoint(id = "lsprivilege.resource-reader", cardinality = ExtensionCardinality.MULTIPLE)
interface ResourceReader<K, T : Any> {
    suspend fun read(key: K): T?
}
