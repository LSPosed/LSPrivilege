package qualification;

import android.app.Instrumentation;
import android.os.Bundle;
import java.io.*;

/** Runs the same external-bundle probe under an application UID and target SDK. */
public final class AndroidProbe extends Instrumentation {
    private String backend;
    @Override public void onCreate(Bundle arguments) { backend = arguments.getString("backend", "knopflerfish"); super.onCreate(arguments); start(); }
    @Override public void onStart() {
        Bundle result = new Bundle();
        File root = new File(getTargetContext().getFilesDir(), "run-" + System.nanoTime());
        PrintStream previous = System.out;
        try {
            if (!root.mkdirs()) throw new IOException("cannot create run directory");
            try (PrintStream log = new PrintStream(new FileOutputStream(new File(getTargetContext().getFilesDir(), "qualification.log")))) {
                System.setOut(log);
                System.setProperty("java.io.tmpdir", getTargetContext().getCacheDir().getPath());
                for (String kind : new String[]{"runtime", "bundles"}) {
                    File folder = new File(root, kind);
                    if (!folder.mkdir()) throw new IOException("cannot create " + folder);
                    for (String name : getTargetContext().getAssets().list(kind)) {
                        File file = new File(folder, name);
                        try (InputStream source = getTargetContext().getAssets().open(kind + "/" + name);
                             OutputStream target = new FileOutputStream(file)) {
                            // Android target 34+ requires read-only DEX before writing code contents.
                            if (!file.setReadOnly()) throw new IOException("cannot make DEX read-only");
                            source.transferTo(target);
                        }
                    }
                }
                System.out.println("APP_CONTEXT targetSdk=" + getTargetContext().getApplicationInfo().targetSdkVersion
                    + " uid=" + android.os.Process.myUid());
                System.setProperty("probe.framework", backend);
                System.setProperty("probe.scr", "felix");
                try { RuntimeProbe.main(new String[]{root.getPath()}); result.putString("result", "complete"); }
                catch (Throwable failure) { failure.printStackTrace(log); result.putString("result", failure.toString()); }
                finally { System.setOut(previous); }
            }
            finish(result.getString("result").equals("complete") ? -1 : 0, result);
        } catch (Throwable failure) {
            System.setOut(previous);
            result.putString("result", failure.toString()); finish(0, result);
        }
    }
}
