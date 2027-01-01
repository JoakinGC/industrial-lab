package dev.industriallab.alarms.web;

import dev.industriallab.alarms.AlarmsException;
import java.util.stream.Collectors;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.transaction.TransactionException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DatabindException;
import tools.jackson.databind.exc.UnrecognizedPropertyException;

/** Every error as an RFC 9457 problem whose {@code detail} says what to fix. */
@RestControllerAdvice
class ApiExceptionHandler extends ResponseEntityExceptionHandler {

  @ExceptionHandler
  ProblemDetail handle(AlarmsException e) {
    HttpStatus status =
        switch (e.reason()) {
          case INVALID -> HttpStatus.BAD_REQUEST;
          case NOT_FOUND -> HttpStatus.NOT_FOUND;
          case CONFLICT -> HttpStatus.CONFLICT;
        };
    return ProblemDetail.forStatusAndDetail(status, e.getMessage());
  }

  /** The change has not been made; the log and the state say why. */
  @ExceptionHandler({DataAccessException.class, TransactionException.class})
  ProblemDetail handleDatabase() {
    return ProblemDetail.forStatusAndDetail(
        HttpStatus.SERVICE_UNAVAILABLE, "The database cannot be used now; nothing has changed");
  }

  @Override
  protected ResponseEntity<Object> handleHttpMessageNotReadable(
      HttpMessageNotReadableException e,
      HttpHeaders headers,
      HttpStatusCode status,
      WebRequest request) {
    var problem = ProblemDetail.forStatusAndDetail(status, describe(e.getCause()));
    return handleExceptionInternal(e, problem, headers, status, request);
  }

  private static String describe(Throwable cause) {
    if (cause instanceof UnrecognizedPropertyException e) {
      return "Unknown field '%s'; allowed: %s".formatted(e.getPropertyName(), e.getKnownPropertyIds());
    }
    if (cause instanceof DatabindException e && !e.getPath().isEmpty()) {
      String field =
          e.getPath().stream()
              .map(JacksonException.Reference::getPropertyName)
              .map(String::valueOf)
              .collect(Collectors.joining("."));
      return "Field '" + field + "' has a value of the wrong type";
    }
    return cause == null ? "A JSON body is required" : "The body is not valid JSON";
  }
}
