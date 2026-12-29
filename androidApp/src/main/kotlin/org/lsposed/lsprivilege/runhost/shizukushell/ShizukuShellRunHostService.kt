package org.lsposed.lsprivilege.runhost.shizukushell

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.annotation.Keep
import org.lsposed.lsprivilege.core.runhost.RunHostCode
import org.lsposed.lsprivilege.data.runhost.RunHostSession
import org.lsposed.lsprivilege.data.runhost.wire.RunHostBinderEndpoint
import org.lsposed.lsprivilege.run.IRunHost
import org.lsposed.lsprivilege.runhost.appuid.committedInputBusiness
import org.lsposed.lsprivilege.data.runhost.wire.closeDecodedExecutionInputs
import org.lsposed.lsprivilege.run.IRunHostKrpcEndpoint
import org.lsposed.lsprivilege.run.RunExecutionPreparation
import java.util.concurrent.atomic.AtomicBoolean

/** Shizuku shell-UID execution-domain framework entry for the shared one-shot RunHost implementation. */
class ShizukuShellRunHostService() : IRunHost.Stub() {
    @Volatile
    private var context: Context? = null
    private val exitCommitted = AtomicBoolean(false)

    private val session = RunHostSession.forShizukuShell({ context }, ::commitExit)
    private val endpoint = RunHostBinderEndpoint(session)

    @Keep
    constructor(context: Context) : this() {
        this.context = context
    }

    override fun openKrpcEndpoint(
        runId: String,
        generation: Long,
        appEndpoint: IRunHostKrpcEndpoint,
    ): IRunHostKrpcEndpoint? =
        if (exitCommitted.get()) null else endpoint.openKrpcEndpoint(runId, generation, appEndpoint)

    override fun prepareExecution(preparation: RunExecutionPreparation): Int =
        committedInputBusiness(exitCommitted.get(), preparation::closeDecodedExecutionInputs) {
            endpoint.prepareExecution(preparation)
        }

    override fun requestClose(runId: String, generation: Long): Int =
        businessCode { endpoint.requestClose(runId, generation) }

    override fun destroy() = commitExit()

    private fun commitExit() {
        if (!exitCommitted.compareAndSet(false, true)) return
        session.closeOwnedResources {
            val exit = Runnable { System.exit(0) }
            val looper = Looper.getMainLooper()
            if (looper != null) Handler(looper).post(exit) else Thread(exit, "lsprivilege-runhost-exit").start()
        }
    }

    private fun businessCode(call: () -> Int): Int =
        if (exitCommitted.get()) RunHostCode.HOST_DIED.wireValue else call()

}
