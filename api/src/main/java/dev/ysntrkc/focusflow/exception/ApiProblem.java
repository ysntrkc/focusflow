package dev.ysntrkc.focusflow.exception;

import java.net.URI;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(requiredProperties = {"type", "title", "status", "detail", "instance", "code", "traceId"})
public record ApiProblem(
    URI type, String title, int status, String detail, URI instance, String code, String traceId) {}
