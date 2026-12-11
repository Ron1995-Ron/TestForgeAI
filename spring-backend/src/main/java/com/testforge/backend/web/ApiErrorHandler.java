package com.testforge.backend.web;

import com.testforge.backend.error.ApiException;
import com.testforge.backend.error.ErrorCode;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.multipart.support.MissingServletRequestPartException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.MultipartException;

/**
 * Maps exceptions to {@link ErrorResponse} bodies (B-015, FR-031, C-30).
 *
 * <p>Generic failures return INTERNAL_ERROR with no stack trace and no exception message. The
 * exception is logged by class name only, so no document text or key reaches a response or log line.
 */
@RestControllerAdvice
public class ApiErrorHandler {

    private static final Logger log = LoggerFactory.getLogger(ApiErrorHandler.class);

    @ExceptionHandler(ApiException.class)
    public ResponseEntity<ErrorResponse> handleApi(ApiException e) {
        return respond(e.code(), e.getMessage(), e.allowedHosts());
    }

    @ExceptionHandler(MaxUploadSizeExceededException.class)
    public ResponseEntity<ErrorResponse> handleUploadTooLarge(MaxUploadSizeExceededException e) {
        return respond(ErrorCode.FILE_TOO_LARGE, "The upload exceeds the 10 MB limit.", null);
    }

    @ExceptionHandler({
            MissingServletRequestParameterException.class,
            MissingServletRequestPartException.class,
            MethodArgumentTypeMismatchException.class,
            HttpMessageNotReadableException.class,
            MultipartException.class})
    public ResponseEntity<ErrorResponse> handleBadRequest(Exception e) {
        return respond(ErrorCode.INVALID_REQUEST, "The request is missing a required field or is not a valid multipart upload.", null);
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ErrorResponse> handleUnexpected(Exception e) {
        log.error("Unhandled {} while serving a request", e.getClass().getSimpleName());
        return respond(ErrorCode.INTERNAL_ERROR, "An internal error occurred.", null);
    }

    private static ResponseEntity<ErrorResponse> respond(ErrorCode code, String message, List<String> hosts) {
        return ResponseEntity.status(HttpStatus.valueOf(code.httpStatus()))
                .body(new ErrorResponse(code.name(), message, hosts));
    }
}
