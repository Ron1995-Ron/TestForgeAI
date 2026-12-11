package com.testforge.backend.tools;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/**
 * Server-side checks for generated Java before any workspace exists (B-045, FR-024, FR-025, C-11 to C-16).
 * Each failing rule returns a stable rule code, which the tool result reports.
 */
class GeneratedTestValidatorTest {

    private static final String PKG = "com.testforge.automation";

    private static final String PAGE = """
            package com.testforge.automation;

            import com.microsoft.playwright.Page;

            public class LoginPage {
                private final Page page;
                public LoginPage(Page page) { this.page = page; }
                public void signIn() { page.getByRole(com.microsoft.playwright.options.AriaRole.BUTTON).click(); }
            }
            """;

    private static final String JUNIT_TEST = """
            package com.testforge.automation;

            import org.junit.jupiter.api.Test;
            import com.microsoft.playwright.Page;

            public class LoginTest {
                @Test
                void signsIn() { }
            }
            """;

    private static final String TESTNG_TEST = """
            package com.testforge.automation;

            import org.testng.annotations.Test;

            public class LoginTest {
                @Test
                public void signsIn() { }
            }
            """;

    @Test
    void aWellFormedJUnitSetPasses() {
        GeneratedTestValidator.Result result = GeneratedTestValidator.validate(
                new GeneratedTestSet("Login", TestFramework.JUNIT5, PKG, PAGE, JUNIT_TEST));

        assertThat(result.valid()).isTrue();
        assertThat(result.rule()).isEmpty();
    }

    @Test
    void aWellFormedTestNGSetPasses() {
        GeneratedTestValidator.Result result = GeneratedTestValidator.validate(
                new GeneratedTestSet("Login", TestFramework.TESTNG, PKG, PAGE, TESTNG_TEST));

        assertThat(result.valid()).isTrue();
    }

    @Test
    void twoPackageLinesFailTheSourceEvenWhenBothAreCorrect() {
        String page = PAGE.replace("import com.microsoft", "package com.testforge.automation;\nimport com.microsoft");

        assertRule(new GeneratedTestSet("Login", TestFramework.JUNIT5, PKG, page, JUNIT_TEST), "PACKAGE_LINE");
    }

    @Test
    void aPackageLineThatDiffersFromTheRequestedPackageFails() {
        String test = JUNIT_TEST.replace("package com.testforge.automation;", "package com.other;");

        assertRule(new GeneratedTestSet("Login", TestFramework.JUNIT5, PKG, PAGE, test), "PACKAGE_LINE");
    }

    @Test
    void classNamesMustBeFeaturePageAndFeatureTest() {
        String page = PAGE.replace("LoginPage", "SignInPage");

        assertRule(new GeneratedTestSet("Login", TestFramework.JUNIT5, PKG, page, JUNIT_TEST), "CLASS_NAME");
    }

    @Test
    void aTestNGImportInAJUnitSetFails() {
        String test = JUNIT_TEST.replace("import org.junit.jupiter.api.Test;", "import org.testng.annotations.Test;");

        assertRule(new GeneratedTestSet("Login", TestFramework.JUNIT5, PKG, PAGE, test), "FRAMEWORK_IMPORT");
    }

    @Test
    void aJUnitImportInATestNGSetFails() {
        String test = TESTNG_TEST.replace("import org.testng.annotations.Test;",
                "import org.testng.annotations.Test;\nimport org.junit.jupiter.api.Assertions;");

        assertRule(new GeneratedTestSet("Login", TestFramework.TESTNG, PKG, PAGE, test), "FRAMEWORK_IMPORT");
    }

    @Test
    void threadSleepIsRejected() {
        String test = JUNIT_TEST.replace("void signsIn() { }", "void signsIn() throws Exception { Thread.sleep(500); }");

        assertRule(new GeneratedTestSet("Login", TestFramework.JUNIT5, PKG, PAGE, test), "NO_FIXED_WAIT");
    }

    @Test
    void playwrightFixedTimeoutWaitsAreRejectedToo() {
        String page = PAGE.replace("page.getByRole", "page.waitForTimeout(500); page.getByRole");

        assertRule(new GeneratedTestSet("Login", TestFramework.JUNIT5, PKG, page, JUNIT_TEST), "NO_FIXED_WAIT");
    }

    @Test
    void aFeatureNameThatIsNotPascalCaseIsRejected() {
        assertRule(new GeneratedTestSet("login page", TestFramework.JUNIT5, PKG, PAGE, JUNIT_TEST), "FEATURE_NAME");
    }

    @Test
    void identicalSourcesFailBecauseTheTwoClassesMustBeSeparateFiles() {
        assertRule(new GeneratedTestSet("Login", TestFramework.JUNIT5, PKG, JUNIT_TEST, JUNIT_TEST), "SEPARATE_FILES");
    }

    @Test
    void aJavaPackageThatIsNotAValidPackageNameIsRejected() {
        assertRule(new GeneratedTestSet("Login", TestFramework.JUNIT5, "Com.Bad-Name", PAGE, JUNIT_TEST), "JAVA_PACKAGE");
    }

    private static void assertRule(GeneratedTestSet set, String rule) {
        GeneratedTestValidator.Result result = GeneratedTestValidator.validate(set);
        assertThat(result.valid()).as("expected %s to fail", rule).isFalse();
        assertThat(result.rule()).isEqualTo(rule);
    }
}
