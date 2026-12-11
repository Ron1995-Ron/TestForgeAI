package com.testforge.automation;

import com.microsoft.playwright.Browser;
import com.microsoft.playwright.BrowserType;
import com.microsoft.playwright.Playwright;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.assertions.PlaywrightAssertions;
import org.testng.annotations.AfterClass;
import org.testng.annotations.BeforeClass;
import org.testng.annotations.Test;

public class AddToCartTest {
    private static final String URL = "http://127.0.0.1:45513/add-to-cart.html";
    private Playwright playwright;
    private Browser browser;
    private Page page;
    private AddToCartPage addToCartPage;

    @BeforeClass
    public void setUp() {
        playwright = Playwright.create();
        browser = playwright.chromium().launch(new BrowserType.LaunchOptions().setHeadless(true));
        page = browser.newPage();
        addToCartPage = new AddToCartPage(page);
    }

    @AfterClass
    public void tearDown() {
        if (browser != null) browser.close();
        if (playwright != null) playwright.close();
    }

    @Test
    public void addProductToCartShowsStatusMessage() {
        addToCartPage.open(URL);
        addToCartPage.clickAddToCart();
        PlaywrightAssertions.assertThat(addToCartPage.statusMessage()).isVisible();
        PlaywrightAssertions.assertThat(addToCartPage.statusMessage()).not().isEmpty();
    }
}
