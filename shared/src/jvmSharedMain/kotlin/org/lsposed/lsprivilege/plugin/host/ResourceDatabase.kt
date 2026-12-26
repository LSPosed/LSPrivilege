package org.lsposed.lsprivilege.plugin.host

import androidx.room3.Dao
import androidx.room3.Database
import androidx.room3.Entity
import androidx.room3.Insert
import androidx.room3.OnConflictStrategy
import androidx.room3.PrimaryKey
import androidx.room3.Query
import androidx.room3.RawQuery
import androidx.room3.Room
import androidx.room3.RoomDatabase
import androidx.room3.RoomRawQuery
import androidx.room3.Embedded
import androidx.room3.migration.Migration
import androidx.sqlite.SQLiteConnection
import androidx.room3.Upsert
import androidx.room3.withWriteTransaction
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import java.lang.ref.PhantomReference
import java.lang.ref.ReferenceQueue
import java.nio.file.Path
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.lsposed.lsprivilege.plugin.api.ArtifactReader
import org.lsposed.lsprivilege.plugin.api.ReadablePayload

@Entity(tableName = "resource_entries", primaryKeys = ["id", "typeId"])
internal data class ResourceEntryRow(val id: String, val typeId: String, val currentRevision: Long, val deleted: Boolean = false)

/** The logical document is committed in the same transaction as its physical-content revision. */
@Entity(tableName = "resource_documents", primaryKeys = ["id", "revision", "typeId"])
internal data class ResourceDocumentRow(
    val id: String,
    val revision: Long,
    val typeId: String,
    val schemaJson: String,
    val bodyJson: String,
)

internal data class ResourceDocumentMetadata(
    @Embedded val record: StoredResourceRecord,
    val schemaJson: String,
)

@Entity(tableName = "resource_objects")
internal data class ResourceObjectRow(
    @PrimaryKey val key: String,
    val length: Long,
    val digest: String,
    val owner: String,
    val state: String,
    val schemaJson: String? = null,
    val bodyJson: String? = null,
) {
    fun ref() = HostObjectRef(key, length, digest)
    fun preparedRef(): HostObjectRef? = if (length < 0) null else ref()
}

@Entity(tableName = "resource_retentions", primaryKeys = ["token", "objectKey"])
internal data class ResourceRetentionRow(val token: String, val objectKey: String, val process: String)

@Entity(tableName = "resource_authority")
internal data class ResourceAuthorityRow(
    @PrimaryKey val id: Int = 1,
    val ownerGroup: String,
    val ownerPlugin: String,
    val generation: Long = 0,
)

@Entity(tableName = "resource_schemas")
internal data class ResourceSchemaRow(@PrimaryKey val scopeId: String, val version: Long)

@Entity(tableName = "resource_migration_commits")
internal data class ResourceMigrationCommitRow(@PrimaryKey val key: String, val selectionIdentity: String, val generation: Long)

@Entity(tableName = "resource_migration_outputs", primaryKeys = ["commitKey", "id"])
internal data class ResourceMigrationOutputRow(
    val commitKey: String,
    val id: String,
    val mediaType: String,
    val objectKey: String,
    val length: Long,
    val digest: String,
    val contractId: String?,
)

private const val VISIBLE_REVISIONS = "SELECT r.* FROM resource_revisions r JOIN resource_entries e ON e.id = r.id AND e.typeId = r.typeId WHERE e.deleted = 0"

@Dao
internal interface ResourceDao {
    @Insert
    suspend fun document(value: ResourceDocumentRow)

    @Query("SELECT r.*, d.schemaJson FROM resource_revisions r JOIN resource_entries e ON e.id = r.id AND e.typeId = r.typeId JOIN resource_documents d ON d.id = r.id AND d.revision = r.revision AND d.typeId = r.typeId WHERE e.deleted = 0 AND r.revision = e.currentRevision AND (:id IS NULL OR r.id = :id) ORDER BY r.typeId, r.id")
    suspend fun documentCandidates(id: String?): List<ResourceDocumentMetadata>

    @Query("SELECT r.*, d.schemaJson FROM resource_revisions r JOIN resource_entries e ON e.id = r.id AND e.typeId = r.typeId JOIN resource_documents d ON d.id = r.id AND d.revision = r.revision AND d.typeId = r.typeId WHERE e.deleted = 0 AND r.id = :id AND r.revision = :revision AND r.typeId = :typeId")
    suspend fun exactDocument(id: String, revision: Long, typeId: String): ResourceDocumentMetadata?

