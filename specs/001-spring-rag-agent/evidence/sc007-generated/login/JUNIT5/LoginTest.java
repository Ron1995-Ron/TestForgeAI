package com.testforge.automation;

import com.microsoft.playwright.Browser;
import com.microsoft.playwright.BrowserType;
import com.microsoft.playwright.Playwright;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.junit.UsePlaywright;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat;

public class LoginTest {
    private static final String VALID_EMAIL = "qa.user@example.com";
    private static final String VALID_PASSWORD = "ValidPassw0rd!";

    private Playwright playwright;
    private Browser browser;
    private Page page;
    private LoginPage loginPage;

    @BeforeEach
    void setUp() {
        playwright = Playwright.create();
        browser = playwright.chromium().launch();
        page = browser.newPage();
        loginPage = new LoginPage(page);
        page.navigate(System.getProperty("testforge.baseUrl"));
    }

    @AfterEach
    void tearDown() {
        browser.close();
        playwright.close();
    }

    @Test
    void validAccountSignsInAndStatusMessageIsShown() {
        loginPage.signIn(VALID_EMAIL, VALID_PASSWORD);
        assertThat(loginPage.statusMessage()).isVisible();
        assertThat(loginPage.statusMessage()).not().isEmpty();
    }
}
