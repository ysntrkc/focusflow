package dev.ysntrkc.focusflow.task;

import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import jakarta.validation.Valid;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import dev.ysntrkc.focusflow.exception.ApiProblem;
import dev.ysntrkc.focusflow.exception.VersionConflictProblem;
import dev.ysntrkc.focusflow.security.CurrentUser;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import lombok.RequiredArgsConstructor;

@RestController
@RequestMapping(value = "/api/v1/tasks", produces = MediaType.APPLICATION_JSON_VALUE)
@SecurityRequirement(name = "bearerAuth")
@RequiredArgsConstructor
class TaskController {
  private final TaskService tasks;

  @GetMapping
  List<TaskResponse> listTasks(
      @AuthenticationPrincipal CurrentUser principal,
      @RequestParam(required = false) List<TaskStatus> status,
      @RequestParam(required = false) Instant since) {
    return tasks.list(CurrentUser.require(principal).userId(), status, since);
  }

  @PostMapping
  @ResponseStatus(HttpStatus.CREATED)
  @ApiResponse(responseCode = "201", description = "Created resource", useReturnTypeSchema = true)
  @ApiResponse(
      responseCode = "422",
      description = "Invalid tag or milestone ids",
      content =
          @Content(
              mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
              schema = @Schema(implementation = ApiProblem.class)))
  ResponseEntity<TaskResponse> createTask(
      @AuthenticationPrincipal CurrentUser principal,
      @Valid @RequestBody CreateTaskRequest request) {
    TaskResponse task = tasks.create(CurrentUser.require(principal).userId(), request);
    return ResponseEntity.created(URI.create("/api/v1/tasks/" + task.id())).body(task);
  }

  @PatchMapping("/{id}")
  @ApiResponse(responseCode = "200", description = "Updated resource", useReturnTypeSchema = true)
  @ApiResponse(
      responseCode = "404",
      description = "Resource not found",
      content =
          @Content(
              mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
              schema = @Schema(implementation = ApiProblem.class)))
  @ApiResponse(
      responseCode = "409",
      description = "Version conflict",
      content =
          @Content(
              mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
              schema = @Schema(implementation = VersionConflictProblem.class)))
  @ApiResponse(
      responseCode = "422",
      description = "Invalid tag or milestone ids",
      content =
          @Content(
              mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
              schema = @Schema(implementation = ApiProblem.class)))
  TaskResponse updateTask(
      @AuthenticationPrincipal CurrentUser principal,
      @PathVariable UUID id,
      @RequestHeader(HttpHeaders.IF_MATCH) String version,
      @Valid @RequestBody UpdateTaskRequest request) {
    return tasks.update(CurrentUser.require(principal).userId(), id, version, request);
  }

  @DeleteMapping("/{id}")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  @ApiResponse(
      responseCode = "404",
      description = "Resource not found",
      content =
          @Content(
              mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
              schema = @Schema(implementation = ApiProblem.class)))
  @ApiResponse(
      responseCode = "409",
      description = "Version conflict",
      content =
          @Content(
              mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
              schema = @Schema(implementation = VersionConflictProblem.class)))
  void deleteTask(
      @AuthenticationPrincipal CurrentUser principal,
      @PathVariable UUID id,
      @RequestHeader(HttpHeaders.IF_MATCH) String version) {
    tasks.delete(CurrentUser.require(principal).userId(), id, version);
  }
}
