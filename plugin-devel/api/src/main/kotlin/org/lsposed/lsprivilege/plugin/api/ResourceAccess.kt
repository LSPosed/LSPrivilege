package org.lsposed.lsprivilege.plugin.api

import kotlin.reflect.typeOf

suspend inline fun <reified T : Any> ResourceLibrary.read(
    key: Any? = Unit,
    source: ResourceSourceRef? = null,
): ResourceReadResult<T> = read(typeOf<T>(), key, source)

suspend inline fun <reified T : Any> ResourceLibrary.read(ref: ResourceRef<*>): ResourceReadResult<T> =
    read(typeOf<T>(), ref)

suspend inline fun <reified T : Any> ResourceLibrary.snapshot(
    key: Any? = Unit,
    source: ResourceSourceRef? = null,
): ResourceReadResult<ResourceSnapshot<T>> = snapshot(typeOf<T>(), key, source)

suspend inline fun <reified T : Any> ResourceLibrary.snapshot(ref: ResourceRef<*>): ResourceReadResult<ResourceSnapshot<T>> =
    snapshot(typeOf<T>(), ref)
