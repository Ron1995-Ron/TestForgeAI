package com.testforge.backend.ingest;

import com.testforge.backend.error.ApiException;
import com.testforge.backend.error.ErrorCode;
import java.util.Locale;

/** Document-type label (FR-002, data-model.md: SourceDocument.docType). Default {@link #OTHER}. */
public enum DocType {
    QA_SPECIFICATION,
    ACCEPTANCE_CRITERIA,
    API_DOCUMENTATION,
    PAGE_OBJECT_REFERENCE,
    OTHER;

    /** Parses a form value. Blank means {@link #OTHER}. Unknown values are rejected. */
    public static DocType parse(String value) {
        if (value == null || value.isBlank()) {
            return OTHER;
        }
        try {
            return DocType.valueOf(value.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new ApiException(ErrorCode.INVALID_REQUEST,
                    "docType must be one of QA_SPECIFICATION, ACCEPTANCE_CRITERIA, API_DOCUMENTATION, PAGE_OBJECT_REFERENCE, OTHER");
        }
    }
}
