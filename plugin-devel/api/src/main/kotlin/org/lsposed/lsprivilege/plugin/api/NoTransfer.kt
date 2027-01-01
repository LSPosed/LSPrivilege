package org.lsposed.lsprivilege.plugin.api

/**
 * Omits this instance field from Container and Transfer object graphs.
 *
 * The original receiver keeps its value. A restored copy does not run its constructor and leaves
 * the field at its JVM default, including null for a Kotlin non-null property. Other references to
 * the same value still transfer normally. Static fields and their initialization are not controlled.
 */
@MustBeDocumented
@Retention(AnnotationRetention.RUNTIME)
@Target(AnnotationTarget.FIELD)
annotation class NoTransfer
