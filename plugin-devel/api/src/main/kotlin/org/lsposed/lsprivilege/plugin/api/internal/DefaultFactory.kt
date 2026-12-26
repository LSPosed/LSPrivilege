package org.lsposed.lsprivilege.plugin.api.internal

/** Build-time marker; the SDK compiler adapter must replace every generated invocation. */
fun <T> invokeDefaultFactory(reference: Any, suppliedIndexes: String, vararg supplied: Any?): T =
    error("Default factory compiler adapter did not transform the generated call")
