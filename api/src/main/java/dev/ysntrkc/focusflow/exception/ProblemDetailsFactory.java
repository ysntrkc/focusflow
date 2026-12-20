package dev.ysntrkc.focusflow.exception;

import java.net.URI;
import java.util.Locale;
import java.util.UUID;

import org.slf4j.MDC;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;

final class ProblemDetailsFactory {

  private static final String TRACE_ID_KEY = "traceId";

  private static final String TYPE_PREFIX = "https://focusflow.ysntrkc.dev/errors/";

  private ProblemDetailsFactory() {}

  static ProblemDetail of(ErrorCode code, String detail, String instance) {
    return build(code.status(), code.name(), code.title(), code.type(), detail, instance);
  }

  static ProblemDetail ofStatus(HttpStatus status, String detail, String instance) {
    String name = status.name();
    return build(
        status.value(), name, titleOf(name), TYPE_PREFIX + kebabOf(name), detail, instance);
  }

  private static ProblemDetail build(
      int status, String code, String title, String type, String detail, String instance) {
    ProblemDetail problem = ProblemDetail.forStatus(status);
    problem.setType(URI.create(type));
    problem.setTitle(title);
    problem.setDetail(detail);
    problem.setInstance(URI.create(instance));
    problem.setProperty("code", code);
    problem.setProperty(TRACE_ID_KEY, traceId());
    return problem;
  }

  private static String titleOf(String name) {
    String words = name.toLowerCase(Locale.ROOT).replace('_', ' ');
    return Character.toUpperCase(words.charAt(0)) + words.substring(1);
  }

  private static String kebabOf(String name) {
    return name.toLowerCase(Locale.ROOT).replace('_', '-');
  }

  private static String traceId() {
    String existing = MDC.get(TRACE_ID_KEY);
    return existing != null ? existing : UUID.randomUUID().toString().substring(0, 12);
  }
}
