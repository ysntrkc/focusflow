package dev.ysntrkc.focusflow.common;

import java.util.Map;

import dev.ysntrkc.focusflow.exception.ConflictException;
import dev.ysntrkc.focusflow.exception.FieldViolationException;

public final class VersionMatch {
  private VersionMatch() {}

  public static void require(String header, long serverVersion) {
    long version;
    try {
      String value = header.trim();
      if (value.length() >= 2 && value.startsWith("\"") && value.endsWith("\"")) {
        value = value.substring(1, value.length() - 1);
      }
      if (!value.matches("[0-9]+")) {
        throw new NumberFormatException();
      }
      version = Long.parseLong(value);
    } catch (NumberFormatException e) {
      throw new FieldViolationException("If-Match", "must contain a non-negative version");
    }
    if (version != serverVersion) {
      throw new ConflictException(
          "The resource version has changed", Map.of("serverVersion", serverVersion));
    }
  }
}
