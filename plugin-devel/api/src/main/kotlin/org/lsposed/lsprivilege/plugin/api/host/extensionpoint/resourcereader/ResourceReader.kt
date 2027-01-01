package org.lsposed.lsprivilege.plugin.api.host.extensionpoint.resourcereader

import org.lsposed.lsprivilege.plugin.api.ExtensionPoint
import org.lsposed.lsprivilege.plugin.api.ExtensionCardinality

@ExtensionPoint(id = "lsprivilege.resource-reader", cardinality = ExtensionCardinality.MULTIPLE)
interface ResourceReader<K, T : Any> {
    suspend fun read(key: K): T?
}
