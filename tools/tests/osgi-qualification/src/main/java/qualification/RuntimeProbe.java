package qualification;

import org.osgi.framework.*;
import org.osgi.framework.launch.Framework;
import java.io.File;
import java.lang.reflect.*;
import java.util.*;
import java.util.concurrent.*;

public final class RuntimeProbe {
    private final File root;
    private BundleContext context;
    private Class<?> factoryType;
    private Class<?> instanceType;
    private Class<?> api;
    private Bundle contract;
    private Framework framework;
    private int checks;

    private RuntimeProbe(File root) { this.root = root; }

    public static void main(String[] args) throws Exception {
        RuntimeProbe probe = new RuntimeProbe(new File(args[0]));
        if (args.length > 1 && args[1].equals("android-control")) {
            File optimized = new File(probe.root, "control-cache"); optimized.mkdirs();
            ClassLoader platform = (ClassLoader) Class.forName("dalvik.system.DexClassLoader")
                .getConstructor(String.class, String.class, String.class, ClassLoader.class)
                .newInstance(new File(probe.root, "bundles/contract.jar").getPath(), optimized.getPath(), null, RuntimeProbe.class.getClassLoader());
            probe.check(platform.loadClass("probe.api.TextService").getClassLoader() == platform, "CONTROL_PLATFORM_LOADER_ACCEPTS_EXTERNAL_DEX");
            return;
        }
        probe.run();
    }

    private void open() throws Exception {
        Map<String,String> config = new HashMap<>();
        config.put(Constants.FRAMEWORK_STORAGE, new File(root, "cache-" + System.nanoTime()).getPath());
        config.put("felix.log.level", "2");
        config.put("felix.service.urlhandlers", "false");
        boolean knopflerfish = System.getProperty("probe.framework", "felix").equals("knopflerfish");
        config.put("org.knopflerfish.framework.bundlestorage.dex.reference", "true");
        config.put("org.knopflerfish.framework.listener.n_threads", "0");
        if (knopflerfish && System.getProperty("java.vm.name").equals("Dalvik")) {
            int sdk = Class.forName("android.os.Build$VERSION").getField("SDK_INT").getInt(null);
            config.put(Constants.FRAMEWORK_SYSTEMCAPABILITIES_EXTRA,
                "osgi.ee;osgi.ee=Android;version:Version=" + sdk + ".0.0");
        }
        String factory = knopflerfish ? "org.knopflerfish.framework.FrameworkFactoryImpl" : "org.apache.felix.framework.FrameworkFactory";
        if (System.getProperty("probe.framework", "felix").equals("connect")) {
            config.put(Constants.FRAMEWORK_SYSTEMPACKAGES_EXTRA,
                "javax.xml.parsers,org.xml.sax,org.xml.sax.helpers");
            config.put(Constants.FRAMEWORK_SYSTEMCAPABILITIES_EXTRA,
                "osgi.ee;osgi.ee=Android;version:Version=" + Class.forName("android.os.Build$VERSION").getField("SDK_INT").getInt(null) + ".0.0");
            framework = ((org.osgi.framework.connect.ConnectFrameworkFactory) Class.forName(factory).getConstructor().newInstance())
                .newFramework(config, new DexConnector());
        } else {
            framework = ((org.osgi.framework.launch.FrameworkFactory) Class.forName(factory).getConstructor().newInstance()).newFramework(config);
        }
            framework.start();
            context = framework.getBundleContext();
            pass("FRAMEWORK_START");
            contract = install("bundles/contract.jar");
            contract.start();
            // Contract classes must be defined by OSGi, not present in the bootstrap loader.
            api = contract.loadClass("probe.api.TextService");
            try {
                RuntimeProbe.class.getClassLoader().loadClass("probe.api.TextService");
                throw new AssertionError("contract leaked into bootstrap classpath");
            } catch (ClassNotFoundException expected) { pass("EXTERNAL_CLASS_LOADING"); }
            Bundle component;
            if (knopflerfish && System.getProperty("probe.scr", "native").equals("felix")) {
                Bundle promise = install("runtime/promise-1.0.0.jar"); promise.start();
                component = install("runtime/org.apache.felix.scr-2.1.30.jar"); component.start();
            } else if (knopflerfish) {
                for (String file : new String[]{"cm_api-5.1.0.jar", "log_api-6.0.0.jar", "promise-1.0.0.jar", "kxml-2.3.0.kf4-001.jar"}) {
                    Bundle dependency = install("runtime/" + file); dependency.start();
                }
                component = install("runtime/component_all-6.0.7.jar"); component.start();
            } else {
                Bundle function = install("runtime/org.osgi.util.function-1.2.0.jar"); function.start();
                Bundle promise = install("runtime/org.osgi.util.promise-1.3.0.jar"); promise.start();
                component = install("runtime/org.osgi.service.component-1.5.1.jar"); component.start();
                Bundle scr = install("runtime/org.apache.felix.scr-2.3.0.jar"); scr.start();
            }
            factoryType = component.loadClass("org.osgi.service.component.ComponentFactory");
            instanceType = component.loadClass("org.osgi.service.component.ComponentInstance");
    }

