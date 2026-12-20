package dev.ysntrkc.focusflow.exception;

public class IncorrectCurrentPasswordException extends FocusFlowException {

  public IncorrectCurrentPasswordException(String message) {
    super(ErrorCode.CURRENT_PASSWORD_INCORRECT, message);
  }
}
