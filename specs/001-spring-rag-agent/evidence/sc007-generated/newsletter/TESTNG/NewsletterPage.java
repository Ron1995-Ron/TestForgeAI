package com.testforge.automation;

import com.microsoft.playwright.Locator;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.options.AriaRole;

public class NewsletterPage {
    private final Page page;

    public NewsletterPage(Page page) {
        this.page = page;
    }

    // Textbox with accessible name "Email" (testid newsletter-email).
    public Locator emailField() {
        return page.getByLabel("Email");
    }

    // Button with accessible name "Subscribe" (testid submit-button).
    public Locator subscribeButton() {
        return page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Subscribe"));
    }

    // Status message region. Not listed by inspectDom as interactive; located by ARIA role status.
    public Locator statusMessage() {
        return page.getByRole(AriaRole.STATUS);
    }

    public void open(String address) {
        page.navigate(address);
    }

    public void subscribe(String email) {
        emailField().fill(email);
        subscribeButton().click();
    }
}
