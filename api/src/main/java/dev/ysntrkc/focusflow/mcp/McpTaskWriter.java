package dev.ysntrkc.focusflow.mcp;

import static dev.ysntrkc.focusflow.mcp.McpText.withoutLinks;
import static java.sql.Timestamp.from;

import java.sql.Timestamp;
import java.text.Normalizer;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collector;
import java.util.stream.Collectors;

import jakarta.persistence.EntityManager;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import dev.ysntrkc.focusflow.common.PatchValue;
import dev.ysntrkc.focusflow.common.UuidV7;
import dev.ysntrkc.focusflow.exception.BusinessRuleException;
import dev.ysntrkc.focusflow.exception.ConflictException;
import dev.ysntrkc.focusflow.exception.ResourceNotFoundException;
import dev.ysntrkc.focusflow.mcp.McpArguments.InvalidArgument;
import dev.ysntrkc.focusflow.milestone.MilestoneService;
import dev.ysntrkc.focusflow.milestone.MilestoneState;
import dev.ysntrkc.focusflow.project.ProjectService;
import dev.ysntrkc.focusflow.settings.WeekSettingsReader;
import dev.ysntrkc.focusflow.tag.TagService;
import dev.ysntrkc.focusflow.task.ChecklistItem;
import dev.ysntrkc.focusflow.task.CreateTaskRequest;
import dev.ysntrkc.focusflow.task.TaskResponse;
import dev.ysntrkc.focusflow.task.TaskService;
import dev.ysntrkc.focusflow.task.TaskStatus;
import dev.ysntrkc.focusflow.task.UpdateTaskRequest;
import tools.jackson.databind.ObjectMapper;

/**
 * Task changes from an assistant, in two steps: a preview that stores the proposal and changes
 * nothing, and a save that applies exactly that proposal, once.
 */
@Service
class McpTaskWriter {
  private static final Duration LIFETIME = Duration.ofHours(1);
  private static final int OPEN_PREVIEWS = 50;
  private static final int SUMMARY_VALUE = 80;
  private static final List<TaskStatus> OPEN =
      List.of(TaskStatus.INBOX, TaskStatus.TODO, TaskStatus.DOING, TaskStatus.WAITING);
  private static final String NEXT =
      "Nothing is saved yet. Show the user every change and wait for their yes, then call "
          + "save_task_change with this previewId and summary";

  private final Clock clock;
  private final JdbcClient db;
  private final ObjectMapper json;
  private final EntityManager entities;
  private final TransactionTemplate transaction;
  private final TaskService tasks;
  private final ProjectService projects;
  private final TagService tags;
  private final MilestoneService milestones;
  private final WeekSettingsReader settings;

  McpTaskWriter(
      Clock clock,
      JdbcClient db,
      ObjectMapper json,
      EntityManager entities,
      PlatformTransactionManager transactions,
      TaskService tasks,
      ProjectService projects,
      TagService tags,
      MilestoneService milestones,
      WeekSettingsReader settings) {
    this.clock = clock;
    this.db = db;
    this.json = json;
    this.entities = entities;
    this.transaction = new TransactionTemplate(transactions);
    this.tasks = tasks;
    this.projects = projects;
    this.tags = tags;
    this.milestones = milestones;
    this.settings = settings;
  }

  Object call(UUID user, McpTool tool, McpArguments args) {
    return switch (tool) {
      case PREVIEW_NEW_TASK -> previewNew(user, args);
      case PREVIEW_TASK_EDIT -> previewEdit(user, args);
      case SAVE_TASK_CHANGE -> save(user, args);
      default -> throw new IllegalArgumentException("Not a write tool");
    };
  }

  private Preview previewNew(UUID user, McpArguments args) {
    // The preview id becomes the task id, so one preview can never turn into two tasks.
    UUID id = UuidV7.generate();
    var request = newTask(id, args);
    var after = dryRun(() -> tasks.create(user, request));
    var changes = changes(user, null, after, args);
    var warnings = new ArrayList<String>();
    boolean repeated =
        tasks.pageForAssistant(user, OPEN, null, null, after.title(), null, null, 100).stream()
            .anyMatch(row -> row.task().title().strip().equalsIgnoreCase(after.title()));
    if (repeated) {
      warnings.add("An open task with this title already exists. Ask whether to add another");
    }
    String summary = summary("Add task", after.title(), changes);
    return store(user, id, McpTool.PREVIEW_NEW_TASK, id, null, args, summary, changes, warnings);
  }

