package dev.ysntrkc.focusflow.mcp;

import java.nio.charset.StandardCharsets;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

import dev.ysntrkc.focusflow.common.HexDigest;
import dev.ysntrkc.focusflow.task.TaskStatus;
import tools.jackson.databind.JsonNode;

final class McpArguments {
  private static final Pattern DATE = Pattern.compile("[0-9]{4}-[0-9]{2}-[0-9]{2}");
  static final int LINE = 200;
  static final int NOTES = 10_000;
  static final int ITEMS = 50;
  static final List<String> STATUSES = List.of("INBOX", "TODO", "DOING", "WAITING", "DONE");
  static final List<String> CLEARABLE =
      List.of(
          "notes",
          "projectId",
          "milestoneId",
          "nextStep",
          "dueOn",
          "focusMinutes",
          "estimateMinutes",
          "waitingOn",
          "followUpOn");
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
    JsonNode value = values.path(field);
    if (value.isMissingNode() && !required) {
      return null;
    }
    return uuid(field, value);
  }

  private static UUID uuid(String field, JsonNode value) {
    String id = value.isString() ? value.asString() : null;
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

  JsonNode json() {
    return values;
  }

  /**
   * Whether a task field was given. Some assistants fill every optional field with null, so null
   * means "not given" and emptying a field takes the explicit clear list.
   */
  boolean has(String field) {
    JsonNode value = values.path(field);
    return !value.isMissingNode() && !value.isNull();
  }

  String line(String field) {
    return has(field) ? content(field, values.path(field), LINE, false) : null;
  }

  String paragraphs(String field) {
    return has(field) ? content(field, values.path(field), NOTES, true) : null;
  }

  List<String> lines(String field) {
    return list(field).stream().map(item -> content(field, item, LINE, false)).toList();
  }

  List<UUID> ids(String field) {
    var ids = list(field).stream().map(item -> uuid(field, item)).toList();
    if (Set.copyOf(ids).size() != ids.size()) {
      throw new InvalidArgument("Repeat no id in " + field);
    }
    return ids;
  }

  UUID taskField(String field) {
    return has(field) ? id(field, true) : null;
  }

  LocalDate day(String field) {
    return has(field) ? date(field, true) : null;
  }

  Integer minutes(String field, int max) {
    if (!has(field)) {
      return null;
    }
    var value = values.path(field);
    if (value.isIntegralNumber()
        && value.canConvertToInt()
        && value.intValue() >= 1
        && value.intValue() <= max) {
      return value.intValue();
    }
    throw new InvalidArgument("Supply " + field + " as an integer from 1 to " + max);
  }

  TaskStatus status() {
    if (!has("status")) {
      return null;
    }
    String status = text("status");
    if (!STATUSES.contains(status)) {
      throw new InvalidArgument("Use INBOX, TODO, DOING, WAITING or DONE for status");
    }
    return TaskStatus.valueOf(status);
  }

  Set<String> clear() {
    var fields = new LinkedHashSet<String>();
    for (JsonNode item : list("clear")) {
      if (!item.isString() || !CLEARABLE.contains(item.asString())) {
        throw new InvalidArgument(
            "Use only these fields in clear: " + String.join(", ", CLEARABLE));
      }
      if (has(item.asString())) {
        throw new InvalidArgument("Either set or clear " + item.asString() + ", not both");
      }
      fields.add(item.asString());
    }
    return fields;
  }

  private List<JsonNode> list(String field) {
    if (!has(field)) {
      return List.of();
    }
    JsonNode value = values.path(field);
    if (!value.isArray() || value.size() > ITEMS) {
      throw new InvalidArgument("Supply " + field + " as a list of at most " + ITEMS + " items");
    }
    var items = new ArrayList<JsonNode>();
    value.forEach(items::add);
    return items;
  }

  private static String content(String field, JsonNode value, int max, boolean multiline) {
    if (!value.isString()) {
      throw new InvalidArgument("Supply " + field + " as text");
    }
    String text = value.asString().replace("\r\n", "\n").strip();
    if (text.isEmpty() || text.length() > max) {
      throw new InvalidArgument("Supply " + field + " as 1 to " + max + " characters, or omit it");
    }
    if (text.chars()
        .anyMatch(c -> Character.isISOControl(c) && !(multiline && (c == '\n' || c == '\t')))) {
      throw new InvalidArgument(
          "Remove the control characters from " + field + (multiline ? "" : "; use one line"));
    }
    if (McpText.hasPlaceholder(text)) {
      throw new InvalidArgument(
          field
              + " repeats a placeholder for a link or path you cannot see. Leave it out, "
              + "or add your text with appendNotes");
    }
    return text;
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
