package org.lsposed.lsprivilege.data

/**
 * Boot-scoped root/run lock written after a successful exploit run. A reboot
 * produces a new boot_id and automatically clears the lock. Kept separate from
 * [DirtyBootRecord] because this records a clean success (root active or a
 * successful 4.19 run) where retrying before reboot is unsafe.
 */
data class RootLockRecord(
    val bootId: String,
    val release: String,
    val rooted: Boolean,
    val detail: String,
    val reason: String,
    val recordedAt: Long,
)

object RootLockStateCodec {
    const val FileName = ".lsprivilege_root_lock.json"

    fun encode(record: RootLockRecord): String {
        fun esc(text: String): String = text
            .replace("\\", "\\\\")
            .replace("\"", "\\\"")
            .replace("\n", " ")
            .replace("\r", " ")
        return buildString {
            append("{\n")
            append("  \"schema_version\": 1,\n")
            append("  \"boot_id\": \"").append(esc(record.bootId)).append("\",\n")
            append("  \"release\": \"").append(esc(record.release)).append("\",\n")
            append("  \"rooted\": ").append(record.rooted).append(",\n")
            append("  \"detail\": \"").append(esc(record.detail)).append("\",\n")
            append("  \"reason\": \"").append(esc(record.reason)).append("\",\n")
            append("  \"recorded_at\": ").append(record.recordedAt).append('\n')
            append("}\n")
        }
    }

    fun decode(text: String): RootLockRecord? {
        val root = runCatching { HoconSupport.parseValue(text) }.getOrNull().asValueMap() ?: return null
        val bootId = (root["boot_id"] as? String)?.takeIf { it.isNotBlank() } ?: return null
        return RootLockRecord(
            bootId = bootId,
            release = (root["release"] as? String).orEmpty(),
            rooted = root["rooted"] as? Boolean ?: false,
            detail = (root["detail"] as? String).orEmpty(),
            reason = (root["reason"] as? String).orEmpty(),
            recordedAt = (root["recorded_at"] as? Number)?.toLong() ?: 0L,
        )
    }

    fun activeForBoot(text: String?, currentBootId: String?): RootLockRecord? {
        if (text.isNullOrBlank() || currentBootId.isNullOrBlank()) return null
        val record = decode(text) ?: return null
        return record.takeIf { it.bootId == currentBootId }
    }
}
