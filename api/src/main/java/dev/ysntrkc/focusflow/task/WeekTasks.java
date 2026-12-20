package dev.ysntrkc.focusflow.task;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.stereotype.Component;

import dev.ysntrkc.focusflow.session.FocusedTime;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.RequiredArgsConstructor;

@Component
@RequiredArgsConstructor
public class WeekTasks {
  private final TaskRepository tasks;
  private final FocusedTime focusedTime;

  public Map<UUID, Details> details(UUID userId, Collection<UUID> ids) {
    return tasks.findByUserIdAndIdIn(userId, ids).stream()
        .collect(Collectors.toMap(Task::getId, Details::from));
  }

  public List<DoneTask> done(UUID userId, Instant from, Instant to) {
    List<Task> rows =
        tasks
            .findByUserIdAndStatusAndCompletedAtGreaterThanEqualAndCompletedAtLessThanAndDeletedAtIsNullOrderByCompletedAtAscIdAsc(
                userId, TaskStatus.DONE, from, to);
    Map<UUID, Long> focused = focusedTime.byTask(userId, rows.stream().map(Task::getId).toList());
    return rows.stream()
        .map(
            task ->
                new DoneTask(
                    task.getId(),
                    task.getTitle(),
                    task.getCompletedAt(),
                    task.getEstimateMinutes(),
                    focused.getOrDefault(task.getId(), 0L)))
        .toList();
  }

  public List<WaitingTask> waiting(UUID userId) {
    return tasks
        .findByUserIdAndStatusAndDeletedAtIsNullOrderByCreatedAtAscIdAsc(userId, TaskStatus.WAITING)
        .stream()
        .map(
            task ->
                new WaitingTask(
                    task.getId(), task.getTitle(), task.getWaitingOn(), task.getFollowUpOn()))
        .toList();
  }

  public record Details(
      UUID projectId, Set<UUID> tagIds, boolean active, Instant updatedAt, ResumeNote note) {
    private static Details from(Task task) {
      return new Details(
          task.getProjectId(),
          Set.copyOf(task.getTagIds()),
          task.getDeletedAt() == null,
          task.getUpdatedAt(),
          new ResumeNote(
              task.getId(), task.getTitle(), task.getResumeNote(), task.getReturnLink()));
    }
  }

  public record DoneTask(
      UUID id,
      String title,
      Instant completedAt,
      @Schema(
              implementation = Integer.class,
              types = {"integer", "null"})
          Integer estimateMinutes,
      long focusedSeconds) {}

  public record WaitingTask(
      UUID id,
      String title,
      @Schema(
              implementation = String.class,
              types = {"string", "null"})
          String waitingOn,
      @Schema(
              implementation = LocalDate.class,
              types = {"string", "null"})
          LocalDate followUpOn) {}

  public record ResumeNote(
      UUID taskId,
      String title,
      @Schema(
              implementation = String.class,
              types = {"string", "null"})
          String resumeNote,
      @Schema(
              implementation = String.class,
              types = {"string", "null"})
          String returnLink) {}
}