    @RawQuery
    suspend fun projectDocument(query: RoomRawQuery): String?

    @Query("DELETE FROM resource_documents WHERE id = :id AND typeId = :typeId")
    suspend fun deleteDocuments(id: String, typeId: String)

    @Query("$VISIBLE_REVISIONS AND r.revision = e.currentRevision AND r.typeId = :typeId ORDER BY r.id")
    suspend fun currentRecords(typeId: String): List<StoredResourceRecord>

    @Query("$VISIBLE_REVISIONS AND r.revision = e.currentRevision AND r.typeId = :typeId AND r.contractId IN (:contracts) ORDER BY r.id")
    suspend fun query(typeId: String, contracts: List<String>): List<StoredResourceRecord>

    @Query("$VISIBLE_REVISIONS AND r.revision = e.currentRevision AND r.typeId = :typeId AND r.id = :id")
    suspend fun currentRecord(id: String, typeId: String): StoredResourceRecord?

    @Query("$VISIBLE_REVISIONS AND r.id = :id AND r.revision = :revision AND r.typeId = :typeId")
    suspend fun exactRecord(id: String, revision: Long, typeId: String): StoredResourceRecord?

    @Query(VISIBLE_REVISIONS)
    suspend fun visibleRevisions(): List<StoredResourceRecord>

    @Insert
    suspend fun insertRevision(record: StoredResourceRecord)

    @Upsert
    suspend fun entry(entry: ResourceEntryRow)

    @Query("UPDATE resource_entries SET deleted = 1 WHERE id = :id AND typeId = :typeId")
    suspend fun deleteEntry(id: String, typeId: String)

    @Insert
    suspend fun insertObject(value: ResourceObjectRow)

    @Query("SELECT * FROM resource_objects WHERE `key` = :key")
    suspend fun objectRow(key: String): ResourceObjectRow?

    @Query("SELECT * FROM resource_objects")
    suspend fun objects(): List<ResourceObjectRow>

    @Query("UPDATE resource_objects SET state = :state, schemaJson = CASE WHEN :state = 'READY' THEN NULL ELSE schemaJson END, bodyJson = CASE WHEN :state = 'READY' THEN NULL ELSE bodyJson END WHERE `key` = :key")
    suspend fun objectState(key: String, state: String)

    @Query("UPDATE resource_objects SET length = :length, digest = :digest, schemaJson = :schemaJson, bodyJson = :bodyJson WHERE `key` = :key AND state = 'PREPARING'")
    suspend fun completeObject(key: String, length: Long, digest: String, schemaJson: String?, bodyJson: String?): Int

    @Query("DELETE FROM resource_objects WHERE `key` = :key AND state = 'DELETING'")
    suspend fun removeDeletedObject(key: String)

    @Query("SELECT (SELECT COUNT(*) FROM resource_revisions r JOIN resource_entries e ON e.id = r.id AND e.typeId = r.typeId WHERE e.deleted = 0 AND (r.objectKey = :key OR r.source_objectKey = :key)) + (SELECT COUNT(*) FROM resource_retentions WHERE objectKey = :key) + (SELECT COUNT(*) FROM resource_migration_outputs WHERE objectKey = :key)")
    suspend fun referenceCount(key: String): Long

    @Insert
    suspend fun retain(value: ResourceRetentionRow)

    @Query("DELETE FROM resource_retentions WHERE token = :token")
    suspend fun release(token: String)

    @Query("DELETE FROM resource_retentions WHERE process != :process")
    suspend fun releasePreviousProcess(process: String)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun initialize(value: ResourceAuthorityRow)

    @Query("SELECT * FROM resource_authority WHERE id = 1")
    suspend fun authority(): ResourceAuthorityRow

    @Query("UPDATE resource_authority SET generation = :generation WHERE id = 1")
    suspend fun generation(generation: Long)

    @Query("SELECT version FROM resource_schemas WHERE scopeId = :scopeId")
    suspend fun schemaVersion(scopeId: String): Long?

    @Upsert
    suspend fun schema(value: ResourceSchemaRow)

