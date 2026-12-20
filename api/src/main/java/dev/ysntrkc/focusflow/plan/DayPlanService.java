package dev.ysntrkc.focusflow.plan;

import java.time.Clock;
import java.time.LocalDate;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import dev.ysntrkc.focusflow.common.UuidV7;
import dev.ysntrkc.focusflow.exception.BusinessRuleException;
import dev.ysntrkc.focusflow.exception.UnauthenticatedException;
import dev.ysntrkc.focusflow.task.TaskReferences;
import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class DayPlanService {
  private final DayPlanRepository plans;
  private final TaskReferences tasks;
  private final Clock clock;

  @Transactional(readOnly = true)
  public DayPlanResponse get(UUID userId, LocalDate date) {
    return new DayPlanResponse(date, plans.findActiveTaskIds(userId, date));
  }

  @Transactional
  public DayPlanResponse replace(UUID userId, LocalDate date, List<UUID> taskIds) {
    if (plans.lockOwner(userId) == null) {
      throw new UnauthenticatedException("Authentication is required");
    }
    var ids = new HashSet<>(taskIds);
    if (ids.size() != taskIds.size() || !tasks.lockAllActiveForShare(userId, ids)) {
      throw new BusinessRuleException(
          "A day plan must contain distinct active tasks belonging to you");
    }
    var existing =
        plans.findByUserIdAndDate(userId, date).stream()
            .collect(Collectors.toMap(DayPlanItem::getTaskId, Function.identity()));
    for (int position = 0; position < taskIds.size(); position++) {
      UUID taskId = taskIds.get(position);
      DayPlanItem item = existing.remove(taskId);
      if (item == null) {
        insert(userId, date, taskId, position);
      } else {
        item.placeAt(position);
      }
    }
    var at = clock.instant();
    existing.values().stream()
        .filter(item -> item.getDeletedAt() == null)
        .forEach(item -> item.delete(at));
    return new DayPlanResponse(date, taskIds);
  }

  private void insert(UUID userId, LocalDate date, UUID taskId, int position) {
    var item = new DayPlanItem();
    item.setId(UuidV7.generate());
    item.setUserId(userId);
    item.setDate(date);
    item.setTaskId(taskId);
    item.setPosition(position);
    plans.save(item);
  }
}
