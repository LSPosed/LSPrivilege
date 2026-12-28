# Shizuku resolves the shell-UID RunHost component and generated typed AIDL boundary at runtime.
-keep class org.lsposed.lsprivilege.runhost.shizukushell.ShizukuShellRunHostService { *; }
-keep interface org.lsposed.lsprivilege.run.IRunHost { *; }
-keep class org.lsposed.lsprivilege.run.IRunHost$Stub { *; }
-keep class org.lsposed.lsprivilege.run.IRunHost$Stub$Proxy { *; }

# commons-compress references optional Zstd classes; the app does not use zstd.
-dontwarn com.github.luben.zstd.**

# Log4j Core includes optional desktop management, JNDI, script-engine, and OSGi integrations.
# Android does not provide these APIs, and the Host product chain does not configure those integrations.
-dontwarn java.lang.management.**
-dontwarn javax.management.**
-dontwarn javax.naming.**
-dontwarn javax.script.**
-dontwarn org.osgi.**

# Log4j Core also ships javac/GraalVM annotation processors, not Android runtime integrations.
-dontwarn javax.annotation.processing.AbstractProcessor
-dontwarn javax.annotation.processing.SupportedAnnotationTypes
-dontwarn javax.annotation.processing.SupportedOptions
-dontwarn javax.lang.model.element.Element
-dontwarn javax.tools.Diagnostic$Kind

# StAX FactoryFinder builds service resource names from literal API names.
# Keep those names so R8's service-file adaptation still matches that lookup.
-keepnames class javax.xml.stream.XMLInputFactory
-keepnames class javax.xml.stream.XMLOutputFactory
-keepnames class javax.xml.stream.XMLEventFactory

# Kryo constructs its built-in serializers reflectively, including array serializers.
# Business classes remain eligible for shrinking and obfuscation.
-keepclassmembers,allowoptimization,allowobfuscation class com.esotericsoftware.kryo.** extends com.esotericsoftware.kryo.Serializer {
    public <init>(...);
}

# kotlinx.rpc derives the generated stub name from the service's qualified name,
# then reads its companion via Kotlin reflection.
-keep interface org.lsposed.lsprivilege.logging.rpc.RunHostLoggingRpc { *; }
-keep class org.lsposed.lsprivilege.logging.rpc.RunHostLoggingRpc$$rpcServiceStub { *; }
-keep class org.lsposed.lsprivilege.logging.rpc.RunHostLoggingRpc$$rpcServiceStub$Companion { *; }
-keep interface org.lsposed.lsprivilege.plugin.host.rpc.RunExecutionRpc { *; }
-keep class org.lsposed.lsprivilege.plugin.host.rpc.RunExecutionRpc$$rpcServiceStub { *; }
-keep class org.lsposed.lsprivilege.plugin.host.rpc.RunExecutionRpc$$rpcServiceStub$Companion { *; }

# IsolatedLog4jContext selects this implementation through a system property.
-keep class org.apache.logging.log4j.core.selector.BasicContextSelector {
    public <init>();
}
