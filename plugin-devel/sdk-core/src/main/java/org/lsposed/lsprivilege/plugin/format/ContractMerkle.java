package org.lsposed.lsprivilege.plugin.format;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** The SDK and Host compile this same pure format source; it has no build-tool dependency. */
public final class ContractMerkle {
    private ContractMerkle() {}

    public static final class Leaf {
        private final String key;
        private final Object contract;
        public Leaf(String key, Object contract) { this.key = key; this.contract = contract; }
        public String key() { return key; }
        public Object contract() { return contract; }
    }

    private static final Comparator<String> UTF8 = (left, right) ->
        java.util.Arrays.compareUnsigned(left.getBytes(StandardCharsets.UTF_8), right.getBytes(StandardCharsets.UTF_8));

    public static String root(List<Leaf> input) {
        var leaves = new ArrayList<>(input);
        leaves.sort(Comparator.comparing(Leaf::key, UTF8));
        var keys = new HashSet<String>();
        var hashes = new ArrayList<byte[]>();
        for (var leaf : leaves) {
            if (!keys.add(leaf.key())) throw new IllegalArgumentException("Repeated canonical contract key: " + leaf.key());
            var bytes = canonical(leaf.contract()).getBytes(StandardCharsets.UTF_8);
            hashes.add(hash((byte) 0, bytes, null));
        }
        var result = new StringBuilder();
        for (byte value : tree(hashes, 0, hashes.size())) result.append(String.format(java.util.Locale.ROOT, "%02x", value & 255));
        return result.toString();
    }

    private static byte[] tree(List<byte[]> hashes, int start, int count) {
        if (count == 0) return digest().digest();
        if (count == 1) return hashes.get(start);
        int split = Integer.highestOneBit(count - 1);
        return hash((byte) 1, tree(hashes, start, split), tree(hashes, start + split, count - split));
    }

    private static byte[] hash(byte tag, byte[] left, byte[] right) {
        var digest = digest();
        digest.update(tag);
        digest.update(left);
        if (right != null) digest.update(right);
        return digest.digest();
    }

    private static MessageDigest digest() {
        try { return MessageDigest.getInstance("SHA-256"); }
        catch (NoSuchAlgorithmException error) { throw new IllegalStateException(error); }
    }

    public static String canonical(Object value) {
        if (value == null) return "null";
        if (value instanceof String text) return quoted(text);
        if (value instanceof Boolean || value instanceof Byte || value instanceof Short ||
            value instanceof Integer || value instanceof Long || value instanceof java.math.BigInteger) return value.toString();
        if (value instanceof java.math.BigDecimal decimal) return decimal.stripTrailingZeros().toPlainString();
        if (value instanceof Float number) {
            if (!Float.isFinite(number)) throw new IllegalArgumentException("Non-finite contract number");
            return canonical(new java.math.BigDecimal(number.toString()));
        }
        if (value instanceof Double number) {
            if (!Double.isFinite(number)) throw new IllegalArgumentException("Non-finite contract number");
            return canonical(new java.math.BigDecimal(number.toString()));
        }
        if (value instanceof List<?> list) {
            var result = new StringBuilder("[");
            for (var member : list) { if (result.length() > 1) result.append(','); result.append(canonical(member)); }
            return result.append(']').toString();
        }
        if (value instanceof Map<?, ?> map) {
            var sorted = new TreeMap<String, Object>(UTF8);
            for (var item : map.entrySet()) {
                if (!(item.getKey() instanceof String)) throw new IllegalArgumentException("Contract object keys must be strings");
                sorted.put((String) item.getKey(), item.getValue());
            }
            var result = new StringBuilder("{");
            for (var item : sorted.entrySet()) {
                if (result.length() > 1) result.append(',');
                result.append(quoted(item.getKey())).append(':').append(canonical(item.getValue()));
            }
            return result.append('}').toString();
        }
        throw new IllegalArgumentException("Unsupported canonical contract value: " + value.getClass().getName());
    }

    private static String quoted(String value) {
        var result = new StringBuilder("\"");
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c == '\\' || c == '"') result.append('\\').append(c);
            else if (c < 0x20) result.append(String.format(java.util.Locale.ROOT, "\\u%04x", (int) c));
            else {
                if (Character.isHighSurrogate(c)) {
                    if (i + 1 >= value.length() || !Character.isLowSurrogate(value.charAt(i + 1))) throw new IllegalArgumentException("Unpaired contract surrogate");
                    result.append(c).append(value.charAt(++i));
                } else {
                    if (Character.isLowSurrogate(c)) throw new IllegalArgumentException("Unpaired contract surrogate");
                    result.append(c);
                }
            }
        }
        return result.append('"').toString();
    }
}
