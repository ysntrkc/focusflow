package dev.ysntrkc.focusflow.exception;

public class SegmentLimitException extends BusinessRuleException {
  public SegmentLimitException(String detail) {
    super(ErrorCode.SEGMENT_LIMIT, detail);
  }
}
