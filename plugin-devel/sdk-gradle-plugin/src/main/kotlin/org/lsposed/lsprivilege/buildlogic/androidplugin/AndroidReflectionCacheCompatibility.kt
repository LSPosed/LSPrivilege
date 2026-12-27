package org.lsposed.lsprivilege.buildlogic.androidplugin

import org.gradle.api.Project
import org.gradle.api.artifacts.Configuration
import org.gradle.api.artifacts.transform.InputArtifact
import org.gradle.api.artifacts.transform.CacheableTransform
import org.gradle.api.artifacts.transform.TransformAction
import org.gradle.api.artifacts.transform.TransformOutputs
import org.gradle.api.artifacts.transform.TransformParameters
import org.gradle.api.attributes.Attribute
import org.gradle.api.file.FileSystemLocation
import org.gradle.api.provider.Provider
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.objectweb.asm.ClassReader
import org.objectweb.asm.ClassWriter
import org.objectweb.asm.Opcodes
import org.objectweb.asm.Type
import org.objectweb.asm.commons.GeneratorAdapter
import org.objectweb.asm.commons.Method
import org.objectweb.asm.tree.ClassNode
import org.objectweb.asm.tree.MethodNode
import java.security.MessageDigest
import java.util.jar.JarFile
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Repairs the pre-ClassValue Android fallback without changing the compiler's reflection runtime. */
object AndroidReflectionCacheCompatibility {
    private val policy = Attribute.of("org.lsposed.lsprivilege.reflection-cache", String::class.java)

    fun register(project: Project) {
        // This is an artifact property, not a component variant requirement: graph selection precedes transforms.
        project.dependencies.artifactTypes.maybeCreate("jar").attributes.attribute(policy, "upstream")
        project.dependencies.registerTransform(ReflectionCacheTransform::class.java) {
            from.attribute(policy, "upstream")
                .attribute(Attribute.of("artifactType", String::class.java), "jar")
            to.attribute(policy, "weak")
                .attribute(Attribute.of("artifactType", String::class.java), "jar")
        }
    }

    fun useFor(configuration: Configuration) {
        configuration.attributes.attribute(policy, "weak")
    }
}

@CacheableTransform
abstract class ReflectionCacheTransform : TransformAction<TransformParameters.None> {
    @get:InputArtifact
    @get:PathSensitive(PathSensitivity.NAME_ONLY)
    abstract val inputArtifact: Provider<FileSystemLocation>

    override fun transform(outputs: TransformOutputs) {
        val input = inputArtifact.get().asFile
        if (!input.name.startsWith("kotlin-reflect-")) {
            outputs.file(input)
            return
        }
        JarFile(input).use { jar ->
            check(jar.manifest.mainAttributes.getValue("Implementation-Version") == "2.5.0") {
                "Review Android reflection cache compatibility for ${input.name} before upgrading kotlin-reflect"
            }
            val target = "kotlin/reflect/jvm/internal/ConcurrentHashMapCache.class"
            val entry = checkNotNull(jar.getJarEntry(target)) { "Missing reflection fallback: $target" }
            val original = jar.getInputStream(entry).use { it.readBytes() }
            val digest = MessageDigest.getInstance("SHA-256").digest(original).joinToString("") { "%02x".format(it) }
            check(digest == "f8f72ad9be66a2a8fb6be2d126a7dcf9c993aa1a8da4471dfba48139859d61a1") {
                "kotlin-reflect fallback changed; review compatibility instead of applying an unknown patch"
            }
            val replacement = weakCache(original)
            ZipOutputStream(outputs.file("${input.nameWithoutExtension}-android-weak-cache.jar").outputStream()).use { output ->
                jar.entries().asSequence().forEach { source ->
                    output.putNextEntry(ZipEntry(source.name).apply { time = 0 })
                    if (!source.isDirectory) {
                        if (source.name == target) output.write(replacement)
                        else jar.getInputStream(source).use { it.copyTo(output) }
                    }
                    output.closeEntry()
                }
            }
        }
    }

