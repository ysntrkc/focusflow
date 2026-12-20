package dev.ysntrkc.focusflow.mcp;

import java.nio.charset.StandardCharsets;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Base64;
import java.util.UUID;
import java.util.regex.Pattern;

import dev.ysntrkc.focusflow.common.HexDigest;
import tools.jackson.databind.JsonNode;

final class McpArguments {
  private static final Pattern DATE = Pattern.compile("[0-9]{4}-[0-9]{2}-[0-9]{2}");
  private final JsonNode values;

  McpArguments(McpTool tool, JsonNode values) {
    this.values = values;
    if (!values.isMissingNode() && !values.isObject()) {
      throw new InvalidArgument("Supply arguments as a JSON object");
    }
    for (String name : values.propertyNames()) {
      if (!tool.properties().containsKey(name)) {
        throw new InvalidArgument(
            "Remove the unsupported argument. Use tools/list to see accepted arguments");
      }
    }
  }

  String text(String field) {
    JsonNode value = values.path(field);
    if (value.isMissingNode()) {
      return null;
    }
    if (!value.isString()) {
      throw new InvalidArgument("Supply " + field + " as a string");
    }
    return value.asString();
  }

  LocalDate date(String field, boolean required) {
    String date = text(field);
    if (date == null && !required) {
      return null;
    }
    if (date != null && DATE.matcher(date).matches()) {
      try {
        LocalDate parsed = LocalDate.parse(date);
        if (parsed.getYear() > 0) {
          return parsed;
        }
      } catch (DateTimeException ignored) {
        // The same error covers impossible dates and invalid input formats.
      }
    }
    throw new InvalidArgument("Supply " + field + " as a valid date in YYYY-MM-DD format");
  }

  UUID id(String field, boolean required) {
    String id = text(field);
    if (id == null && !required) {
      return null;
    }
    try {
      if (id != null && id.length() == 36) {
        UUID parsed = UUID.fromString(id);
        if (parsed.toString().equalsIgnoreCase(id)) {
          return parsed;
        }
      }
    } catch (IllegalArgumentException ignored) {
      // A malformed UUID must be a tool error.
    }
    throw new InvalidArgument("Supply " + field + " as a UUID");
  }

  int limit() {
    var value = values.path("limit");
    if (value.isMissingNode()) {
      return 50;
    }
    if (value.isIntegralNumber()
        && value.canConvertToInt()
        && value.intValue() >= 1
        && value.intValue() <= 100) {
      return value.intValue();
    }
    throw new InvalidArgument("Supply limit as an integer from 1 to 100");
  }

  Page page(UUID owner, McpTool tool, Object... filters) {
    String key =
        HexDigest.sha256Hex(
            owner + "/" + tool.wireName() + "/" + java.util.Arrays.toString(filters));
    String cursor = text("cursor");
    if (cursor == null) {
      return new Page(limit(), key, null, null);
    }
    if (cursor.length() <= 200) {
      try {
        String decoded =
            new String(Base64.getUrlDecoder().decode(cursor), StandardCharsets.US_ASCII);
        String[] parts = decoded.split("/", -1);
        if (parts.length == 3 && key.equals(parts[0])) {
          Instant time = Instant.parse(parts[1]);
          if (time.isAfter(Instant.parse("0000-01-01T00:00:00Z"))
              && time.isBefore(Instant.parse("+10001-01-01T00:00:00Z"))) {
            return new Page(limit(), key, time, UUID.fromString(parts[2]));
          }
        }
      } catch (DateTimeException | IllegalArgumentException ignored) {
        // Cursors are opaque. Report malformed or out-of-range positions together.
      }
    }
    throw new InvalidArgument(
        "Reuse nextCursor from this list with the same filters, or omit cursor");
  }

  record Page(int limit, String key, Instant time, UUID id) {
    String cursor(Instant time, UUID id) {
      return Base64.getUrlEncoder()
          .withoutPadding()
          .encodeToString((key + "/" + time + "/" + id).getBytes(StandardCharsets.US_ASCII));
    }
  }

  static final class InvalidArgument extends RuntimeException {
    InvalidArgument(String message) {
      super(message);
    }
  }
}
