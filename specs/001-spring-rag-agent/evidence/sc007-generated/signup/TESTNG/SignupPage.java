package com.testforge.automation;

import com.microsoft.playwright.Locator;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.options.AriaRole;

public class SignupPage {
    private final Page page;

    public SignupPage(Page page) {
        this.page = page;
    }

    public Locator nameInput() {
        return page.getByLabel("Full name");
    }

    public Locator emailInput() {
        return page.getByLabel("Email");
    }

    public Locator passwordInput() {
        return page.getByLabel("Password");
    }

    public Locator createAccountButton() {
        return page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Create account"));
    }

    public Locator statusMessage() {
        return page.getByRole(AriaRole.STATUS);
    }

    public void fillForm(String fullName, String email, String password) {
        nameInput().fill(fullName);
        emailInput().fill(email);
        passwordInput().fill(password);
    }

    public void submit() {
        createAccountButton().click();
    }
}
