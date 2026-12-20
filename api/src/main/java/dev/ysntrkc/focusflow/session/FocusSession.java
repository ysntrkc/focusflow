package dev.ysntrkc.focusflow.session;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderBy;
import jakarta.persistence.PostLoad;
import jakarta.persistence.PostPersist;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;

import org.springframework.data.domain.Persistable;

import dev.ysntrkc.focusflow.timer.TimerMode;
import dev.ysntrkc.focusflow.timer.TimerPhase;
import lombok.Getter;
import lombok.Setter;

@Entity
@Table(name = "focus_sessions")
@Getter
class FocusSession implements Persistable<SessionKey> {
  @EmbeddedId private SessionKey id;
  @Transient private boolean isNew = true;
  private Instant startedAt;
  private Instant endedAt;

  @Enumerated(EnumType.STRING)
  private SessionOutcome outcome;

  @Enumerated(EnumType.STRING)
  private TimerPhase phase = TimerPhase.FOCUS;

  @Enumerated(EnumType.STRING)
  private TimerMode mode = TimerMode.TIMED;

  @Enumerated(EnumType.STRING)
  private SessionSource source;

  private Instant attendedUntil;
  private Instant editedAt;
  private boolean confirmed;

  @Column(name = "\"overlaps\"")
  private boolean overlaps;

  @Setter private String intent;
  @Setter private String resumeNote;
  @Setter private String returnLink;
  @Setter private Integer rating;
  @Setter private Integer distractions;
  private long version;
  private Instant deletedAt;
  private Instant createdAt;
  private Instant updatedAt;

  @OneToMany(mappedBy = "session", cascade = CascadeType.PERSIST, orphanRemoval = true)
  @OrderBy("position ASC")
  private List<SessionSegment> segments = new ArrayList<>();

  protected FocusSession() {}

  FocusSession(
      SessionKey id,
      Instant startedAt,
      Instant endedAt,
      SessionOutcome outcome,
      String intent,
      List<SegmentResponse> segments,
      Instant at,
      SessionSource source,
      Instant attendedUntil,
      boolean overlaps) {
    this(
        id,
        startedAt,
        endedAt,
        outcome,
        TimerMode.TIMED,
        intent,
        segments,
        at,
        source,
        attendedUntil,
        overlaps,
        0);
  }

  FocusSession(
      SessionKey id,
      Instant startedAt,
      Instant endedAt,
      SessionOutcome outcome,
      TimerMode mode,
      String intent,
      List<SegmentResponse> segments,
      Instant at,
      SessionSource source,
      Instant attendedUntil,
      boolean overlaps,
      long version) {
    this.id = id;
    this.startedAt = startedAt;
    this.endedAt = endedAt;
    this.outcome = outcome;
    this.mode = mode == null ? TimerMode.TIMED : mode;
    this.intent = intent;
    this.source = source;
    this.attendedUntil = attendedUntil;
    this.overlaps = overlaps;
    this.version = version;
    confirmed = attendedUntil == null;
    createdAt = at;
    updatedAt = at;
    replaceSegments(segments);
  }

  @PostLoad
  @PostPersist
  void markNotNew() {
    isNew = false;
  }

  List<SegmentResponse> segmentResponses() {
    return segments.stream().map(SessionSegment::response).toList();
  }

  void trim(List<SegmentResponse> kept, Instant end) {
    endedAt = end;
    replaceSegments(kept);
  }

  void exclude(List<SegmentResponse> kept) {
    replaceSegments(kept);
  }

  void clearAttendanceCutoff() {
    attendedUntil = null;
    confirmed = true;
  }

  void keep(List<SegmentResponse> kept) {
    overlaps = false;
    replaceSegments(kept);
  }

  private void replaceSegments(List<SegmentResponse> replacement) {
    for (int position = 0; position < replacement.size(); position++) {
      if (position < segments.size()) {
        segments.get(position).replace(replacement.get(position));
      } else {
        segments.add(new SessionSegment(this, position, replacement.get(position)));
      }
    }
    segments.subList(replacement.size(), segments.size()).clear();
  }

  void markEditedAndDelete(Instant at) {
    deletedAt = at;
    edited(at);
  }

  void edited(Instant at) {
    editedAt = at;
    advanceVersion(at);
  }

  private void advanceVersion(Instant at) {
    version++;
    updatedAt = at;
  }

  void delete(Instant at) {
    deletedAt = at;
    advanceVersion(at);
  }
}