  private Preview previewEdit(UUID user, McpArguments args) {
    UUID taskId = args.id("taskId", true);
    record Edit(TaskResponse before, TaskResponse after) {}
    var edit =
        dryRun(
            () -> {
              var before = current(user, taskId);
              return new Edit(before, apply(user, before, args));
            });
    var changes = changes(user, edit.before(), edit.after(), args);
    if (changes.isEmpty()) {
      throw new InvalidArgument("Change at least one field. The task already has these values");
    }
    return store(
        user,
        UuidV7.generate(),
        McpTool.PREVIEW_TASK_EDIT,
        taskId,
        edit.before().version(),
        args,
        summary("Edit task", withoutLinks(edit.before().title()), changes),
        changes,
        List.of());
  }

  private Saved save(UUID user, McpArguments args) {
    UUID id = args.id("previewId", true);
    String summary = Objects.requireNonNullElse(args.text("summary"), "");
    return translated(() -> transaction.execute(status -> save(user, id, summary)));
  }

  private Saved save(UUID user, UUID id, String summary) {
    // The row lock makes a concurrent retry wait and then find the change already saved.
    var stored =
        db.sql(
                """
            SELECT tool, task_id, task_version, arguments, summary, expires_at, applied_at
            FROM assistant_previews WHERE id = ? AND user_id = ? FOR UPDATE
            """)
            .params(id, user)
            .query(
                (rs, row) ->
                    new Stored(
                        McpTool.named(rs.getString("tool")),
                        rs.getObject("task_id", UUID.class),
                        rs.getLong("task_version"),
                        rs.getString("arguments"),
                        rs.getString("summary"),
                        rs.getTimestamp("expires_at").toInstant(),
                        rs.getTimestamp("applied_at")))
            .optional()
            .orElseThrow(
                () -> new InvalidArgument("Unknown previewId. Preview the change again first"));
    // The client shows these arguments when it asks the user to allow the call, so the text there
    // has to be what will be saved.
    if (!comparable(summary).equals(comparable(stored.summary()))) {
      throw new InvalidArgument(
          "Nothing was saved. Copy the summary of the preview unchanged: " + stored.summary());
    }
    if (stored.appliedAt() != null) {
      return new Saved(true, true, stored.taskId(), stored.summary());
    }
    Instant now = clock.instant();
    if (!stored.expiresAt().isAfter(now)) {
      throw new InvalidArgument("Nothing was saved: the preview has expired. Preview again");
    }
    var args = new McpArguments(stored.tool(), json.readTree(stored.arguments()));
    if (stored.tool() == McpTool.PREVIEW_NEW_TASK) {
      tasks.create(user, newTask(id, args));
    } else {
      var before = current(user, stored.taskId());
      if (before.version() != stored.taskVersion()) {
        throw changedSincePreview();
      }
      apply(user, before, args);
    }
    db.sql("UPDATE assistant_previews SET applied_at = ? WHERE id = ?")
        .params(from(now), id)
        .update();
    return new Saved(true, false, stored.taskId(), stored.summary());
  }

  private static CreateTaskRequest newTask(UUID id, McpArguments args) {
    String title = args.line("title");
    if (title == null) {
      throw new InvalidArgument("Supply title as 1 to 200 characters");
    }
    return new CreateTaskRequest(
        id,
        title,
        args.paragraphs("notes"),
        args.taskField("projectId"),
        args.status(),
        args.line("nextStep"),
        null,
        args.day("dueOn"),
        args.minutes("focusMinutes", 180),
        args.minutes("estimateMinutes", 10_000),
        args.taskField("milestoneId"),
        null,
        null,
        args.line("waitingOn"),
        args.day("followUpOn"),
        newItems(args.lines("checklist")),
        args.ids("tagIds"));
  }

