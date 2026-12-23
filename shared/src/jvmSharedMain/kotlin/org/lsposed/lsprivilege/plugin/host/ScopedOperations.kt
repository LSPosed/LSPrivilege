package org.lsposed.lsprivilege.plugin.host

import org.lsposed.lsprivilege.plugin.host.PackageExtensionRef as ExactExtensionRef
import org.lsposed.lsprivilege.plugin.api.GeneratedOperationContract
import org.lsposed.lsprivilege.plugin.api.GeneratedOperationRoute
import org.lsposed.lsprivilege.plugin.api.Operations
import java.util.concurrent.ConcurrentHashMap

/** Caller/domain-scoped typed proxy resolver. Generated contracts are the only proxy factories. */
internal class ScopedOperations(
    val caller: ExactExtensionRef,
    val activationDomain: OperationActivationDomain,
    contracts: Collection<GeneratedOperationContract<*>>,
    private val route: GeneratedOperationRoute,
    private val requireOpen: () -> Unit,
) : Operations {
    private val contractsByType = contracts.associateBy { it.contractClass }.also { indexed ->
        require(indexed.size == contracts.size) { "generated Operation contract class is registered more than once" }
    }
    private val proxies = ConcurrentHashMap<Class<*>, Any>()

    @Suppress("UNCHECKED_CAST")
    override fun <T : Any> resolve(contract: Class<T>): T {
        requireOpen()
        return proxies.computeIfAbsent(contract) {
            val generated = requireNotNull(contractsByType[contract]) {
                "no generated Operation contract is available for ${contract.name}"
            }
            require(generated.contractId.isNotBlank() && generated.shape.isNotBlank()) {
                "generated Operation contract metadata is incomplete for ${contract.name}"
            }
            generated.createProxy(object : GeneratedOperationRoute {
                override suspend fun invoke(
                    ref: org.lsposed.lsprivilege.plugin.api.OperationRef<*, *>,
                    arguments: List<Any?>,
                ): Any? {
                    requireOpen()
                    return route.invoke(ref, arguments)
                }

                override fun invokeBlocking(
                    ref: org.lsposed.lsprivilege.plugin.api.OperationRef<*, *>,
                    arguments: List<Any?>,
                ): Any? {
                    requireOpen()
                    return route.invokeBlocking(ref, arguments)
                }
            }).also { proxy ->
                require(contract.isInstance(proxy)) {
                    "generated Operation proxy does not implement ${contract.name}"
                }
            }
        } as T
    }
}

/** Host-owned identity for one attack-root activation in an isolation domain. */
internal data class OperationActivationDomain(
    val attackRoot: ExactExtensionRef,
    val hostDomainId: String,
) {
    init {
        require(hostDomainId.isNotBlank()) { "Host operation domain id must not be blank" }
    }
}
