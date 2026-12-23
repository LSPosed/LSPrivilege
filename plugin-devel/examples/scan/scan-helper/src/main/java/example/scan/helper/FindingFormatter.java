package example.scan.helper;

import java.io.IOException;
import java.io.InputStream;
import java.util.Properties;

/** Private implementation utility embedded in the owner's AAR, not an independently installed plugin. */
public final class FindingFormatter {
    private static native int nativeMarker();

    static {
        System.loadLibrary("scanmarker");
        if (nativeMarker() != 7) throw new IllegalStateException("Unexpected JNI marker");
    }

    public static String format(String rule, String message) {
        Properties format = new Properties();
        try (InputStream input = FindingFormatter.class.getResourceAsStream("format.properties")) {
            if (input == null) throw new IllegalStateException("Missing finding format resource");
            format.load(input);
        } catch (IOException failure) {
            throw new IllegalStateException("Cannot read finding format", failure);
        }
        return String.format(format.getProperty("finding"), rule, message);
    }
}
