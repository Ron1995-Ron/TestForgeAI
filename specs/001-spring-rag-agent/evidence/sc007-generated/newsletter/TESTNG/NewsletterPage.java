package com.testforge.automation;

import com.microsoft.playwright.Locator;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.options.AriaRole;

public class NewsletterPage {
    private final Page page;
    private final Locator emailInput;
    private final Locator subscribeButton;
    private final Locator statusMessage;

    public NewsletterPage(Page page) {
        this.page = page;
        this.emailInput = page.getByRole(AriaRole.TEXTBOX, new Page.GetByRoleOptions().setName("Email"));
        this.subscribeButton = page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Subscribe"));
        this.statusMessage = page.getByRole(AriaRole.STATUS);
    }

    public void navigate(String url) {
        page.navigate(url);
    }

    public void subscribe(String email) {
        emailInput.fill(email);
        subscribeButton.click();
    }

    public Locator statusMessage() {
        return statusMessage;
    }
}
