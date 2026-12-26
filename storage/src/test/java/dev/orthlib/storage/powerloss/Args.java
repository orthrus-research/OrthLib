package dev.orthlib.storage.powerloss;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** {@code --name value} command-line options, and {@code --name} alone for a flag (value "true"). */
final class Args {
    private Args() {
    }

    static Map<String, String> parse(String[] args, String... known) {
        List<String> names = List.of(known);
        Map<String, String> out = new LinkedHashMap<>();
        for (int i = 0; i < args.length; i++) {
            if (!args[i].startsWith("--") || !names.contains(args[i].substring(2))) {
                throw new IllegalArgumentException("unknown option " + args[i] + "; options: --"
                        + String.join(", --", names));
            }
            String name = args[i].substring(2);
            boolean value = i + 1 < args.length && !args[i + 1].startsWith("--");
            out.put(name, value ? args[++i] : "true");
        }
        return out;
    }

    static String required(Map<String, String> a, String name) {
        String v = a.get(name);
        if (v == null) {
            throw new IllegalArgumentException("--" + name + " is required");
        }
        return v;
    }
}
