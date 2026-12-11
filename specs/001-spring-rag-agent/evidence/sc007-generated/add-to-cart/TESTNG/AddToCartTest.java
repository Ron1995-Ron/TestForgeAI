package com.testforge.automation;

import com.microsoft.playwright.Browser;
import com.microsoft.playwright.Playwright;
import com.microsoft.playwright.assertions.PlaywrightAssertions;
import org.testng.annotations.AfterClass;
import org.testng.annotations.BeforeClass;
import org.testng.annotations.Test;

public class AddToCartTest {
    private static final String DEFAULT_QUANTITY = "1";

    private Playwright playwright;
    private Browser browser;
    private com.microsoft.playwright.Page page;
    private AddToCartPage cartPage;

    @BeforeClass
    public void setUp() {
        playwright = Playwright.create();
        browser = playwright.chromium().launch();
        page = browser.newPage();
        page.navigate(System.getProperty("testforge.baseUrl"));
        cartPage = new AddToCartPage(page);
    }

    @AfterClass(alwaysRun = true)
    public void tearDown() {
        if (browser != null) {
            browser.close();
        }
        if (playwright != null) {
            playwright.close();
        }
    }

    @Test
    public void addingProductShowsStatusMessage() {
        cartPage.setQuantity(DEFAULT_QUANTITY);
        cartPage.addToCart();
        PlaywrightAssertions.assertThat(cartPage.statusMessage()).isVisible();
        PlaywrightAssertions.assertThat(cartPage.statusMessage()).not().isEmpty();
    }
}
