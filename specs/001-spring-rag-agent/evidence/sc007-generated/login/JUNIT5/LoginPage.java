package com.testforge.automation;

import com.microsoft.playwright.Locator;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.options.AriaRole;

public class LoginPage {
    private final Page page;
    private final Locator emailInput;
    private final Locator passwordInput;
    private final Locator submitButton;

    public LoginPage(Page page) {
        this.page = page;
        this.emailInput = page.getByLabel("Email");
        this.passwordInput = page.getByLabel("Password");
        this.submitButton = page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Sign in"));
    }

    public void navigate(String url) {
        page.navigate(url);
    }

    public void signIn(String email, String password) {
        emailInput.fill(email);
        passwordInput.fill(password);
        submitButton.click();
    }

    public Locator statusMessage() {
        return page.getByRole(AriaRole.STATUS);
    }
}
