package dev.ysntrkc.focusflow.session;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import jakarta.validation.constraints.NotNull;

import io.swagger.v3.oas.annotations.media.Schema;

public record SegmentResponse(
    @Schema(
            implementation = UUID.class,
            types = {"string", "null"})
        UUID taskId,
    @NotNull Instant startedAt,
    @NotNull Instant endedAt) {
  public static boolean orderedWithin(List<SegmentResponse> segments, Instant start, Instant end) {
    if (segments == null || end == null || start == null || end.isBefore(start)) {
      return false;
    }
    Instant previousEnd = start;
    for (var segment : segments) {
      if (segment == null
          || segment.startedAt() == null
          || segment.endedAt() == null
          || segment.startedAt().isBefore(previousEnd)
          || segment.endedAt().isBefore(segment.startedAt())
          || segment.endedAt().isAfter(end)) {
        return false;
      }
      previousEnd = segment.endedAt();
    }
    return true;
  }

  public boolean intersects(SegmentResponse other) {
    return startedAt.isBefore(endedAt)
        && other.startedAt.isBefore(other.endedAt)
        && startedAt.isBefore(other.endedAt)
        && other.startedAt.isBefore(endedAt);
  }

  public List<SegmentResponse> subtract(SegmentResponse range) {
    if (!intersects(range)) {
      return List.of(this);
    }
    var kept = new ArrayList<SegmentResponse>(2);
    if (startedAt.isBefore(range.startedAt())) {
      kept.add(new SegmentResponse(taskId, startedAt, range.startedAt()));
    }
    if (range.endedAt().isBefore(endedAt)) {
      kept.add(new SegmentResponse(taskId, range.endedAt(), endedAt));
    }
    return kept;
  }

  public record Subtraction(List<SegmentResponse> segments, Duration removed) {}

  public static Subtraction subtract(List<SegmentResponse> segments, Instant from, Instant to) {
    if (from == null || to == null || !from.isBefore(to)) {
      return new Subtraction(List.copyOf(segments), Duration.ZERO);
    }
    var range = new SegmentResponse(null, from, to);
    var kept = new ArrayList<SegmentResponse>(segments.size() + 1);
    Duration removed = Duration.ZERO;
    for (var segment : segments) {
      if (!segment.startedAt().isBefore(segment.endedAt())) {
        continue;
      }
      if (!segment.intersects(range)) {
        kept.add(segment);
        continue;
      }
      Instant overlapStart = segment.startedAt().isAfter(from) ? segment.startedAt() : from;
      Instant overlapEnd = segment.endedAt().isBefore(to) ? segment.endedAt() : to;
      removed = removed.plus(Duration.between(overlapStart, overlapEnd));
      kept.addAll(segment.subtract(range));
    }
    return new Subtraction(List.copyOf(kept), removed);
  }

  public SegmentResponse withTask(UUID task) {
    return new SegmentResponse(task, startedAt, endedAt);
  }

  public static Duration totalDuration(List<SegmentResponse> segments) {
    return segments.stream()
        .map(segment -> Duration.between(segment.startedAt(), segment.endedAt()))
        .reduce(Duration.ZERO, Duration::plus);
  }
}
