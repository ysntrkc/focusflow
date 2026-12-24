package dev.ysntrkc.focusflow.mcp;

import java.util.Arrays;
import java.util.LinkedHashMap;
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
          Map.of("type", "string", "enum", List.of("INBOX", "TODO", "DOING", "WAITING", "DONE")),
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
      "to"),
  PREVIEW_NEW_TASK(
      "preview_new_task",
      "Preview a new task",
      "Prepare a new task without saving it. Show the user the returned preview and wait for their "
          + "yes before you call save_task_change. Leave out what the user did not give you. "
          + "New tasks go to the Inbox unless you set a status.",
      newTaskFields(),
      "title"),
  PREVIEW_TASK_EDIT(
      "preview_task_edit",
      "Preview a task edit",
      "Prepare changes to one task without saving them. Show the user the returned preview and wait "
          + "for their yes before you call save_task_change. Fields you leave out stay as they are; "
          + "use clear to empty a field. Prefer appendNotes over notes, which replaces every note.",
      taskEditFields(),
      "taskId"),
  SAVE_TASK_CHANGE(
      "save_task_change",
      "Save a task change",
      "Save a previewed task change. Call it only after the user has seen the preview and said yes. "
          + "If the answer gets lost, call it again with the same previewId: a change is saved once.",
      Map.of(
          "previewId",
          uuid(),
          "summary",
          Map.of("type", "string", "description", "The summary of the preview, copied unchanged")),
      "previewId",
      "summary");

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

  /** Whether the tool prepares or saves a task change, which needs the tasks:write scope. */
  boolean changesTasks() {
    return this == PREVIEW_NEW_TASK || this == PREVIEW_TASK_EDIT || this == SAVE_TASK_CHANGE;
  }

  static List<Map<String, Object>> definitions(boolean canWrite) {
    return Arrays.stream(values())
        .filter(tool -> canWrite || !tool.changesTasks())
        .map(McpTool::definition)
        .toList();
  }

  private Map<String, Object> definition() {
    var input = new LinkedHashMap<String, Object>();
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
        // Clients ask the user before a tool that is not read-only. An edit replaces values, so
        // saving is marked destructive although nothing is ever deleted.
        this == SAVE_TASK_CHANGE
            ? Map.of(
                "readOnlyHint",
                false,
                "destructiveHint",
                true,
                "idempotentHint",
                true,
                "openWorldHint",
                false)
            : Map.of("readOnlyHint", true, "openWorldHint", false));
  }

  private static Map<String, Object> newTaskFields() {
    var fields = taskFields();
    fields.put("notes", text(McpArguments.NOTES, "Notes"));
    fields.put("checklist", texts("Checklist items, in order"));
    return fields;
  }

  private static Map<String, Object> taskEditFields() {
    var fields = new LinkedHashMap<String, Object>();
    fields.put("taskId", uuid());
    fields.putAll(taskFields());
    fields.put("notes", text(McpArguments.NOTES, "Replaces every note of the task"));
    fields.put("appendNotes", text(McpArguments.NOTES, "Added below the notes of the task"));
    fields.put("addChecklistItems", texts("Checklist items to add at the end"));
    fields.put("checkItemIds", uuids("Checklist items of the task to tick"));
    fields.put("uncheckItemIds", uuids("Checklist items of the task to untick"));
    fields.put(
        "clear",
        Map.of(
            "type",
            "array",
            "items",
            Map.of("type", "string", "enum", McpArguments.CLEARABLE),
            "description",
            "Fields to empty"));
    return fields;
  }

  private static Map<String, Object> taskFields() {
    var fields = new LinkedHashMap<String, Object>();
    fields.put("title", text(McpArguments.LINE, "Title, one line"));
    fields.put("status", Map.of("type", "string", "enum", McpArguments.STATUSES));
    fields.put("projectId", described(uuid(), "From list_projects"));
    fields.put(
        "milestoneId", described(uuid(), "From list_milestones, in the project of the task"));
    fields.put("tagIds", uuids("Every tag of the task, from list_projects"));
    fields.put("nextStep", text(McpArguments.LINE, "The next concrete step, one line"));
    fields.put("dueOn", date("Due date"));
    fields.put("focusMinutes", minutes(180, "Length of one focus on this task"));
    fields.put("estimateMinutes", minutes(10_000, "Estimated total work"));
    fields.put("waitingOn", text(McpArguments.LINE, "Who or what a WAITING task waits for"));
    fields.put("followUpOn", date("When to follow up on a WAITING task"));
    return fields;
  }

  private static Map<String, Object> text(int max, String description) {
    return Map.of("type", "string", "maxLength", max, "description", description);
  }

  private static Map<String, Object> texts(String description) {
    return Map.of(
        "type",
        "array",
        "items",
        Map.of("type", "string", "maxLength", McpArguments.LINE),
        "maxItems",
        McpArguments.ITEMS,
        "description",
        description);
  }

  private static Map<String, Object> uuids(String description) {
    return Map.of(
        "type",
        "array",
        "items",
        uuid(),
        "maxItems",
        McpArguments.ITEMS,
        "description",
        description);
  }

  private static Map<String, Object> minutes(int max, String description) {
    return Map.of("type", "integer", "minimum", 1, "maximum", max, "description", description);
  }

  private static Map<String, String> described(Map<String, String> schema, String description) {
    var copy = new LinkedHashMap<>(schema);
    copy.put("description", description);
    return copy;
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
