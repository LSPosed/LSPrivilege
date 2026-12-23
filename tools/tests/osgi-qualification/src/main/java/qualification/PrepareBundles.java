package qualification;

import java.nio.file.*;
import java.util.*;
import java.util.jar.*;
import javax.tools.ToolProvider;

public final class PrepareBundles {
    private static Path root;

    public static void main(String[] args) throws Exception {
        root = Path.of(args[0]);
        Files.createDirectories(root.resolve("bundles"));
        bundle("contract", "probe.contract", "1.0.0", Map.of(
            "probe/api/TextService.java", """
                package probe.api;
                public interface TextService {
                    String call(String text);
                    String domain();
                    int nativeValue();
                    int count();
                    boolean closed();
                    String hold(java.util.concurrent.CountDownLatch entered, java.util.concurrent.CountDownLatch release) throws Exception;
                }
                """,
            "probe/api/Client.java", "package probe.api; public interface Client { String call(String text); }"
        ), Map.of("Export-Package", "probe.api;version=1.0.0"), null);
        for (int version = 1; version <= 3; version++) {
            String source = """
                package probe.impl;
                import probe.api.TextService;
                import java.util.Map;
                import java.util.concurrent.CountDownLatch;
                public final class Provider implements TextService {
                    private String domain;
                    private int count;
                    private volatile boolean closed;
                    public void activate(Map<String,Object> properties) { domain = (String) properties.get("probe.domain"); }
                    public void deactivate() { closed = true; System.out.println("DEACTIVATE provider=VERSION domain=" + domain); }
                    public String call(String text) { count++; return "VERSION:" + domain + ":" + text; }
                    public String domain() { return domain; }
                    public int nativeValue() { return Native.value(); }
                    private static final class Native {
                        static { System.loadLibrary("probe"); }
                        static native int value();
                    }
                    public int count() { return count; }
                    public boolean closed() { return closed; }
                    public String hold(CountDownLatch entered, CountDownLatch release) throws Exception {
                        entered.countDown(); release.await(); return closed ? "CLOSED_DURING_CALL" : "OPEN_DURING_CALL";
                    }
                }
                """.replace("VERSION", "v" + version);
            String xml = """
                <scr:component xmlns:scr="http://www.osgi.org/xmlns/scr/v1.3.0" name="provider" factory="probe.provider" activate="activate" deactivate="deactivate">
                  <implementation class="probe.impl.Provider"/>
                  <service><provide interface="probe.api.TextService"/></service>
                  <property name="probe.version" value="VERSION"/>
                </scr:component>
                """.replace("VERSION", Integer.toString(version));
            bundle("provider" + version, "probe.provider", version + ".0.0",
                Map.of("probe/impl/Provider.java", source),
                Map.of("Import-Package", "probe.api;version=\"[1.0,2)\"", "Service-Component", "OSGI-INF/component.xml"), xml);
        }
        bundle("consumer", "probe.consumer", "1.0.0", Map.of("probe/consumer/Consumer.java", """
            package probe.consumer;
            import probe.api.*;
            public final class Consumer implements Client {
                private TextService text;
                public void bind(TextService value) { text = value; }
                public void unbind(TextService value) { }
                public String call(String value) { return text.call(value); }
            }
            """), Map.of("Import-Package", "probe.api;version=\"[1.0,2)\"", "Service-Component", "OSGI-INF/component.xml"), """
            <scr:component xmlns:scr="http://www.osgi.org/xmlns/scr/v1.3.0" name="consumer" factory="probe.consumer">
              <implementation class="probe.consumer.Consumer"/>
              <service><provide interface="probe.api.Client"/></service>
              <reference name="text" interface="probe.api.TextService" cardinality="1..1" policy="static" policy-option="reluctant" bind="bind" unbind="unbind"/>
            </scr:component>
            """);
        System.out.println("PREPARED external contract, three same-name provider versions, DS consumer");
    }

    private static void bundle(String fileName, String symbolic, String version, Map<String,String> sources,
                               Map<String,String> headers, String component) throws Exception {
        Path work = root.resolve("compile").resolve(fileName);
        Path classes = work.resolve("classes");
        Files.createDirectories(classes);
        List<String> options = new ArrayList<>(List.of("--release", "17", "-d", classes.toString()));
        if (!fileName.equals("contract")) options.addAll(List.of("-classpath", root.resolve("bundles/contract.jar").toString()));
        for (var entry : sources.entrySet()) {
            Path file = work.resolve(entry.getKey());
            Files.createDirectories(file.getParent());
            Files.writeString(file, entry.getValue());
            options.add(file.toString());
        }
        if (ToolProvider.getSystemJavaCompiler().run(null, null, null, options.toArray(String[]::new)) != 0)
            throw new IllegalStateException("fixture compilation failed: " + fileName);
        Manifest manifest = new Manifest();
        var attributes = manifest.getMainAttributes();
        attributes.putValue("Manifest-Version", "1.0");
        attributes.putValue("Bundle-ManifestVersion", "2");
        attributes.putValue("Bundle-SymbolicName", symbolic);
        attributes.putValue("Bundle-Version", version);
        headers.forEach(attributes::putValue);
        try (JarOutputStream out = new JarOutputStream(Files.newOutputStream(root.resolve("bundles/" + fileName + ".jar")), manifest);
             var files = Files.walk(classes)) {
            for (Path file : files.filter(Files::isRegularFile).toList()) {
                out.putNextEntry(new JarEntry(classes.relativize(file).toString().replace('\\', '/')));
                Files.copy(file, out); out.closeEntry();
            }
            for (String libraryName : new String[]{"libprobe.so", "libprobe_dependency.so"}) {
                Path nativeLibrary = root.resolve("native/" + fileName + "/" + libraryName);
                if (Files.isRegularFile(nativeLibrary)) {
                    out.putNextEntry(new JarEntry("lib/arm64-v8a/" + libraryName));
                    Files.copy(nativeLibrary, out); out.closeEntry();
                }
            }
            if (component != null) {
                out.putNextEntry(new JarEntry("OSGI-INF/component.xml"));
                out.write(component.getBytes(java.nio.charset.StandardCharsets.UTF_8)); out.closeEntry();
            }
        }
    }
}
