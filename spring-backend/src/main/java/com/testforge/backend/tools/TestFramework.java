package com.testforge.backend.tools;

/**
 * The two frameworks a generated test can use (C-15, contracts/backend-api.yaml: ChatRequest.framework).
 * The value is the Maven profile that selects its dependencies in the runner template.
 */
public enum TestFramework {
    JUNIT5("junit5"),
    TESTNG("testng");

    private final String mavenProfile;

    TestFramework(String mavenProfile) {
        this.mavenProfile = mavenProfile;
    }

    public String mavenProfile() {
        return mavenProfile;
    }

    /** Parses the contract value. Null or blank means the default, JUNIT5. Anything else is rejected. */
    public static TestFramework parse(String raw) {
        if (raw == null || raw.isBlank()) {
            return JUNIT5;
        }
        return switch (raw.trim()) {
            case "JUNIT5" -> JUNIT5;
            case "TESTNG" -> TESTNG;
            default -> throw new IllegalArgumentException("framework must be JUNIT5 or TESTNG");
        };
    }
}
