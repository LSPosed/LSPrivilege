package org.lsposed.lsprivilege.data

import org.lsposed.lsprivilege.domain.model.SessionStatus

/**
 * Post-process decision. A first-time user without a Zygisk provider gets the
 * install card only; a user whose provider is already enabled gets the
 * interruptible countdown. The advanced force switch keeps the "always run,
 * restart even without detection" meaning.
 */
internal object PostProcessPolicy {
    fun needsPrompt(status: SessionStatus?): Boolean = status?.needsPostProcess ?: true

    fun shouldAutoStart(status: SessionStatus?, force: Boolean): Boolean {
        if (force) return true
        return status?.hasZygiskProvider == true
    }
}
