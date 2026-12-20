package dev.ysntrkc.focusflow.milestone;

import dev.ysntrkc.focusflow.exception.FieldViolationException;

public enum MilestoneState {
  OPEN,
  ALL;

  public static MilestoneState parse(String raw) {
    if (raw == null || "open".equals(raw)) {
      return OPEN;
    }
    if ("all".equals(raw)) {
      return ALL;
    }
    throw new FieldViolationException("state", "must be open or all");
  }
}
