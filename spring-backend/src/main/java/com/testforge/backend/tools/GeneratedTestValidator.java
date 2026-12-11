package com.testforge.backend.tools;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Server-side checks on generated Java, run before any workspace is created (FR-024, FR-025, C-11 to C-16).
 * Each rule has a stable code. The tool result reports the first rule that fails.
 */
public final class GeneratedTestValidator {

    /** Outcome of validation. {@code rule} is empty when the set is valid. */
    public record Result(boolean valid, String rule, String message) {

        static Result ok() {
            return new Result(true, "", "");
        }

        static Result fail(String rule, String message) {
            return new Result(false, rule, message);
        }
    }

    static final int MAX_SOURCE_CHARS = 100_000;

    private static final Pattern JAVA_PACKAGE = Pattern.compile("[a-z][a-z0-9_]*(\\.[a-z][a-z0-9_]*)*");
    private static final Pattern PACKAGE_LINE =
            Pattern.compile("^[ \\t]*package[ \\t]+([\\w.]+)[ \\t]*;[ \\t\\r]*$", Pattern.MULTILINE);
    private static final Pattern IMPORT =
            Pattern.compile("^[ \\t]*import[ \\t]+(?:static[ \\t]+)?([\\w.*]+)[ \\t]*;", Pattern.MULTILINE);
    private static final Pattern FIXED_WAIT = Pattern.compile("Thread\\s*\\.\\s*sleep\\s*\\(|waitForTimeout\\s*\\(");

    private GeneratedTestValidator() {
    }

    /** True for a lower-case dotted Java package name, for example {@code com.testforge.automation}. */
    public static boolean isJavaPackage(String value) {
        return value != null && JAVA_PACKAGE.matcher(value).matches();
    }

    public static Result validate(GeneratedTestSet set) {
        if (set == null) {
            return Result.fail("REQUEST", "The generated test set is missing.");
        }
        if (!FeatureName.isPascalCase(set.featureName())) {
            return Result.fail("FEATURE_NAME", "The feature name must be PascalCase with letters and digits only.");
        }
        if (!isJavaPackage(set.javaPackage())) {
            return Result.fail("JAVA_PACKAGE", "The Java package is not a valid package name.");
        }
        if (set.framework() == null) {
            return Result.fail("FRAMEWORK", "The framework must be JUNIT5 or TESTNG.");
        }
        String page = set.pageSource() == null ? "" : set.pageSource();
        String test = set.testSource() == null ? "" : set.testSource();
        if (page.isBlank() || test.isBlank()) {
            return Result.fail("SOURCE_EMPTY", "Both the Page source and the Test source must be non-empty.");
        }
        if (page.length() > MAX_SOURCE_CHARS || test.length() > MAX_SOURCE_CHARS) {
            return Result.fail("SOURCE_SIZE", "A generated source is larger than 100000 characters.");
        }
        if (page.equals(test)) {
            return Result.fail("SEPARATE_FILES", "The Page class and the Test class must be separate files.");
        }
        Result packageCheck = checkPackageLines(page, set.javaPackage(), "Page");
        if (!packageCheck.valid()) {
            return packageCheck;
        }
        packageCheck = checkPackageLines(test, set.javaPackage(), "Test");
        if (!packageCheck.valid()) {
            return packageCheck;
        }
        String pageName = set.featureName() + "Page";
        String testName = set.featureName() + "Test";
        if (!declares(page, pageName)) {
            return Result.fail("CLASS_NAME", "The Page source must declare class " + pageName + ".");
        }
        if (!declares(test, testName)) {
            return Result.fail("CLASS_NAME", "The Test source must declare class " + testName + ".");
        }
        for (String source : new String[] {page, test}) {
            Matcher imports = IMPORT.matcher(source);
            while (imports.find()) {
                String imported = imports.group(1);
                if (set.framework() == TestFramework.JUNIT5 && imported.startsWith("org.testng.")) {
                    return Result.fail("FRAMEWORK_IMPORT", "A JUnit 5 test must not import TestNG: " + imported);
                }
                if (set.framework() == TestFramework.TESTNG && imported.startsWith("org.junit.")) {
                    return Result.fail("FRAMEWORK_IMPORT", "A TestNG test must not import JUnit: " + imported);
                }
            }
        }
        if (FIXED_WAIT.matcher(page).find() || FIXED_WAIT.matcher(test).find()) {
            return Result.fail("NO_FIXED_WAIT", "Generated code must not use fixed-time waits. Rely on Playwright auto-waiting.");
        }
        return Result.ok();
    }

    private static Result checkPackageLines(String source, String javaPackage, String label) {
        Matcher lines = PACKAGE_LINE.matcher(source);
        int count = 0;
        String declared = null;
        while (lines.find()) {
            count++;
            declared = lines.group(1);
        }
        if (count != 1 || !javaPackage.equals(declared)) {
            return Result.fail("PACKAGE_LINE", "The " + label + " source must declare exactly one line: package "
                    + javaPackage + ";");
        }
        return Result.ok();
    }

    private static boolean declares(String source, String className) {
        return Pattern.compile("\\bclass\\s+" + Pattern.quote(className) + "\\b").matcher(source).find();
    }
}
