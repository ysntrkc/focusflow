package dev.ysntrkc.focusflow.session;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.JoinColumns;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

@Entity
@Table(name = "session_segments")
class SessionSegment {
  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  private Long id;

  @ManyToOne(fetch = FetchType.LAZY, optional = false)
  @JoinColumns({
    @JoinColumn(name = "user_id", referencedColumnName = "user_id"),
    @JoinColumn(name = "session_id", referencedColumnName = "id")
  })
  private FocusSession session;

  private int position;
  private UUID taskId;
  private Instant startedAt;
  private Instant endedAt;

  protected SessionSegment() {}

  SessionSegment(FocusSession session, int position, SegmentResponse segment) {
    this.session = session;
    this.position = position;
    replace(segment);
  }

  void replace(SegmentResponse segment) {
    taskId = segment.taskId();
    startedAt = segment.startedAt();
    endedAt = segment.endedAt();
  }

  SegmentResponse response() {
    return new SegmentResponse(taskId, startedAt, endedAt);
  }
}
