package dev.ysntrkc.focusflow.auth;

import com.fasterxml.jackson.annotation.JsonInclude;

import dev.ysntrkc.focusflow.user.UserResponse;
import io.swagger.v3.oas.annotations.media.Schema;

@Schema(requiredProperties = {"accessToken", "expiresIn", "user"})
record TokenPairResponse(
    String accessToken,
    @JsonInclude(JsonInclude.Include.NON_NULL)
        @Schema(description = "Returned only when X-Refresh-Transport is body")
        String refreshToken,
    @Schema(description = "Access token lifetime in seconds") long expiresIn,
    UserResponse user) {

  TokenPairResponse withoutRefreshToken() {
    return new TokenPairResponse(accessToken, null, expiresIn, user);
  }
}