  private TaskResponse apply(UUID user, TaskResponse task, McpArguments args) {
    Set<String> clear = args.clear();
    String notes = args.paragraphs("notes");
    String addition = args.paragraphs("appendNotes");
    if (addition != null) {
      if (notes != null || clear.contains("notes")) {
        throw new InvalidArgument("Use either notes or appendNotes, not both");
      }
      notes =
          task.notes() == null || task.notes().isBlank()
              ? addition
              : task.notes() + "\n\n" + addition;
    } else {
      keepHidden("notes", task.notes(), notes != null || clear.contains("notes"));
    }
    keepHidden("title", task.title(), args.has("title"));
    keepHidden("nextStep", task.nextStep(), args.has("nextStep") || clear.contains("nextStep"));
    keepHidden("waitingOn", task.waitingOn(), args.has("waitingOn") || clear.contains("waitingOn"));
    return tasks.update(
        user,
        task.id(),
        Long.toString(task.version()),
        new UpdateTaskRequest(
            args.line("title"),
            patch("notes", notes, clear),
            patch("projectId", args.taskField("projectId"), clear),
            args.status(),
            patch("nextStep", args.line("nextStep"), clear),
            null,
            patch("dueOn", args.day("dueOn"), clear),
            patch("focusMinutes", args.minutes("focusMinutes", 180), clear),
            patch("estimateMinutes", args.minutes("estimateMinutes", 10_000), clear),
            patch("milestoneId", args.taskField("milestoneId"), clear),
            null,
            null,
            patch("waitingOn", args.line("waitingOn"), clear),
            patch("followUpOn", args.day("followUpOn"), clear),
            checklist(task.checklist(), args),
            args.has("tagIds") ? args.ids("tagIds") : null));
  }

  private static <T> PatchValue<T> patch(String field, T value, Set<String> clear) {
    return value == null && !clear.contains(field) ? null : new PatchValue<>(value);
  }

  private static void keepHidden(String field, String stored, boolean replaced) {
    if (replaced && McpText.hidesPart(stored)) {
      throw new InvalidArgument(
          "The current "
              + field
              + " holds a link or path you cannot see, and replacing it would delete that. "
              + ("notes".equals(field)
                  ? "Use appendNotes, or ask the user to edit it in FocusFlow"
                  : "Ask the user to edit it in FocusFlow"));
    }
  }

  private static List<ChecklistItem> checklist(List<ChecklistItem> items, McpArguments args) {
    var added = args.lines("addChecklistItems");
    var check = args.ids("checkItemIds");
    var uncheck = args.ids("uncheckItemIds");
    if (added.isEmpty() && check.isEmpty() && uncheck.isEmpty()) {
      return null;
    }
    var known = items.stream().map(ChecklistItem::id).collect(Collectors.toSet());
    if (!known.containsAll(check) || !known.containsAll(uncheck)) {
      throw new InvalidArgument("Use checklist item ids returned by get_task");
    }
    if (check.stream().anyMatch(uncheck::contains)) {
      throw new InvalidArgument("Either check or uncheck an item, not both");
    }
    if (items.size() + added.size() > McpArguments.ITEMS) {
      throw new InvalidArgument("A checklist holds at most " + McpArguments.ITEMS + " items");
    }
    var result = new ArrayList<ChecklistItem>();
    for (var item : items) {
      boolean done = check.contains(item.id()) || (item.done() && !uncheck.contains(item.id()));
      result.add(new ChecklistItem(item.id(), item.text(), done));
    }
    result.addAll(newItems(added));
    return result;
  }

  private static List<ChecklistItem> newItems(List<String> texts) {
    return texts.stream().map(text -> new ChecklistItem(UuidV7.generate(), text, false)).toList();
  }

  private TaskResponse current(UUID user, UUID id) {
    var task =
        tasks.readForAssistant(user, List.of(id)).stream()
            .map(TaskService.AssistantTask::task)
            .findFirst()
            .orElseThrow(() -> new ResourceNotFoundException("No such task"));
    // Forget this unlocked read. Otherwise the update would lock the row but check the version of
    // the cached copy, and overwrite an edit that landed in between.
    entities.clear();
    return task;
  }

