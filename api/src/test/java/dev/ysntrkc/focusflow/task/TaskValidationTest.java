package dev.ysntrkc.focusflow.task;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import dev.ysntrkc.focusflow.common.PatchValue;
import dev.ysntrkc.focusflow.exception.FieldViolationException;

class TaskValidationTest {
  @Test
  void should_rejectDuplicateChecklistIds_when_replacingTheChecklist() {
    var id = UUID.randomUUID();
    var first = new ChecklistItem(id, "Read", false);
    var second = new ChecklistItem(id, "Write", true);

    assertThatThrownBy(() -> ChecklistItem.validated(List.of(first, second)))
        .isInstanceOf(FieldViolationException.class);
    assertThat(ChecklistItem.validated(List.of(second))).containsExactly(second);
  }

  @Test
  void should_limitWaitingOn_when_patchingTheField() {
    assertThatThrownBy(() -> patchWaitingOn("a".repeat(201)).validatePatchValues())
        .isInstanceOf(FieldViolationException.class);
    patchWaitingOn("a".repeat(200)).validatePatchValues();
    patchWaitingOn(null).validatePatchValues();
  }

  @Test
  void should_limitEstimateMinutes_when_patchingTheField() {
    assertThatThrownBy(() -> patchEstimateMinutes(0).validatePatchValues())
        .isInstanceOf(FieldViolationException.class);
    assertThatThrownBy(() -> patchEstimateMinutes(10001).validatePatchValues())
        .isInstanceOf(FieldViolationException.class);
    patchEstimateMinutes(1).validatePatchValues();
    patchEstimateMinutes(10000).validatePatchValues();
    patchEstimateMinutes(null).validatePatchValues();
  }

  private UpdateTaskRequest patchWaitingOn(String value) {
    return new UpdateTaskRequest(
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        new PatchValue<>(value),
        null,
        null,
        null);
  }

  private UpdateTaskRequest patchEstimateMinutes(Integer value) {
    return new UpdateTaskRequest(
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        new PatchValue<>(value),
        null,
        null,
        null,
        null,
        null,
        null,
        null);
  }
}
