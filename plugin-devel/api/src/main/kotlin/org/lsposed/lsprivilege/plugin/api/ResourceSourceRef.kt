package org.lsposed.lsprivilege.plugin.api

/** Captured source identity. Holding it does not freeze the source's current data. */
interface ResourceSourceRef {
    val identity: String
    /** Only Host-managed records have physical revision metadata. */
    val record: ResourceRecord<*>? get() = null
}
