package org.lsposed.lsprivilege.plugin.host

import org.lsposed.lsprivilege.plugin.api.ResourceCodec
import org.lsposed.lsprivilege.plugin.api.ResourceType
import java.nio.file.Files
import org.lsposed.lsprivilege.plugin.api.ResourceRef
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertContentEquals
import kotlin.test.assertFailsWith

class FileResourceLibraryTest {
    @Test
    fun committedTypedResourceSurvivesLibraryReopenAndChecksExactRevision() {
        runBlocking {
        data class Document(val value: String)
        val codec = object : ResourceCodec<Document> {
            override fun encode(value: Document) = value.value.encodeToByteArray()
            override fun decode(bytes: ByteArray) = Document(bytes.decodeToString())
        }
        val type = ResourceType.of("test.document", codec)
        val root = Files.createTempDirectory("resource-library-")
        try {
            val saved = FileResourceLibrary(root).commit(type, Document("stable"))
            assertEquals(1L, saved.ref.revision)
            assertEquals(Document("stable"), FileResourceLibrary(root).read(type, saved.ref, saved.revision))
            assertContentEquals("stable".encodeToByteArray(), FileResourceLibrary(root).freeze(saved.ref).bytes)
            assertFailsWith<IllegalArgumentException> {
                runBlocking { FileResourceLibrary(root).read(type, saved.ref, saved.revision + 1) }
            }
        } finally {
            Files.walk(root).sorted(Comparator.reverseOrder()).forEach(Files::deleteIfExists)
        }
        }
    }

    @Test
    fun readAndFreezeRejectPathTraversalIds() {
        runBlocking {
            val type = ResourceType.of("test.document", object : ResourceCodec<String> {
                override fun encode(value: String) = value.encodeToByteArray()
                override fun decode(bytes: ByteArray) = bytes.decodeToString()
            })
            val root = Files.createTempDirectory("resource-library-traversal-")
            try {
                val library = FileResourceLibrary(root)
                val escaped = ResourceRef<String>("../outside", 1L, type.id)
                assertFailsWith<IllegalArgumentException> { runBlocking { library.read(type, escaped, 1L) } }
                assertFailsWith<IllegalArgumentException> { runBlocking { library.freeze(escaped) } }
            } finally {
                Files.walk(root).sorted(Comparator.reverseOrder()).forEach(Files::deleteIfExists)
            }
        }
    }

    @Test
    fun readAndFreezeRejectSymlinkedResourceFiles() {
        runBlocking {
            val type = ResourceType.of("test.document", object : ResourceCodec<String> {
                override fun encode(value: String) = value.encodeToByteArray()
                override fun decode(bytes: ByteArray) = bytes.decodeToString()
            })
            val root = Files.createTempDirectory("resource-library-symlink-")
            val outside = Files.createTempFile("resource-library-outside-", ".resource")
            try {
                val directory = root.resolve(type.id.toByteArray(Charsets.UTF_8).joinToString("") { "%02x".format(it) })
                Files.createDirectories(directory)
                val id = "123e4567-e89b-42d3-a456-426614174000"
                val resource = directory.resolve("$id-1.resource")
                Files.createSymbolicLink(resource, outside)
                val ref = ResourceRef<String>(id, 1L, type.id)
                val library = FileResourceLibrary(root)
                assertFailsWith<IllegalArgumentException> { runBlocking { library.read(type, ref, 1L) } }
                assertFailsWith<IllegalArgumentException> { runBlocking { library.freeze(ref) } }
            } finally {
                Files.walk(root).sorted(Comparator.reverseOrder()).forEach(Files::deleteIfExists)
                Files.deleteIfExists(outside)
            }
        }
    }
}
