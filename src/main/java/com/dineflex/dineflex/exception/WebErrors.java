package com.dineflex.dineflex.exception;

import com.mongodb.MongoException;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.context.MessageSource;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.TransactionException;
import org.springframework.validation.BindException;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.servlet.ModelAndView;

import java.util.Map;

@ControllerAdvice
public class WebErrors {
    private final MessageSource messages;

    public WebErrors(MessageSource messages) {
        this.messages = messages;
    }

    @ExceptionHandler(Problem.class)
    Object problem(Problem problem, HttpServletRequest request) {
        var message = problem.getMessage();
        return response(problem.status(), messages.getMessage(message, null, message, LocaleContextHolder.getLocale()), request);
    }

    @ExceptionHandler({DuplicateKeyException.class, OptimisticLockingFailureException.class})
    Object concurrent(HttpServletRequest request) {
        return response(HttpStatus.CONFLICT, "A conflicting change exists. Refresh and try again.", request);
    }

    @ExceptionHandler({BindException.class, org.springframework.web.method.annotation.HandlerMethodValidationException.class,
            org.springframework.web.method.annotation.MethodArgumentTypeMismatchException.class,
            org.springframework.web.multipart.MaxUploadSizeExceededException.class,
            org.springframework.web.bind.MissingServletRequestParameterException.class})
    Object invalid(HttpServletRequest request) {
        return response(HttpStatus.BAD_REQUEST, "Check the submitted fields and try again.", request);
    }

    @ExceptionHandler({TransactionException.class, DataAccessResourceFailureException.class, MongoException.class})
    Object storage(RuntimeException failure, HttpServletRequest request) {
        var cause = failure;
        while (cause != null) {
            if (cause instanceof MongoException mongo && mongo.hasErrorLabel("TransientTransactionError")) {
                return concurrent(request);
            }
            cause = cause.getCause() instanceof RuntimeException next ? next : null;
        }
        return response(HttpStatus.SERVICE_UNAVAILABLE, "Storage is temporarily unavailable. Check the current state before retrying.", request);
    }

    private Object response(HttpStatus status, String message, HttpServletRequest request) {
        if (request.getServletPath().startsWith("/api/")) {
            return ResponseEntity.status(status).body(Map.of("status", status.value(), "message", message));
        }
        return new ModelAndView("error", Map.of("message", message, "localDemoAccess",
                Boolean.TRUE.equals(request.getAttribute("localDemoAccess"))), status);
    }
}
