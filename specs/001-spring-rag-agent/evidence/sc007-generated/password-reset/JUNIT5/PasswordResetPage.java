package com.testforge.automation;

import com.microsoft.playwright.Locator;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.options.AriaRole;

public class PasswordResetPage {
    private final Page page;
    private final Locator emailInput;
    private final Locator sendButton;

    public PasswordResetPage(Page page) {
        this.page = page;
        this.emailInput = page.getByLabel("Email");
        this.sendButton = page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Send reset link"));
    }

    public void open(String url) {
        page.navigate(url);
    }

    public void requestReset(String email) {
        emailInput.fill(email);
        sendButton.click();
    }

    public Locator statusMessage() {
        // The status message has no interactive role in the inspected DOM, so it is located by the ARIA status role.
        return page.getByRole(AriaRole.STATUS);
    }
}
