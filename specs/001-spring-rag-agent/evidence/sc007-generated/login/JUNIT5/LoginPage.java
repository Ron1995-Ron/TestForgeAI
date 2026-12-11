package com.testforge.automation;

import com.microsoft.playwright.Locator;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.options.AriaRole;

public class LoginPage {
    private final Page page;

    public LoginPage(Page page) {
        this.page = page;
    }

    public Locator emailInput() {
        return page.getByLabel("Email");
    }

    public Locator passwordInput() {
        return page.getByLabel("Password");
    }

    public Locator signInButton() {
        return page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Sign in"));
    }

    public Locator statusMessage() {
        return page.getByRole(AriaRole.STATUS);
    }

    public void signIn(String email, String password) {
        emailInput().fill(email);
        passwordInput().fill(password);
        signInButton().click();
    }
}
