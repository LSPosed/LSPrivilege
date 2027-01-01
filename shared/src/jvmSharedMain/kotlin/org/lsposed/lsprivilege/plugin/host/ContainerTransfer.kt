package org.lsposed.lsprivilege.plugin.host

import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Modifier
import kotlin.coroutines.Continuation
import kotlin.coroutines.intrinsics.suspendCoroutineUninterceptedOrReturn
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.Serializable
import org.lsposed.lsprivilege.plugin.api.RemoteExecutionException
import org.lsposed.lsprivilege.plugin.api.RunInfrastructureFailure

@Serializable
internal data class ContainerTransferTarget(
    val receiverId: Int?,
    val receiverType: ContainerGraphType,
    val ownerType: ContainerGraphType,
    val method: String,
    val descriptor: String,
)

internal fun transferSingleton(type: Class<*>): Any? = type.declaredFields.singleOrNull {
    it.name == "INSTANCE" && Modifier.isStatic(it.modifiers) && it.type === type
}?.let { it.isAccessible = true; it.get(null) }

internal fun ContainerGraphCodec.transferTarget(receiver: Any, owner: Class<*>, name: String, descriptor: String,
    references: java.util.IdentityHashMap<Any, Int>): ContainerTransferTarget {
    val id = references[receiver]
    if (id == null && transferSingleton(receiver.javaClass) !== receiver) {
        throw RunInfrastructureFailure("TransferReceiverNotCaptured: ${receiver.javaClass.name}")
    }
    return ContainerTransferTarget(id, transferType(receiver.javaClass), transferType(owner), name, descriptor)
}

internal suspend fun invokeTransfer(receiver: Any, owner: Class<*>, name: String, descriptor: String,
    arguments: Array<Any?>): Any? {
    require(owner.isInstance(receiver)) { "TransferReceiverTypeMismatch: ${owner.name}" }
    fun typeDescriptor(type: Class<*>): String = when {
        type.isArray -> type.name.replace('.', '/')
        !type.isPrimitive -> "L${type.name.replace('.', '/')};"
        type === Void.TYPE -> "V"; type === Boolean::class.javaPrimitiveType -> "Z"
        type === Byte::class.javaPrimitiveType -> "B"; type === Char::class.javaPrimitiveType -> "C"
        type === Short::class.javaPrimitiveType -> "S"; type === Int::class.javaPrimitiveType -> "I"
        type === Long::class.javaPrimitiveType -> "J"; type === Float::class.javaPrimitiveType -> "F"
        else -> "D"
    }
    val method = owner.declaredMethods.singleOrNull {
        it.name == name && it.parameterTypes.joinToString("", "(", ")", transform = ::typeDescriptor) + typeDescriptor(it.returnType) == descriptor
    } ?: throw RunInfrastructureFailure("TransferMethodMissing: ${owner.name}.$name$descriptor")
    require(!Modifier.isStatic(method.modifiers) && method.parameterTypes.lastOrNull() === Continuation::class.java &&
        method.parameterCount == arguments.size + 1) { "TransferMethodShapeMismatch: ${owner.name}.$name" }
    method.isAccessible = true
    return suspendCoroutineUninterceptedOrReturn { completion ->
        try { method.invoke(receiver, *arguments, completion) }
        catch (failure: InvocationTargetException) { throw failure.targetException }
    }
}

internal suspend fun transferOutcome(codec: ContainerGraphCodec, body: suspend () -> Any?): ContainerExecutionResult {
    val value = try { body() }
    catch (cancelled: CancellationException) {
        return ContainerExecutionResult(ContainerExecutionResult.Kind.CANCELLED, null, cancelled.message)
    } catch (failure: Throwable) {
        return ContainerExecutionResult(ContainerExecutionResult.Kind.THREW,
            runCatching { codec.encode(failure) }.getOrNull(), failure.stackTraceToString(),
            failure.stackTrace.map { ContainerStackFrame(it.className, it.methodName, it.fileName, it.lineNumber) })
    }
    return ContainerExecutionResult(ContainerExecutionResult.Kind.RETURNED, codec.encode(value))
}

internal fun transferValue(codec: ContainerGraphCodec, result: ContainerExecutionResult): Any? = when (result.kind) {
    ContainerExecutionResult.Kind.RETURNED -> try { codec.decode(requireNotNull(result.value)) }
        catch (failure: Throwable) { throw RunInfrastructureFailure("Transfer result decoding failed", failure) }
    ContainerExecutionResult.Kind.CANCELLED -> throw CancellationException(result.detail)
    ContainerExecutionResult.Kind.THREW -> throw (result.value?.let { graph ->
        runCatching { codec.decode(graph) as? Throwable }.getOrNull()
    } ?: RemoteExecutionException(result.detail ?: "Remote Transfer method failed")).also { failure ->
        failure.stackTrace = result.remoteStack.map { StackTraceElement(it.className, it.methodName, it.fileName, it.line) }.toTypedArray()
    }
}