    @Query("SELECT * FROM resource_migration_commits WHERE `key` = :key")
    suspend fun migration(key: String): ResourceMigrationCommitRow?

    @Insert
    suspend fun migration(value: ResourceMigrationCommitRow)

    @Insert
    suspend fun migrationOutputs(values: List<ResourceMigrationOutputRow>)

    @Query("SELECT * FROM resource_migration_outputs WHERE commitKey = :key ORDER BY id")
    suspend fun migrationOutputs(key: String): List<ResourceMigrationOutputRow>

    @Query("SELECT * FROM resource_migration_outputs")
    suspend fun allMigrationOutputs(): List<ResourceMigrationOutputRow>
}

@Database(
    entities = [StoredResourceRecord::class, ResourceEntryRow::class, ResourceDocumentRow::class, ResourceObjectRow::class,
        ResourceRetentionRow::class, ResourceAuthorityRow::class, ResourceSchemaRow::class,
        ResourceMigrationCommitRow::class, ResourceMigrationOutputRow::class],
    version = 3,
    exportSchema = false,
)
internal abstract class ResourceDatabase : RoomDatabase() {
    abstract fun resources(): ResourceDao

    companion object {
        fun open(path: Path): ResourceDatabase = Room.databaseBuilder<ResourceDatabase>(
            name = path.toString(),
        ).setDriver(BundledSQLiteDriver())
            .addMigrations(object : Migration(1, 2) {
                override suspend fun migrate(connection: SQLiteConnection) {
                    connection.prepare("CREATE TABLE IF NOT EXISTS resource_documents (id TEXT NOT NULL, revision INTEGER NOT NULL, typeId TEXT NOT NULL, schemaJson TEXT NOT NULL, bodyJson TEXT NOT NULL, PRIMARY KEY(id, revision, typeId))").use { it.step() }
                }
            })
            .addMigrations(object : Migration(2, 3) {
                override suspend fun migrate(connection: SQLiteConnection) {
                    connection.prepare("ALTER TABLE resource_objects ADD COLUMN schemaJson TEXT").use { it.step() }
                    connection.prepare("ALTER TABLE resource_objects ADD COLUMN bodyJson TEXT").use { it.step() }
                }
            })
            // Room configures every rollback-journal connection with FULL synchronous durability.
            .setJournalMode(JournalMode.TRUNCATE)
            .setQueryCoroutineContext(Dispatchers.IO).build()
    }
}

internal class ResourceDatabaseHandle(val database: ResourceDatabase) {
    private var owners = 1

    @Synchronized
    fun retain() {
        check(owners > 0) { "resource database is closed" }
        owners++
    }

    @Synchronized
    fun release() {
        check(owners > 0) { "resource database owner was already released" }
        if (owners == 1) database.close()
        owners--
    }
}

internal suspend fun retainResourceContent(database: ResourceDatabase, objects: HostObjectStore, ref: HostObjectRef): Pair<String, HostObjectLease> {
    val dao = database.resources()
    val row = requireNotNull(dao.objectRow(ref.key))
    require(row.preparedRef() == ref && row.state != "DELETING") { "resource content is unavailable or deleting" }
    val token = UUID.randomUUID().toString()
    val lease = objects.lease(ref)
    try {
        dao.retain(ResourceRetentionRow(token, ref.key, ResourceDatabaseLifetime.process))
    } catch (error: Throwable) {
        runCatching(lease::close).onFailure(error::addSuppressed)
        throw error
    }
    return token to lease
}

internal suspend fun collectResourceContents(database: ResourceDatabase, objects: HostObjectStore, protected: Set<HostObjectRef> = emptySet()) {
    val dao = database.resources()
    val deleting = database.withWriteTransaction {
        dao.objects().forEach { row ->
            if (row.state != "DELETING" && row.preparedRef() !in protected && dao.referenceCount(row.key) == 0L &&
                !objects.isPreparationActive(row.key)
            ) dao.objectState(row.key, "DELETING")
        }
        dao.objects().filter { it.state == "DELETING" }
    }
    deleting.forEach { row ->
        val removed = row.preparedRef()?.let(objects::removeRoomContent) ?: objects.removeRoomPreparation(row.key)
        if (removed) database.withWriteTransaction { dao.removeDeletedObject(row.key) }
    }
}

