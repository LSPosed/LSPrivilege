package org.lsposed.lsprivilege.plugin.api.internal

import org.lsposed.lsprivilege.plugin.api.GeneratedOperationContribution
import org.lsposed.lsprivilege.plugin.api.PluginContext

/** Internal protocol between generated components and their Host construction owner. */
interface ManagedOperationContext {
    val bindingId: String
    val pluginContext: PluginContext

    /** Applies the contribution's existing release policy; the component does not infer one. */
    fun release(contribution: GeneratedOperationContribution<*>, target: Any)

    /** Records cleanup failure in the Host close collector. Implementations must not throw. */
    fun reportCleanupFailure(error: Throwable)
}

/** Internal generated component handle. The target is available only while activated. */
interface ManagedOperationInstance {
    val contribution: GeneratedOperationContribution<*>
    val target: Any
}
