package dev.ysntrkc.focusflow.exception;

public class FlowDurationException extends BusinessRuleException {
  public FlowDurationException(String detail) {
    super(ErrorCode.FLOW_DURATION, detail);
  }
}
