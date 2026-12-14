package com.alcovia.engine.controller;

import com.alcovia.engine.service.NotFoundException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.ui.Model;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

/** Friendly error pages for the HTML controllers (the webhook returns JSON errors itself). */
@ControllerAdvice(assignableTypes = {AdminController.class, PublicController.class})
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    @ResponseStatus(HttpStatus.NOT_FOUND)
    @ExceptionHandler(NotFoundException.class)
    public String notFound(NotFoundException e, Model model) {
        return page(model, HttpStatus.NOT_FOUND, "Not found", e.getMessage());
    }

    @ResponseStatus(HttpStatus.NOT_FOUND)
    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public String badId(Model model) {
        return page(model, HttpStatus.NOT_FOUND, "Not found", "That link or id is not valid.");
    }

    @ResponseStatus(HttpStatus.BAD_REQUEST)
    @ExceptionHandler(MissingServletRequestParameterException.class)
    public String missingParam(MissingServletRequestParameterException e, Model model) {
        return page(model, HttpStatus.BAD_REQUEST, "Missing information",
                "The field '" + e.getParameterName() + "' is required.");
    }

    @ResponseStatus(HttpStatus.INTERNAL_SERVER_ERROR)
    @ExceptionHandler(Exception.class)
    public String unexpected(Exception e, Model model) {
        log.error("Unhandled error", e);
        return page(model, HttpStatus.INTERNAL_SERVER_ERROR, "Something went wrong",
                "An unexpected error occurred. It has been logged - please try again or contact an engineer.");
    }

    private String page(Model model, HttpStatus status, String title, String message) {
        model.addAttribute("status", status.value());
        model.addAttribute("title", title);
        model.addAttribute("message", message);
        return "error";
    }
}
