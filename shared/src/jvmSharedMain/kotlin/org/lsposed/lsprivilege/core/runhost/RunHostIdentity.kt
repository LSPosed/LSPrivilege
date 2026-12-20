package org.lsposed.lsprivilege.core.runhost

/** Result codes shared by the current RunHost Binder seam. */
enum class RunHostCode(val wireValue: Int) {
    OK(0),
    ALREADY_APPLIED(1),
    BAD_STATE(10),
    STALE_GENERATION(11),
    RUN_MISMATCH(12),
    BUSY(13),
    INVALID_REQUEST(14),
    LIMIT_EXCEEDED(15),
    UNKNOWN_BACKEND(16),
    NOT_READY(17),
    ARTIFACT_INVALID(18),
    IO_FAILURE(19),
    UNSAFE_TO_CANCEL(20),
    UNSAFE_TO_DESTROY(21),
    HOST_DIED(22),
    INTERNAL_CONTRACT_FAILURE(23),
    EXECUTION_DOMAIN_MISMATCH(24),
    ;

    companion object {
        fun fromWireValue(value: Int): RunHostCode =
            entries.firstOrNull { candidate -> candidate.wireValue == value }
                ?: INTERNAL_CONTRACT_FAILURE
    }
}

/** Stable identity for one physical execution and its KRPC/logging session. */
data class RunHostIdentity(
    val runId: String,
    val generation: Long,
) {
    init {
        require(RUN_ID_PATTERN.matches(runId)) { "invalid run id" }
        require(generation > 0L) { "generation must be positive" }
    }

    private companion object {
        val RUN_ID_PATTERN = Regex("[0-9a-f]{32}")
    }
}
