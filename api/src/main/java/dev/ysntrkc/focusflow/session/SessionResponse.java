package dev.ysntrkc.focusflow.session;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import dev.ysntrkc.focusflow.timer.TimerMode;
import io.swagger.v3.oas.annotations.media.Schema;

record SessionResponse(
    UUID id,
    Instant startedAt,
    Instant endedAt,
    SessionOutcome outcome,
    TimerMode mode,
    @Schema(
            implementation = String.class,
            types = {"string", "null"})
        String intent,
    @Schema(
            implementation = String.class,
            types = {"string", "null"})
        String resumeNote,
    @Schema(
            implementation = String.class,
            types = {"string", "null"})
        String returnLink,
    @Schema(
            implementation = Integer.class,
            types = {"integer", "null"},
            minimum = "1",
            maximum = "5")
        Integer rating,
    @Schema(
            implementation = Integer.class,
            types = {"integer", "null"},
            minimum = "0",
            maximum = "99")
        Integer distractions,
    @Schema(
            implementation = Instant.class,
            types = {"string", "null"})
        Instant attendedUntil,
    boolean overlaps,
    SessionSource source,
    long focusedSeconds,
    List<SegmentResponse> segments,
    long version) {

  static SessionResponse from(FocusSession session) {
    List<SegmentResponse> segments = session.segmentResponses();
    return new SessionResponse(
        session.getId().id(),
        session.getStartedAt(),
        session.getEndedAt(),
        session.getOutcome(),
        session.getMode(),
        session.getIntent(),
        session.getResumeNote(),
        session.getReturnLink(),
        session.getRating(),
        session.getDistractions(),
        session.getAttendedUntil(),
        session.isOverlaps(),
        session.getSource(),
        session.isOverlaps() ? 0 : SegmentResponse.totalDuration(segments).toSeconds(),
        segments,
        session.getVersion());
  }
}