private suspend fun releaseResourceContent(database: ResourceDatabase, objects: HostObjectStore, token: String, lease: HostObjectLease) {
    database.withWriteTransaction { database.resources().release(token) }
    lease.close()
    collectResourceContents(database, objects)
}

internal class ResourceContentRetention(
    private val handle: ResourceDatabaseHandle,
    private val objects: HostObjectStore,
    token: String,
    val lease: HostObjectLease,
) : AutoCloseable {
    private var closed = false
    private val cleanup: AutoCloseable
    val payload = object : ReadablePayload {
        override fun open(): ArtifactReader = openReader()
    }

    init {
        handle.retain()
        val databaseOwner = handle
        val store = objects
        val retainedLease = lease
        val identity = token
        var contentReleased = false
        cleanup = ResourceDatabaseLifetime.attach(this) {
            if (!contentReleased) {
                runBlocking { releaseResourceContent(databaseOwner.database, store, identity, retainedLease) }
                contentReleased = true
            }
            databaseOwner.release()
        }
    }

    @Synchronized
    private fun openReader(): ArtifactReader = runBlocking {
        check(!closed) { "resource snapshot is closed" }
        val database = handle.database
        val store = objects
        var raw: Pair<String, HostObjectLease>? = null
        val retained = try {
            database.withWriteTransaction<Pair<String, HostObjectLease>> { retainResourceContent(database, store, lease.ref).also { raw = it } }
        } catch (error: Throwable) {
            raw?.let { runCatching { releaseResourceContent(database, store, it.first, it.second) }.onFailure(error::addSuppressed) }
            throw error
        }
        val input = try { retained.second.open() } catch (error: Throwable) {
            runCatching { releaseResourceContent(database, store, retained.first, retained.second) }.onFailure(error::addSuppressed)
            throw error
        }
        val databaseOwner = handle
        databaseOwner.retain()
        var inputClosed = false
        var contentReleased = false
        val closeReader = {
            if (!inputClosed) {
                input.close()
                inputClosed = true
            }
            if (!contentReleased) {
                runBlocking { releaseResourceContent(database, store, retained.first, retained.second) }
                contentReleased = true
            }
            databaseOwner.release()
        }
        object : ArtifactReader {
            private val cleanup = ResourceDatabaseLifetime.attach(this, closeReader)
            override val size = input.ref.length
            override fun read(buffer: ByteArray, offset: Int, length: Int) = input.read(buffer, offset, length)
            override fun close() = cleanup.close()
        }
    }

    @Synchronized
    override fun close() {
        if (closed) return
        cleanup.close()
        closed = true
    }
}

/** The reference holds only Host database state, never the library or any plugin object. */
internal object ResourceDatabaseLifetime {
    val process = UUID.randomUUID().toString()
    private val queue = ReferenceQueue<Any>()
    private val references = ConcurrentHashMap.newKeySet<DatabaseReference>()
    private val retry = ConcurrentHashMap.newKeySet<DatabaseReference>()
    private class DatabaseReference(owner: Any, val action: () -> Unit) : PhantomReference<Any>(owner, queue) {
        private var done = false
        private var failureReported = false
        @Synchronized
        fun clean() {
            if (done) return
            try {
                action()
                done = true
            } catch (error: Throwable) {
                if (!failureReported) {
                    failureReported = true
                    runCatching {
                        org.lsposed.lsprivilege.logging.runtime.Log4jRuntime
                            .getLogger("lsprivilege.resource.cleanup")
                            .warn("Resource cleanup failed; retrying remaining release stages", error)
                    }
                }
                throw error
            }
        }
    }

    init {
        Thread({
            while (true) {
                (queue.remove(1_000) as? DatabaseReference)?.let(retry::add)
                retry.toList().forEach { reference ->
                    if (runCatching(reference::clean).isSuccess) {
                        retry.remove(reference)
                        references.remove(reference)
                        reference.clear()
                    }
                }
            }
        }, "ResourceDatabase-reaper").apply { isDaemon = true; start() }
    }

    fun attach(owner: Any, action: () -> Unit): AutoCloseable {
        val reference = DatabaseReference(owner, action)
        references += reference
        return AutoCloseable {
            try {
                reference.clean()
                retry.remove(reference)
                references.remove(reference)
                reference.clear()
            } catch (error: Throwable) {
                retry += reference
                throw error
            }
        }
    }
}
