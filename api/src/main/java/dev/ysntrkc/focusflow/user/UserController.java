package dev.ysntrkc.focusflow.user;

import jakarta.validation.Valid;

import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import dev.ysntrkc.focusflow.security.CurrentUser;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import lombok.RequiredArgsConstructor;

@RestController
@RequestMapping(value = "/api/v1/users/me", produces = MediaType.APPLICATION_JSON_VALUE)
@SecurityRequirement(name = "bearerAuth")
@RequiredArgsConstructor
class UserController {
  private final UserService users;

  @GetMapping
  UserResponse me(@AuthenticationPrincipal CurrentUser principal) {
    return users.profile(CurrentUser.require(principal).userId());
  }

  @PatchMapping
  UserResponse updateMe(
      @AuthenticationPrincipal CurrentUser principal,
      @Valid @RequestBody UpdateProfileRequest request) {
    return users.updateProfile(CurrentUser.require(principal).userId(), request);
  }

  @PostMapping("/password")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  void changePassword(
      @AuthenticationPrincipal CurrentUser principal,
      @Valid @RequestBody ChangePasswordRequest request) {
    CurrentUser user = CurrentUser.require(principal);
    users.changePassword(user.userId(), user.familyId(), request);
  }
}
