package qualification;

import java.io.*;
import java.net.*;
import java.util.*;
import java.util.jar.*;
import org.osgi.framework.*;
import org.osgi.framework.connect.*;
import org.osgi.framework.wiring.*;
import org.osgi.framework.namespace.PackageNamespace;

/** Qualification adapter: public Connect SPI and resolved package wires only; not a full OSGi loader. */
public final class DexConnector implements ModuleConnector {
    private BundleContext context;
    private File storage;
    public void initialize(File storage, Map<String,String> config) { this.storage = storage; }
    public Optional<BundleActivator> newBundleActivator() {
        return Optional.of(new BundleActivator() {
            public void start(BundleContext value) { context = value; }
            public void stop(BundleContext value) { context = null; }
        });
    }
    public Optional<ConnectModule> connect(String location) throws BundleException {
        if (!location.startsWith("file:")) return Optional.empty();
        try {
            Content content = new Content(location, new File(URI.create(location)));
            return Optional.of(() -> content);
        } catch (Exception error) { throw new BundleException("connect " + location, error); }
    }
    private final class Content implements ConnectContent {
        private final String location;
        private final File file;
        private JarFile jar;
        private ClassLoader loader;
        Content(String location, File file) throws IOException { this.location = location; this.file = file; open(); }
        public synchronized void open() throws IOException { if (jar == null) jar = new JarFile(file); }
        public synchronized void close() throws IOException { if (jar != null) { jar.close(); jar = null; } }
        public synchronized Optional<Map<String,String>> getHeaders() {
            try {
                Map<String,String> headers = new HashMap<>();
                jar.getManifest().getMainAttributes().forEach((key,value) -> headers.put(key.toString(), value.toString()));
                return Optional.of(headers);
            } catch (IOException error) { throw new IllegalStateException(error); }
        }
        public synchronized Iterable<String> getEntries() { return jar.stream().map(JarEntry::getName).toList(); }
        public synchronized Optional<ConnectEntry> getEntry(String name) {
            JarEntry entry = jar.getJarEntry(name);
            if (entry == null) return Optional.empty();
            return Optional.of(new ConnectEntry() {
                public String getName() { return name; }
                public long getContentLength() { return entry.getSize(); }
                public long getLastModified() { return entry.getTime(); }
                public InputStream getInputStream() throws IOException { synchronized(Content.this) { return jar.getInputStream(entry); } }
            });
        }
        public synchronized Optional<ClassLoader> getClassLoader() {
            if (loader == null) {
                Bundle owner = context.getBundle(location);
                ClassLoader parent = new ClassLoader(null) {
                    @Override protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
                        if (name.startsWith("java.")) return Class.forName(name, false, DexConnector.class.getClassLoader());
                        String pkg = name.substring(0, Math.max(0, name.lastIndexOf('.')));
                        for (BundleWire wire : owner.adapt(BundleWiring.class).getRequiredWires(PackageNamespace.PACKAGE_NAMESPACE)) {
                            if (pkg.equals(wire.getCapability().getAttributes().get(PackageNamespace.PACKAGE_NAMESPACE))) {
                                if (wire.getProvider().getBundle() == owner) throw new ClassNotFoundException(name);
                                return wire.getProviderWiring().getClassLoader().loadClass(name);
                            }
                        }
                        throw new ClassNotFoundException(name);
                    }
                };
                try {
                    File nativeDir = new File(storage, "native-" + owner.getBundleId());
                    if (!nativeDir.mkdirs() && !nativeDir.isDirectory()) throw new IOException("native directory");
                    for (String libraryName : new String[]{"libprobe.so", "libprobe_dependency.so"}) {
                        JarEntry nativeEntry = jar.getJarEntry("lib/arm64-v8a/" + libraryName);
                        if (nativeEntry == null) continue;
                        File library = new File(nativeDir, libraryName);
                        try (InputStream in = jar.getInputStream(nativeEntry); FileOutputStream out = new FileOutputStream(library)) {
                            if (!library.setReadOnly()) throw new IOException("native readonly");
                            in.transferTo(out);
                        }
                    }
                    loader = (ClassLoader) Class.forName("dalvik.system.DexClassLoader")
                        .getConstructor(String.class, String.class, String.class, ClassLoader.class)
                        .newInstance(file.getPath(), storage.getPath(), nativeDir.getPath(), parent);
                } catch (Exception error) { throw new IllegalStateException(error); }
            }
            return Optional.of(loader);
        }
    }
}
