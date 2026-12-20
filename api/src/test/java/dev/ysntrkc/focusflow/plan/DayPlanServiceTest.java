package dev.ysntrkc.focusflow.plan;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.never;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import dev.ysntrkc.focusflow.common.UuidV7;
import dev.ysntrkc.focusflow.exception.BusinessRuleException;
import dev.ysntrkc.focusflow.task.TaskReferences;

@ExtendWith(MockitoExtension.class)
class DayPlanServiceTest {
  @Mock private DayPlanRepository plans;
  @Mock private TaskReferences tasks;

  @Test
  void should_preserveTheExistingList_when_aSubmittedTaskIsForeign() {
    // Given
    var user = UuidV7.generate();
    var task = UuidV7.generate();
    var date = LocalDate.parse("2026-12-15");
    given(plans.lockOwner(user)).willReturn(user);
    given(tasks.lockAllActiveForShare(user, Set.of(task))).willReturn(false);
    var service = new DayPlanService(plans, tasks, Clock.fixed(Instant.EPOCH, ZoneOffset.UTC));

    // When / Then
    assertThatThrownBy(() -> service.replace(user, date, List.of(task)))
        .isInstanceOf(BusinessRuleException.class);
    then(plans).should(never()).findByUserIdAndDate(user, date);
  }
}
