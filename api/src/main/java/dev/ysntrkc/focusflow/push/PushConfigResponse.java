package dev.ysntrkc.focusflow.push;

import io.swagger.v3.oas.annotations.media.Schema;

/** What the Android app needs to reach the Firebase project; none of it is secret. */
@Schema(requiredProperties = {"projectId", "applicationId", "apiKey", "senderId"})
public record PushConfigResponse(
    String projectId, String applicationId, String apiKey, String senderId) {}
