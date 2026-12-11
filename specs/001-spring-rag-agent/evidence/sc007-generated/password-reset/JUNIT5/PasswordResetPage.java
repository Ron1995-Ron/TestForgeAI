package com.testforge.automation;

import com.microsoft.playwright.Locator;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.options.AriaRole;

public class PasswordResetPage {

    private final Page page;

    public PasswordResetPage(Page page) {
        this.page = page;
    }

    public Locator emailField() {
        return page.getByLabel("Email");
    }

    public Locator sendResetButton() {
        return page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Send reset link"));
    }

    public Locator statusMessage() {
        // The status text is not exposed as a labelled control, so it is located by its ARIA live-region role.
        return page.getByRole(AriaRole.STATUS);
    }

    public void requestReset(String email) {
        emailField().fill(email);
        sendResetButton().click();
    }
}
