package dev.ysntrkc.focusflow.exception;

public class FlowExtendException extends BusinessRuleException {
  public FlowExtendException(String detail) {
    super(ErrorCode.FLOW_EXTEND, detail);
  }
}
