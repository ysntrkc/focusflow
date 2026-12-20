package dev.ysntrkc.focusflow.task;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import dev.ysntrkc.focusflow.common.UuidV7;
import dev.ysntrkc.focusflow.milestone.MilestoneReferences;
import dev.ysntrkc.focusflow.project.ProjectReferences;
import dev.ysntrkc.focusflow.session.FocusedTime;
import dev.ysntrkc.focusflow.tag.TagReferences;

@ExtendWith(MockitoExtension.class)
class TaskServiceTest {
  @Mock private TaskRepository tasks;
  @Mock private ProjectReferences projects;
  @Mock private MilestoneReferences milestones;
  @Mock private TagReferences tags;
  @Mock private FocusedTime focusedTime;

  @Test
  void should_fetchTotalsInOneGroupedQuery_when_listingMultipleTasks() {
    // Given
    UUID user = UuidV7.generate();
    var first = task("Draft");
    var second = task("Review");
    var taskIds = List.of(first.getId(), second.getId());
    var statuses = List.of(TaskStatus.INBOX, TaskStatus.TODO, TaskStatus.DOING, TaskStatus.WAITING);
    given(tasks.findByUserIdAndStatusInAndDeletedAtIsNullOrderByCreatedAtAscIdAsc(user, statuses))
        .willReturn(List.of(first, second));
    given(focusedTime.byTask(user, taskIds)).willReturn(Map.of(first.getId(), 75L));

    // When
    var response =
        new TaskService(
                tasks,
                projects,
                milestones,
                tags,
                focusedTime,
                Clock.fixed(Instant.EPOCH, ZoneOffset.UTC))
            .list(user, null, null);

    // Then
    assertThat(response).extracting(TaskResponse::focusedSeconds).containsExactly(75L, 0L);
    then(focusedTime).should().byTask(user, taskIds);
  }

  private static Task task(String title) {
    var task = new Task();
    task.setId(UuidV7.generate());
    task.setTitle(title);
    return task;
  }
}
