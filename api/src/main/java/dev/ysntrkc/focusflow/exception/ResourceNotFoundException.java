package dev.ysntrkc.focusflow.exception;

public class ResourceNotFoundException extends FocusFlowException {

  public ResourceNotFoundException(String message) {
    super(ErrorCode.RESOURCE_NOT_FOUND, message);
  }
}