  /** Runs the real change and rolls it back, so a preview passes the same checks as the save. */
  private <T> T dryRun(Supplier<T> change) {
    return translated(
        () ->
            transaction.execute(
                status -> {
                  status.setRollbackOnly();
                  return change.get();
                }));
  }

  private static <T> T translated(Supplier<T> change) {
    try {
      return change.get();
    } catch (ConflictException e) {
      throw changedSincePreview();
    } catch (ResourceNotFoundException e) {
      throw new InvalidArgument(
          "No such project".equals(e.getMessage())
              ? "Use a projectId returned by list_projects"
              : "Use a taskId returned by list_tasks");
    } catch (BusinessRuleException e) {
      throw new InvalidArgument(e.getMessage());
    }
  }

  private static InvalidArgument changedSincePreview() {
    return new InvalidArgument(
        "Nothing was saved: the task changed after the preview. Preview the edit again");
  }

  private List<Change> changes(
      UUID user, TaskResponse before, TaskResponse after, McpArguments args) {
    var changes = new ArrayList<Change>();
    compare(changes, "title", before, after, task -> withoutLinks(task.title()));
    compare(changes, "status", before, after, task -> task.status().name());
    var projectNames =
        projects.list(user).stream().collect(labels(row -> row.id(), row -> row.name()));
    compare(changes, "project", before, after, task -> name(projectNames, task.projectId()));
    if (after.milestoneId() != null || (before != null && before.milestoneId() != null)) {
      var titles =
          milestones.list(user, null, MilestoneState.ALL).stream()
              .collect(labels(row -> row.id(), row -> row.title()));
      compare(changes, "milestone", before, after, task -> name(titles, task.milestoneId()));
    }
    var tagNames = tags.list(user).stream().collect(labels(row -> row.id(), row -> row.name()));
    compare(
        changes,
        "tags",
        before,
        after,
        task ->
            task.tagIds().isEmpty()
                ? null
                : task.tagIds().stream()
                    .map(id -> name(tagNames, id))
                    .sorted()
                    .collect(Collectors.joining(", ")));
    compare(changes, "dueOn", before, after, task -> string(task.dueOn()));
    compare(changes, "nextStep", before, after, task -> withoutLinks(task.nextStep()));
    compare(changes, "focusMinutes", before, after, task -> string(task.focusMinutes()));
    compare(changes, "estimateMinutes", before, after, task -> string(task.estimateMinutes()));
    compare(changes, "waitingOn", before, after, task -> withoutLinks(task.waitingOn()));
    compare(changes, "followUpOn", before, after, task -> string(task.followUpOn()));
    if (args.has("appendNotes")) {
      changes.add(new Change("notes (added below)", null, args.paragraphs("appendNotes")));
    } else {
      compare(changes, "notes", before, after, task -> clipped(task.notes()));
    }
    checklistChanges(changes, before, after);
    return changes;
  }

  private static void compare(
      List<Change> changes,
      String field,
      TaskResponse before,
      TaskResponse after,
      Function<TaskResponse, String> read) {
    String old = before == null ? null : read.apply(before);
    String next = read.apply(after);
    if (!Objects.equals(old, next)) {
      changes.add(new Change(field, old, next));
    }
  }

  private static void checklistChanges(
      List<Change> changes, TaskResponse before, TaskResponse after) {
    var old =
        before == null
            ? Map.<UUID, ChecklistItem>of()
            : before.checklist().stream()
                .collect(Collectors.toMap(ChecklistItem::id, Function.identity()));
    for (var item : after.checklist()) {
      var previous = old.get(item.id());
      if (previous == null) {
        changes.add(new Change("checklist item", null, item.text()));
      } else if (!previous.done().equals(item.done())) {
        String text = withoutLinks(item.text());
        changes.add(new Change("checklist item", box(previous) + text, box(item) + text));
      }
    }
  }

  private static String box(ChecklistItem item) {
    return item.done() ? "[x] " : "[ ] ";
  }

