package dev.ysntrkc.focusflow.exception;

import java.util.List;
import java.util.Map;

import jakarta.servlet.http.HttpServletRequest;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.TypeMismatchException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.ServletWebRequest;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

import io.swagger.v3.oas.annotations.Hidden;

@Hidden
@RestControllerAdvice
class GlobalExceptionHandler extends ResponseEntityExceptionHandler {
  private static final Logger LOG = LoggerFactory.getLogger(GlobalExceptionHandler.class);

  @ExceptionHandler(FocusFlowException.class)
  ResponseEntity<ProblemDetail> domain(FocusFlowException e, HttpServletRequest request) {
    var problem = ProblemDetailsFactory.of(e.errorCode(), e.getMessage(), request.getRequestURI());
    var response = ResponseEntity.status(e.errorCode().status());
    if (e instanceof FieldViolationException fields) {
      problem.setProperty("errors", fields.errors());
    }
    if (e instanceof ConflictException conflict) {
      conflict.details().forEach(problem::setProperty);
    }
    if (e instanceof RateLimitedException limited) {
      response.header(HttpHeaders.RETRY_AFTER, Long.toString(limited.retryAfterSeconds()));
    }
    return response.body(problem);
  }

  @Override
  protected ResponseEntity<Object> handleHttpMessageNotReadable(
      HttpMessageNotReadableException e,
      HttpHeaders headers,
      HttpStatusCode status,
      WebRequest request) {
    var servlet = ((ServletWebRequest) request).getRequest();
    if (servlet.getRequestURI().equals(servlet.getContextPath() + "/api/v1/timer/offline-sync")) {
      var body =
          ProblemDetailsFactory.of(
              ErrorCode.OFFLINE_SYNC_REJECTED, "Offline sync payload is unreadable", uri(request));
      return handleExceptionInternal(e, body, headers, HttpStatus.UNPROCESSABLE_CONTENT, request);
    }
    return super.handleHttpMessageNotReadable(e, headers, status, request);
  }

  @Override
  protected ResponseEntity<Object> handleMethodArgumentNotValid(
      MethodArgumentNotValidException e,
      HttpHeaders headers,
      HttpStatusCode status,
      WebRequest request) {
    var body =
        ProblemDetailsFactory.of(
            ErrorCode.VALIDATION_FAILED, "Request contains invalid fields", uri(request));
    body.setProperty(
        "errors",
        e.getBindingResult().getFieldErrors().stream()
            .map(
                error ->
                    Map.of(
                        "field",
                        error.getField(),
                        "message",
                        String.valueOf(error.getDefaultMessage())))
            .toList());
    return handleExceptionInternal(e, body, headers, status, request);
  }

  @Override
  protected ResponseEntity<Object> handleTypeMismatch(
      TypeMismatchException e, HttpHeaders headers, HttpStatusCode status, WebRequest request) {
    if (e instanceof MethodArgumentTypeMismatchException mismatch) {
      var body =
          ProblemDetailsFactory.of(
              ErrorCode.VALIDATION_FAILED, "Request contains invalid fields", uri(request));
      body.setProperty(
          "errors",
          List.of(Map.of("field", mismatch.getName(), "message", "is not a valid value")));
      return handleExceptionInternal(e, body, headers, status, request);
    }
    return super.handleTypeMismatch(e, headers, status, request);
  }

  @Override
  protected ResponseEntity<Object> handleExceptionInternal(
      Exception e, Object body, HttpHeaders headers, HttpStatusCode status, WebRequest request) {
    if (!(body instanceof ProblemDetail)) {
      var httpStatus = HttpStatus.valueOf(status.value());
      body = ProblemDetailsFactory.ofStatus(httpStatus, httpStatus.getReasonPhrase(), uri(request));
    }
    return super.handleExceptionInternal(e, body, headers, status, request);
  }

  @ExceptionHandler(Exception.class)
  ProblemDetail unexpected(Exception e, HttpServletRequest request) {
    LOG.error("Unexpected request failure", e);
    return ProblemDetailsFactory.of(
        ErrorCode.INTERNAL_ERROR, "An unexpected error occurred", request.getRequestURI());
  }

  private static String uri(WebRequest request) {
    return ((ServletWebRequest) request).getRequest().getRequestURI();
  }
}
