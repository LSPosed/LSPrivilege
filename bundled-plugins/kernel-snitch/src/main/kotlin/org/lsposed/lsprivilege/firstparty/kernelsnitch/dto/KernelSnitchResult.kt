package org.lsposed.lsprivilege.firstparty.kernelsnitch.dto

sealed interface KernelSnitchResult<out T> {
    data class Completed<T>(
        val value: T,
        val effect: KernelSnitchEffect,
    ) : KernelSnitchResult<T> {
        init {
            require(effect != KernelSnitchEffect.UNKNOWN) {
                "completed operation cannot have UNKNOWN effect"
            }
        }
    }

    data class Refused(
        val code: String,
        val message: String,
    ) : KernelSnitchResult<Nothing> {
    }

    data class Failed(
        val code: String,
        val message: String,
        val effect: KernelSnitchEffect,
    ) : KernelSnitchResult<Nothing> {
        init {
            require(effect != KernelSnitchEffect.APPLIED) {
                "failed operation cannot report APPLIED effect"
            }
        }
    }

    data class Cancelled(
        val effect: KernelSnitchEffect,
    ) : KernelSnitchResult<Nothing> {
        init {
            require(effect != KernelSnitchEffect.APPLIED) {
                "cancelled operation cannot report APPLIED effect"
            }
        }
    }

    data class Unknown(
        val code: String,
        val message: String,
        val effect: KernelSnitchEffect,
    ) : KernelSnitchResult<Nothing> {
        init {
            require(effect == KernelSnitchEffect.HELD || effect == KernelSnitchEffect.UNKNOWN) {
                "unknown operation must have HELD or UNKNOWN effect"
            }
        }
    }
}
