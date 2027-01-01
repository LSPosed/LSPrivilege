package org.lsposed.lsprivilege.plugin.api

/** Marks a contract class/interface or one function as an Operation contract. */
@MustBeDocumented
@Retention(AnnotationRetention.BINARY)
@Target(AnnotationTarget.CLASS, AnnotationTarget.FUNCTION)
annotation class Operation(
    val id: String = "",
    val displayNameKey: String = "",
    val domains: Array<ExecutionDomain> = [],
)

enum class ExtensionCardinality { SINGLE, MULTIPLE }

/** Declares a named extension contract; implementations use the same ordinary interface. */
@MustBeDocumented
@Retention(AnnotationRetention.BINARY)
@Target(AnnotationTarget.CLASS)
annotation class ExtensionPoint(
    val id: String,
    val cardinality: ExtensionCardinality = ExtensionCardinality.SINGLE,
)

/** Declares a contribution; point and id can be inferred when its contract is unambiguous. */
@MustBeDocumented
@Retention(AnnotationRetention.BINARY)
@Target(AnnotationTarget.CLASS, AnnotationTarget.FUNCTION)
annotation class Contribution(
    val point: String = "",
    val id: String = "",
    /** Static text available before the contribution is constructed. */
    val name: String = "",
    val description: String = "",
)

@MustBeDocumented
@Retention(AnnotationRetention.BINARY)
@Target(AnnotationTarget.PROPERTY, AnnotationTarget.VALUE_PARAMETER)
annotation class RunDocument(
    val fromRef: String,
)
