package org.lsposed.lsprivilege.firstparty.diagnose

import android.os.Process
import kotlinx.coroutines.delay
import org.lsposed.lsprivilege.plugin.api.Container
import org.lsposed.lsprivilege.plugin.api.ExecutionDomain
import org.lsposed.lsprivilege.plugin.api.Operation

@Operation(id = "diagnose.container", domains = [ExecutionDomain.APP_UID])
class DiagnoseContainer {
    class Node(val text: String, var next: Node? = null)
    data class Reply(val pid: Int, val first: Node, val alias: Node, val optional: String?)

    class Failure(val pid: Int) : IllegalArgumentException("diagnose-remote-failure")

    suspend fun verifyFailure(container: Container): List<Int> {
        val caller = Process.myPid()
        try {
            container.execute { throw Failure(Process.myPid()) }
        } catch (failure: Failure) {
            check(failure.message == "diagnose-remote-failure")
            check(failure.pid != caller)
            check(failure.stackTrace.any { it.className.contains("DiagnoseContainer") })
            return listOf(caller, failure.pid)
        }
    }

    suspend fun verify(container: Container): List<Int> {
        val node = Node("captured")
        node.next = node
        val callerPid = Process.myPid()
        val function: suspend () -> Reply = {
            delay(1)
            check(node.next === node)
            Reply(Process.myPid(), node, node, null)
        }
        val result = container.execute(function)
        check(result.pid != callerPid)
        check(result.first === result.alias && result.first.next === result.first)
        check(result.first !== node && result.first.text == "captured" && result.optional == null)
        return listOf(callerPid, result.pid)
    }
}
