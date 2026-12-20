package dev.ysntrkc.focusflow.week;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import dev.ysntrkc.focusflow.task.WeekTasks.DoneTask;
import dev.ysntrkc.focusflow.task.WeekTasks.ResumeNote;
import dev.ysntrkc.focusflow.task.WeekTasks.WaitingTask;
import io.swagger.v3.oas.annotations.media.Schema;

public record WeekResponse(
    LocalDate weekStart,
    long focusedSeconds,
    int goalSeconds,
    List<Day> days,
    List<ProjectTime> byProject,
    List<TagTime> byTag,
    List<DoneTask> tasksDone,
    List<WaitingTask> waitingOn,
    List<ResumeNote> resumeNotes,
    List<ProjectWords> wordCounts,
    String markdown) {

  public record Day(LocalDate date, long focusedSeconds) {}

  public record ProjectTime(
      @Schema(
              implementation = UUID.class,
              types = {"string", "null"})
          UUID projectId,
      String name,
      long seconds) {}

  public record TagTime(UUID tagId, String name, long seconds) {}

  public record ProjectWords(
      UUID projectId, String name, int latestWords, int delta, boolean fromFirst) {}
}
