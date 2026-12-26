package org.lsposed.lsprivilege.plugin.api

/** Materialized selected fields; each read constructs an independent requested value. */
interface ResourceSnapshot<out T : Any> {
    val source: ResourceSourceRef
    fun read(): T
}
