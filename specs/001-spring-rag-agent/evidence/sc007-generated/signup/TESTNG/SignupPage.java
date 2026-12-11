package com.testforge.automation;

import com.microsoft.playwright.Locator;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.options.AriaRole;

public class SignupPage {
    private final Page page;
    private final Locator fullName;
    private final Locator email;
    private final Locator password;
    private final Locator submit;
    private final Locator statusMessage;

    public SignupPage(Page page) {
        this.page = page;
        this.fullName = page.getByLabel("Full name");
        this.email = page.getByLabel("Email");
        this.password = page.getByLabel("Password");
        this.submit = page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Create account"));
        this.statusMessage = page.getByRole(AriaRole.STATUS);
    }

    public void navigate(String url) {
        page.navigate(url);
    }

    public void fillForm(String name, String emailAddress, String pass) {
        fullName.fill(name);
        email.fill(emailAddress);
        password.fill(pass);
    }

    public void submit() {
        submit.click();
    }

    public Locator getStatusMessage() {
        return statusMessage;
    }
}
