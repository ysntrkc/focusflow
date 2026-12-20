package dev.ysntrkc.focusflow.exception;

public class UnauthenticatedException extends FocusFlowException {

  public UnauthenticatedException(String message) {
    super(ErrorCode.UNAUTHENTICATED, message);
  }
}
