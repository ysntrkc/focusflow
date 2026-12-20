package dev.ysntrkc.focusflow.exception;

public class BusinessRuleException extends FocusFlowException {

  public BusinessRuleException(String message) {
    this(ErrorCode.BUSINESS_RULE_VIOLATION, message);
  }

  BusinessRuleException(ErrorCode code, String message) {
    super(code, message);
  }
}
