package dev.ysntrkc.focusflow.mcp;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

enum McpTool {
  TODAY(
      "get_today",
      "Today",
      "Read the live timer, today's plan and follow-ups, and focus progress.",
      Map.of()),
  WEEK(
      "get_week",
      "Week",
      "Read the week in your time zone, optionally filtered by project and tag.",
      Map.of("weekStart", date("Monday of the week"), "projectId", uuid(), "tagId", uuid())),
  SESSIONS(
      "list_sessions",
      "Sessions",
      "List recorded sessions and segment-attributed focus totals.",
      Map.of(
          "from",
          date("First date inclusive"),
          "to",
          date("Last date inclusive, at most 31 dates"),
          "taskId",
          uuid(),
          "projectId",
          uuid(),
          "cursor",
          cursor(),
          "limit",
          limit()),
      "from",
      "to"),
  TASKS(
      "list_tasks",
      "Tasks",
      "List task summaries. The default statuses are TODO and WAITING.",
      Map.of(
          "status",
          Map.of("type", "string", "enum", List.of("TODO", "WAITING", "DONE")),
          "projectId",
          uuid(),
          "tagId",
          uuid(),
          "query",
          Map.of("type", "string", "description", "Title contains, case-insensitive"),
          "cursor",
          cursor(),
          "limit",
          limit())),
  TASK(
      "get_task",
      "Task",
      "Read a task, its checklist and notes, and its ten most recent sessions.",
      Map.of("taskId", uuid()),
      "taskId"),
  PROJECTS(
      "list_projects",
      "Projects and tags",
      "List projects, including archived projects, and tags.",
      Map.of()),
  MILESTONES(
      "list_milestones",
      "Milestones",
      "List milestones and their forecasts. Defaults to open milestones of unarchived projects.",
      Map.of(
          "projectId", uuid(), "state", Map.of("type", "string", "enum", List.of("open", "all")))),
  RUNS(
      "list_runs",
      "Experiment runs",
      "List experiment runs with safe fields and numeric metrics only.",
      Map.of(
          "from",
          date("First date inclusive"),
          "to",
          date("Last date inclusive, at most 31 dates"),
          "projectId",
          uuid(),
          "status",
          Map.of("type", "string", "enum", List.of("RUNNING", "SUCCEEDED", "FAILED", "LOST")),
          "cursor",
          cursor(),
          "limit",
          limit()),
      "from",
      "to");

  private static final Map<String, McpTool> BY_NAME =
      Arrays.stream(values())
          .collect(Collectors.toUnmodifiableMap(McpTool::wireName, Function.identity()));
  private final String wireName;
  private final String title;
  private final String description;
  private final Map<String, Object> properties;
  private final List<String> required;

  McpTool(
      String wireName,
      String title,
      String description,
      Map<String, Object> properties,
      String... required) {
    this.wireName = wireName;
    this.title = title;
    this.description = description;
    this.properties = properties;
    this.required = List.of(required);
  }

  String wireName() {
    return wireName;
  }

  Map<String, Object> properties() {
    return properties;
  }

  static McpTool named(String name) {
    return BY_NAME.get(name);
  }

  static List<Map<String, Object>> definitions() {
    return Arrays.stream(values()).map(McpTool::definition).toList();
  }

  private Map<String, Object> definition() {
    var input = new java.util.LinkedHashMap<String, Object>();
    input.put("type", "object");
    input.put("properties", properties);
    input.put("additionalProperties", false);
    if (!required.isEmpty()) {
      input.put("required", required);
    }
    return Map.of(
        "name",
        wireName,
        "title",
        title,
        "description",
        description,
        "inputSchema",
        input,
        "annotations",
        Map.of("readOnlyHint", true, "openWorldHint", false));
  }

  private static Map<String, String> date(String description) {
    return Map.of("type", "string", "format", "date", "description", description);
  }

  private static Map<String, String> uuid() {
    return Map.of("type", "string", "format", "uuid");
  }

  private static Map<String, String> cursor() {
    return Map.of("type", "string", "description", "nextCursor from the preceding page");
  }

  private static Map<String, Object> limit() {
    return Map.of("type", "integer", "minimum", 1, "maximum", 100, "default", 50);
  }
}
