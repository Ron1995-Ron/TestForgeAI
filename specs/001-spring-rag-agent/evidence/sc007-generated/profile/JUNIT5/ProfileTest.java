package com.testforge.automation;

import com.microsoft.playwright.Browser;
import com.microsoft.playwright.Playwright;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.Locator;
import com.microsoft.playwright.assertions.PlaywrightAssertions;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

public class ProfileTest {

    private static final String DISPLAY_NAME = "Ada Lovelace";
    private static final String BIO = "Analytical engine enthusiast.";

    private Playwright playwright;
    private Browser browser;
    private Page page;
    private ProfilePage profilePage;

    @BeforeEach
    void setUp() {
        playwright = Playwright.create();
        browser = playwright.chromium().launch();
        page = browser.newPage();
        profilePage = new ProfilePage(page);
        page.navigate(System.getProperty("testforge.baseUrl"));
    }

    @AfterEach
    void tearDown() {
        if (browser != null) {
            browser.close();
        }
        if (playwright != null) {
            playwright.close();
        }
    }

    @Test
    void savingProfileShowsStatusMessage() {
        profilePage.fillDisplayName(DISPLAY_NAME);
        profilePage.fillBio(BIO);
        profilePage.save();

        Locator status = profilePage.statusMessage();
        PlaywrightAssertions.assertThat(status).isVisible();
        PlaywrightAssertions.assertThat(status).not().isEmpty();
    }
}
