package com.testforge.automation;

import com.microsoft.playwright.Browser;
import com.microsoft.playwright.Playwright;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.Locator;
import com.microsoft.playwright.assertions.LocatorAssertions;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat;

public class ProfileTest {
    private static final String URL = "http://127.0.0.1:45513/profile.html";
    private static Playwright playwright;
    private static Browser browser;
    private Page page;
    private ProfilePage profilePage;

    @BeforeAll
    static void launchBrowser() {
        playwright = Playwright.create();
        browser = playwright.chromium().launch();
    }

    @AfterAll
    static void closeBrowser() {
        browser.close();
        playwright.close();
    }

    @BeforeEach
    void createPage() {
        page = browser.newPage();
        profilePage = new ProfilePage(page);
        profilePage.open(URL);
    }

    @AfterEach
    void closePage() {
        page.close();
    }

    @Test
    void savingProfileShowsStatusMessage() {
        profilePage.fillProfile("Ada Lovelace", "Analytical engine enthusiast.");
        profilePage.save();
        assertThat(profilePage.statusMessage()).isVisible();
        assertThat(profilePage.statusMessage()).not().isEmpty();
    }
}
