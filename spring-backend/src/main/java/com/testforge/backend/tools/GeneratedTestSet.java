package com.testforge.backend.tools;

/**
 * A Page class and a Test class for one feature (data-model.md: GeneratedTestSet). Each source is its own
 * file (C-13). Both declare the same package (C-14).
 */
public record GeneratedTestSet(
        String featureName,
        TestFramework framework,
        String javaPackage,
        String pageSource,
        String testSource) {
}
