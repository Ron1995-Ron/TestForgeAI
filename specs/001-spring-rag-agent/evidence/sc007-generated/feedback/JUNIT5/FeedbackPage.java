package com.testforge.automation;

import com.microsoft.playwright.Locator;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.options.AriaRole;

public class FeedbackPage {
    private final Page page;

    public FeedbackPage(Page page) {
        this.page = page;
    }

    private Locator ratingInput() {
        return page.getByLabel("Rating");
    }

    private Locator commentInput() {
        return page.getByLabel("Comment");
    }

    private Locator submitButton() {
        return page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Submit feedback"));
    }

    private Locator statusMessage() {
        return page.getByRole(AriaRole.STATUS);
    }

    public void open(String url) {
        page.navigate(url);
    }

    public void submitFeedback(String rating, String comment) {
        ratingInput().fill(rating);
        commentInput().fill(comment);
        submitButton().click();
    }

    public Locator status() {
        return statusMessage();
    }
}