    private void run() throws Exception {
        RuntimeProbe frozen = new RuntimeProbe(root);
        RuntimeProbe next = new RuntimeProbe(root);
        try {
            open();

            Bundle p1 = install("bundles/provider1.jar"); p1.start();
            Bundle p2 = install("bundles/provider2.jar"); p2.start();
            Bundle consumer = install("bundles/consumer.jar"); consumer.start();
            check(p1.getSymbolicName().equals(p2.getSymbolicName()) && !p1.getVersion().equals(p2.getVersion()), "SAME_PLUGIN_MULTIVERSION");
            Class<?> impl1 = p1.loadClass("probe.impl.Provider");
            Class<?> impl2 = p2.loadClass("probe.impl.Provider");
            check(impl1 != impl2 && impl1.getClassLoader() != impl2.getClassLoader(), "IMPLEMENTATION_CLASS_ISOLATION");
            check(impl1.getInterfaces()[0] == api && impl2.getInterfaces()[0] == api && consumer.loadClass(api.getName()) == api, "SINGLE_CONTRACT_CLASS_IDENTITY");
            Object a1 = create(p1, "probe.provider", Map.of("probe.domain", "A"));
            Object a2 = create(p2, "probe.provider", Map.of("probe.domain", "A"));
            Object b1 = create(p1, "probe.provider", Map.of("probe.domain", "B"));
            Object targetA1 = target(a1), targetA2 = target(a2), targetB1 = target(b1);
            check(targetA1 != targetB1 && "A".equals(call(targetA1, "domain")) && "B".equals(call(targetB1, "domain")), "DS_DOMAIN_INSTANCE_ISOLATION");
            Object client1 = create(consumer, "probe.consumer", Map.of("text.target", "(&(probe.domain=A)(probe.version=1))"));
            Object client2 = create(consumer, "probe.consumer", Map.of("text.target", "(&(probe.domain=A)(probe.version=2))"));
            Class<?> clientApi = contract.loadClass("probe.api.Client");
            Method clientCall = clientApi.getMethod("call", String.class);
            Object result1 = clientCall.invoke(target(client1), "hello"), result2 = clientCall.invoke(target(client2), "hello");
            System.out.println("CALLER_RESULTS first=" + result1 + " second=" + result2);
            check("v1:A:hello".equals(result1) && "v2:A:hello".equals(result2), "EXACT_CALLER_BINDINGS");
            check(((Integer) call(targetB1, "count")) == 0, "DOMAIN_STATE_NOT_SHARED");
            frozen.open();
            Bundle frozenP1 = frozen.install("bundles/provider1.jar"); frozenP1.start();
            Object frozenComponent = frozen.create(frozenP1, "probe.provider", Map.of("probe.domain", "frozen"));
            Object frozenTarget = frozen.target(frozenComponent);
            check(frozenTarget.getClass() != targetA1.getClass(), "FROZEN_RUNTIME_HAS_INDEPENDENT_CLASS_SPACE");
            Bundle p3 = install("bundles/provider3.jar"); p3.start();
            Object a3 = create(p3, "probe.provider", Map.of("probe.domain", "A", "service.ranking", 1000));
            check("v1:A:frozen".equals(clientCall.invoke(target(client1), "frozen")), "NEW_HIGH_RANK_VERSION_DOES_NOT_REBIND_EXACT_CLIENT");
            next.open();
            Bundle nextP3 = next.install("bundles/provider3.jar"); nextP3.start();
            Object nextComponent = next.create(nextP3, "probe.provider", Map.of("probe.domain", "next"));
            check("v1:frozen:old".equals(frozen.call(frozenTarget, "call", "old")) &&
                "v3:next:new".equals(next.call(next.target(nextComponent), "call", "new")), "OLD_AND_NEW_FROZEN_SELECTIONS_COEXIST");
            Object ambiguous = create(consumer, "probe.consumer", Map.of("text.target", "(probe.domain=A)"));
            check("v3:A:default".equals(clientCall.invoke(target(ambiguous), "default")), "DEFAULT_DS_SELECTS_RANK_INSTEAD_OF_REPORTING_AMBIGUITY");
            dispose(b1);
            check(Boolean.TRUE.equals(call(targetB1, "closed")) && Boolean.FALSE.equals(call(targetA1, "closed")), "DISPOSE_ONE_DOMAIN_LEAVES_OTHER_DOMAIN_OPEN");
            if (System.getProperty("probe.framework", "felix").equals("connect")) {
                check(((Integer) call(targetA1, "nativeValue")) == 1, "NATIVE_V1_MANAGEMENT_BEFORE_UNINSTALL");
            }
            CountDownLatch entered = new CountDownLatch(1), release = new CountDownLatch(1);
            FutureTask<Object> pending = new FutureTask<>(() -> api.getMethod("hold", CountDownLatch.class, CountDownLatch.class).invoke(targetA1, entered, release));
            Thread inFlight = new Thread(pending, "osgi-in-flight"); inFlight.start();
            try {
                check(entered.await(5, TimeUnit.SECONDS), "CALL_IN_FLIGHT");
                p1.stop();
                check(Boolean.TRUE.equals(call(targetA1, "closed")) && !pending.isDone(), "BUNDLE_STOP_DEACTIVATES_WITH_CALL_IN_FLIGHT");
            } finally { release.countDown(); }
            check("CLOSED_DURING_CALL".equals(pending.get(5, TimeUnit.SECONDS)), "DS_DOES_NOT_PROVIDE_CALL_DRAINING");
            check("v1:A:stale".equals(call(targetA1, "call", "stale")), "STALE_JAVA_REFERENCE_IS_NOT_REVOKED");
            p1.uninstall();
            check("v1:frozen:retained".equals(frozen.call(frozenTarget, "call", "retained")) &&
                Boolean.FALSE.equals(frozen.call(frozenTarget, "closed")), "MANAGEMENT_UNINSTALL_DOES_NOT_STOP_FROZEN_FRAMEWORK");
            if (System.getProperty("probe.framework", "felix").equals("connect")) {
                check(((Integer) call(targetA2, "nativeValue")) == 2, "NATIVE_V2");
                check(((Integer) next.call(next.target(nextComponent), "nativeValue")) == 3, "NATIVE_V3_IN_NEW_FRAMEWORK");
                check(((Integer) frozen.call(frozenTarget, "nativeValue")) == 1, "FROZEN_NATIVE_FIRST_LOAD_AFTER_MANAGEMENT_UNINSTALL");
                check(((Integer) call(targetA2, "nativeValue")) == 2, "NATIVE_SAME_SONAME_REMAINS_ISOLATED");
                try { consumer.loadClass("probe.impl.Provider"); throw new AssertionError("private implementation leaked"); }
                catch (ClassNotFoundException expected) { pass("UNIMPORTED_IMPLEMENTATION_IS_HIDDEN"); }
            }
            frozen.dispose(frozenComponent); next.dispose(nextComponent);
            dispose(client1); dispose(client2); dispose(ambiguous); dispose(a1); dispose(a2); dispose(a3);

        } catch (Throwable error) {
            System.out.println("QUALIFICATION_FAILURE after_checks=" + checks + " type=" + error.getClass().getName());
            error.printStackTrace(System.out);
            throw error;
        } finally {
            Exception cleanupFailure = null;
            for (RuntimeProbe runtime : new RuntimeProbe[]{next, frozen, this}) {
                try { runtime.close(); } catch (Exception error) {
                    if (cleanupFailure == null) cleanupFailure = error; else cleanupFailure.addSuppressed(error);
                }
            }
            if (cleanupFailure != null) throw cleanupFailure;
        }
        System.out.println("QUALIFICATION_COMPLETE checks=" + checks + " platform=" + System.getProperty("java.vm.name"));
    }
    private void close() throws Exception {
        if (framework != null) { framework.stop();
            FrameworkEvent stopped = framework.waitForStop(5000);
            if (stopped.getType() != FrameworkEvent.STOPPED) throw new IllegalStateException("framework failed to stop: " + stopped.getType()); }
    }
    private Bundle install(String relative) throws Exception {
        File file = new File(root, relative);
        if (!file.isFile()) throw new IllegalArgumentException("missing " + file);
        String location = file.toURI().toString();
        if (System.getProperty("probe.framework", "felix").equals("knopflerfish")) location = "reference:" + location;
        return context.installBundle(location);
    }
    private Object create(Bundle owner, String factoryName, Map<String,Object> properties) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        ServiceReference<?> selected = null;
        while (System.nanoTime() < deadline && selected == null) {
            var refs = context.getAllServiceReferences(factoryType.getName(), "(component.factory=" + factoryName + ")");
            if (refs != null) for (var ref : refs) if (ref.getBundle() == owner) selected = ref;
            if (selected == null) Thread.sleep(10);
        }
        if (selected == null) throw new AssertionError("factory missing: " + owner + " / " + factoryName);
        Object factory = context.getService(selected);
        try { return factoryType.getMethod("newInstance", Dictionary.class).invoke(factory, new Hashtable<>(properties)); }
        finally { context.ungetService(selected); }
    }
    private Object target(Object component) throws Exception { return instanceType.getMethod("getInstance").invoke(component); }
    private void dispose(Object component) throws Exception { instanceType.getMethod("dispose").invoke(component); }
    private Object call(Object target, String name, Object... args) throws Exception {
        return api.getMethod(name, args.length == 0 ? new Class<?>[0] : new Class<?>[]{String.class}).invoke(target, args);
    }
    private void check(boolean condition, String name) { if (!condition) throw new AssertionError(name); pass(name); }
    private void pass(String name) { checks++; System.out.println("CHECK " + name + "=OBSERVED"); }
}
