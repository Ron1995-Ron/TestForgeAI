package com.testforge.backend.tools;

import java.util.regex.Pattern;

/**
 * Feature names for generated classes (contracts/backend-api.yaml: ChatRequest.featureName, C-14). The name is
 * converted to PascalCase by splitting on anything that is not a letter or digit, and the result must then
 * be a valid class-name stem.
 */
public final class FeatureName {

    private static final Pattern PASCAL = Pattern.compile("[A-Z][A-Za-z0-9]*");

    private FeatureName() {
    }

    /** Returns the PascalCase form, or an empty string when nothing usable remains. */
    public static String toPascalCase(String raw) {
        if (raw == null) {
            return "";
        }
        StringBuilder out = new StringBuilder();
        for (String word : raw.split("[^A-Za-z0-9]+")) {
            if (!word.isEmpty()) {
                out.append(Character.toUpperCase(word.charAt(0))).append(word.substring(1));
            }
        }
        String result = out.toString();
        return PASCAL.matcher(result).matches() ? result : "";
    }

    public static boolean isPascalCase(String name) {
        return name != null && PASCAL.matcher(name).matches();
    }
}
