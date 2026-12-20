package dev.ysntrkc.focusflow.project;

import java.net.URI;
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
@RequestMapping(value = "/api/v1/projects", produces = MediaType.APPLICATION_JSON_VALUE)
@SecurityRequirement(name = "bearerAuth")
@RequiredArgsConstructor
class ProjectController {
  private final ProjectService projects;

  @GetMapping
  List<ProjectResponse> listProjects(@AuthenticationPrincipal CurrentUser principal) {
    return projects.list(CurrentUser.require(principal).userId());
  }

  @PostMapping
  @ResponseStatus(HttpStatus.CREATED)
  ResponseEntity<ProjectResponse> createProject(
      @AuthenticationPrincipal CurrentUser principal,
      @Valid @RequestBody CreateProjectRequest request) {
    ProjectResponse project = projects.create(CurrentUser.require(principal).userId(), request);
    return ResponseEntity.created(URI.create("/api/v1/projects/" + project.id())).body(project);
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
  ProjectResponse updateProject(
      @AuthenticationPrincipal CurrentUser principal,
      @PathVariable UUID id,
      @RequestHeader(HttpHeaders.IF_MATCH) String version,
      @Valid @RequestBody UpdateProjectRequest request) {
    return projects.update(CurrentUser.require(principal).userId(), id, version, request);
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
  @ApiResponse(
      responseCode = "422",
      description = "Project has active tasks or milestones",
      content =
          @Content(
              mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
              schema = @Schema(implementation = ApiProblem.class)))
  void deleteProject(
      @AuthenticationPrincipal CurrentUser principal,
      @PathVariable UUID id,
      @RequestHeader(HttpHeaders.IF_MATCH) String version) {
    projects.delete(CurrentUser.require(principal).userId(), id, version);
  }
}
