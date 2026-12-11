package com.testforge.automation;

import com.microsoft.playwright.Locator;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.options.AriaRole;

public class FeedbackPage {
    private final Page page;

    public FeedbackPage(Page page) {
        this.page = page;
    }

    public void open(String url) {
        page.navigate(url);
    }

    public void enterRating(String rating) {
        page.getByLabel("Rating").fill(rating);
    }

    public void enterComment(String comment) {
        page.getByLabel("Comment").fill(comment);
    }

    public void submit() {
        page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Submit feedback")).click();
    }

    public Locator statusMessage() {
        return page.getByRole(AriaRole.STATUS);
    }
}