  private static String name(Map<UUID, String> names, UUID id) {
    return id == null ? null : names.getOrDefault(id, id.toString());
  }

  /** Stored notes have no length limit, but a preview has to fit in one result. */
  private static String clipped(String notes) {
    return notes == null || notes.length() <= McpArguments.NOTES
        ? notes
        : notes.substring(0, McpArguments.NOTES) + "... (" + notes.length() + " characters)";
  }

  /**
   * Names by id. Names may repeat, so one that reads like another in the summary gets its id in
   * front: a move between the two would otherwise look like no change.
   */
  private static <T> Collector<T, ?, Map<UUID, String>> labels(
      Function<T, UUID> id, Function<T, String> name) {
    return Collectors.collectingAndThen(
        Collectors.toMap(id, row -> withoutLinks(name.apply(row))),
        names -> {
          var uses =
              names.values().stream()
                  .collect(Collectors.groupingBy(McpTaskWriter::brief, Collectors.counting()));
          names.replaceAll(
              (key, label) -> uses.get(brief(label)) > 1 ? "(id " + key + ") " + label : label);
          return names;
        });
  }

  private static String string(Object value) {
    return value == null ? null : value.toString();
  }

  private static String summary(String action, String title, List<Change> changes) {
    return action
        + " \""
        + brief(title)
        + "\": "
        + changes.stream()
            .filter(change -> !("title".equals(change.field()) && change.before() == null))
            .map(
                change ->
                    change.field()
                        + " "
                        + (change.before() == null ? "" : brief(change.before()) + " -> ")
                        + brief(change.after()))
            .collect(Collectors.joining("; "));
  }

  /** One line without invisible characters, so a value cannot disguise what the summary says. */
  private static String brief(String value) {
    if (value == null) {
      return "(empty)";
    }
    String line = value.replaceAll("[\\p{Cntrl}\\p{Cf}\\s]+", " ").strip();
    int length = line.codePointCount(0, line.length());
    return length <= SUMMARY_VALUE
        ? line
        : line.substring(0, line.offsetByCodePoints(0, SUMMARY_VALUE))
            + "... ("
            + length
            + " characters)";
  }

  private static String comparable(String summary) {
    return Normalizer.normalize(summary, Normalizer.Form.NFC).replaceAll("\\s+", " ").strip();
  }

  private Preview store(
      UUID user,
      UUID id,
      McpTool tool,
      UUID taskId,
      Long version,
      McpArguments args,
      String summary,
      List<Change> changes,
      List<String> warnings) {
    Instant now = clock.instant();
    Instant expires = now.plus(LIFETIME);
    db.sql(
            """
        INSERT INTO assistant_previews
          (id, user_id, tool, task_id, task_version, arguments, summary, created_at, expires_at)
        VALUES (?, ?, ?, ?, ?, CAST(? AS jsonb), ?, ?, ?)
        """)
        .param(id)
        .param(user)
        .param(tool.wireName())
        .param(taskId)
        .param(version)
        .param(json.writeValueAsString(args.json()))
        .param(summary)
        .param(from(now))
        .param(from(expires))
        .update();
    db.sql(
            """
        DELETE FROM assistant_previews WHERE user_id = ? AND applied_at IS NULL AND id IN (
          SELECT id FROM assistant_previews WHERE user_id = ? AND applied_at IS NULL
          ORDER BY created_at DESC, id DESC OFFSET ?)
        """)
        .params(user, user, OPEN_PREVIEWS)
        .update();
    return new Preview(
        id,
        summary,
        changes,
        warnings,
        expires.atZone(settings.get(user).zone()).toOffsetDateTime(),
        NEXT);
  }

  record Change(String field, String before, String after) {}

  record Preview(
      UUID previewId,
      String summary,
      List<Change> changes,
      List<String> warnings,
      OffsetDateTime expiresAt,
      String next) {}

  record Saved(boolean saved, boolean alreadySaved, UUID taskId, String summary) {}

  private record Stored(
      McpTool tool,
      UUID taskId,
      long taskVersion,
      String arguments,
      String summary,
      Instant expiresAt,
      Timestamp appliedAt) {}
}
