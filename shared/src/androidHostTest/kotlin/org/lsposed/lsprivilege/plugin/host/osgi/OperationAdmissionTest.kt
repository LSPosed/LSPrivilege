package org.lsposed.lsprivilege.plugin.host.osgi

import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import kotlin.coroutines.CoroutineContext

class OperationAdmissionTest {
    @Test fun cachedEntryRejectsAfterClose() = runBlocking {
        val gate = OperationAdmission()
        val cached = { gate.blocking { 42 } }
        assertEquals(42, cached())
        gate.closeAdmission()
        assertTrue(runCatching { cached() }.exceptionOrNull() is IllegalStateException)
        gate.awaitDrained()
    }

    @Test fun suspendedChainCanNestAcrossDispatcherWhileNewRootsAreRejected() = runBlocking {
        val gate = OperationAdmission()
        val entered = CompletableDeferred<Unit>()
        val resume = CompletableDeferred<Unit>()
        val work = async(Dispatchers.Default) {
            gate.suspending {
                entered.complete(Unit)
                resume.await()
                withContext(Dispatchers.IO) { gate.blocking { gate.blocking { 42 } } }
            }
        }
        entered.await()
        gate.closeAdmission()
        val drain = async { gate.awaitDrained() }
        yield()
        assertFalse(drain.isCompleted)
        assertTrue(runCatching { gate.blocking { 0 } }.exceptionOrNull() is IllegalStateException)
        resume.complete(Unit)
        assertEquals(42, work.await())
        drain.await()
    }

    @Test fun exceptionsAndCancellationReleaseOnlyAfterSuspendedBodyCompletes() = runBlocking {
        supervisorScope {
            for (cancel in listOf(false, true)) {
                val gate = OperationAdmission()
                val entered = CompletableDeferred<Unit>()
                val resume = CompletableDeferred<Unit>()
                val expected = IllegalArgumentException("body failed")
                val work = async {
                    gate.suspending { entered.complete(Unit); resume.await(); throw expected }
                }
                entered.await(); gate.closeAdmission()
                val drain = async { gate.awaitDrained() }
                yield(); assertFalse(drain.isCompleted)
                if (cancel) work.cancel() else resume.complete(Unit)
                val failure = runCatching { work.await() }.exceptionOrNull()
                if (cancel) assertTrue(failure is CancellationException) else {
                    // Coroutine stack-trace recovery may copy the exception and retain its original as cause.
                    assertEquals(expected.javaClass, failure?.javaClass)
                    assertEquals(expected.message, failure?.message)
                    assertTrue(generateSequence(failure) { it.cause }.any { it === expected })
                }
                drain.await()
            }
        }
    }

    @Test fun cancellationDoesNotDrainUntilSuspendingFinallyHasFinished() = runBlocking {
        val gate = OperationAdmission()
        val entered = CompletableDeferred<Unit>()
        val cleanupEntered = CompletableDeferred<Unit>()
        val cleanupRelease = CompletableDeferred<Unit>()
        val work = launch {
            gate.suspending {
                try {
                    entered.complete(Unit)
                    awaitCancellation()
                } finally {
                    withContext(NonCancellable) {
                        cleanupEntered.complete(Unit)
                        cleanupRelease.await()
                    }
                }
            }
        }
        entered.await()
        gate.closeAdmission()
        val drain = async(start = CoroutineStart.UNDISPATCHED) { gate.awaitDrained() }
        work.cancel()
        cleanupEntered.await()
        assertFalse(work.isCompleted)
        assertFalse(drain.isCompleted)
        cleanupRelease.complete(Unit)
        work.join()
        drain.await()
        assertTrue(work.isCancelled)
    }

    @Test fun capturedCompletedContextCannotReopenAdmission() = runBlocking {
        val gate = OperationAdmission()
        lateinit var captured: CoroutineContext
        gate.suspending { captured = currentCoroutineContext().minusKey(Job) }
        gate.closeAdmission(); gate.awaitDrained()
        val failure = withContext(captured) { runCatching { gate.suspending { 1 } }.exceptionOrNull() }
        assertTrue(failure is IllegalStateException)
    }
}
