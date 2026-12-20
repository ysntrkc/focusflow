package dev.ysntrkc.focusflow.exception;

abstract class FocusFlowException extends RuntimeException {

  private final transient ErrorCode errorCode;

  protected FocusFlowException(ErrorCode errorCode, String message) {
    super(message);
    this.errorCode = errorCode;
  }

  ErrorCode errorCode() {
    return errorCode;
  }

  public String code() {
    return errorCode.name();
  }
}
