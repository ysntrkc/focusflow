package dev.ysntrkc.focusflow.exception;

public class OfflineSyncRejectedException extends FocusFlowException {
  public OfflineSyncRejectedException(String detail) {
    super(ErrorCode.OFFLINE_SYNC_REJECTED, detail);
  }
}