    private fun weakCache(bytes: ByteArray): ByteArray {
        val node = ClassNode()
        ClassReader(bytes).accept(node, 0)
        val owner = Type.getObjectType(node.name)
        val parent = Type.getObjectType("kotlin/reflect/jvm/internal/CacheByClass")
        val map = Type.getType(java.util.WeakHashMap::class.java)
        val weak = Type.getType(java.lang.ref.WeakReference::class.java)
        val any = Type.getType(Any::class.java)
        val clazz = Type.getType(Class::class.java)
        val compute = Type.getObjectType("kotlin/jvm/functions/Function1")
        check(node.superName == parent.internalName && node.methods.map { it.name + it.desc }.toSet() == setOf(
            "<init>(Lkotlin/jvm/functions/Function1;)V", "get(Ljava/lang/Class;)Ljava/lang/Object;", "clear()V",
        )) { "Unexpected kotlin-reflect fallback ABI" }
        node.fields.single { it.name == "cache" }.apply { desc = map.descriptor; signature = null }
        node.methods.clear()
        fun method(access: Int, name: String, result: Type, vararg args: Type, body: GeneratorAdapter.() -> Unit) {
            val method = Method(name, result, args)
            val target = MethodNode(access, name, method.descriptor, null, null)
            node.methods.add(target)
            GeneratorAdapter(access, method, target).apply { visitCode(); body(); endMethod() }
        }
        method(Opcodes.ACC_PUBLIC, "<init>", Type.VOID_TYPE, compute) {
            loadThis(); invokeConstructor(parent, Method("<init>", "()V"))
            loadThis(); loadArg(0); putField(owner, "compute", compute)
            loadThis(); newInstance(map); dup(); invokeConstructor(map, Method("<init>", "()V")); putField(owner, "cache", map)
            returnValue()
        }
        val cached = Method("cached", any, arrayOf(clazz))
        val publish = Method("publish", any, arrayOf(clazz, any))
        // No reflection computation happens under this monitor: caches can recursively call each other.
        method(Opcodes.ACC_PRIVATE or Opcodes.ACC_SYNCHRONIZED, cached.name, any, clazz) {
            loadThis(); getField(owner, "cache", map); loadArg(0)
            invokeVirtual(map, Method("get", "(Ljava/lang/Object;)Ljava/lang/Object;")); checkCast(weak)
            val found = newLabel(); dup(); ifNonNull(found)
            pop(); visitInsn(Opcodes.ACONST_NULL); returnValue()
            mark(found); invokeVirtual(weak, Method("get", "()Ljava/lang/Object;")); returnValue()
        }
        method(Opcodes.ACC_PRIVATE or Opcodes.ACC_SYNCHRONIZED, publish.name, any, clazz, any) {
            loadThis(); loadArg(0); invokeVirtual(owner, cached)
            val absent = newLabel(); dup(); ifNull(absent); returnValue()
            mark(absent); pop()
            loadThis(); getField(owner, "cache", map); loadArg(0)
            newInstance(weak); dup(); loadArg(1); invokeConstructor(weak, Method("<init>", "(Ljava/lang/Object;)V"))
            invokeVirtual(map, Method("put", "(Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;")); pop()
            loadArg(1); returnValue()
        }
        method(Opcodes.ACC_PUBLIC, "get", any, clazz) {
            loadThis(); loadArg(0); invokeVirtual(owner, cached)
            val absent = newLabel(); dup(); ifNull(absent); returnValue()
            mark(absent); pop()
            loadThis(); loadArg(0)
            loadThis(); getField(owner, "compute", compute); loadArg(0)
            invokeInterface(compute, Method("invoke", "(Ljava/lang/Object;)Ljava/lang/Object;"))
            invokeVirtual(owner, publish); returnValue()
        }
        method(Opcodes.ACC_PUBLIC or Opcodes.ACC_SYNCHRONIZED, "clear", Type.VOID_TYPE) {
            loadThis(); getField(owner, "cache", map); invokeVirtual(map, Method("clear", "()V")); returnValue()
        }
        return ClassWriter(ClassWriter.COMPUTE_FRAMES or ClassWriter.COMPUTE_MAXS).also(node::accept).toByteArray()
    }
}
