package dev.ysntrkc.focusflow.timer;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import dev.ysntrkc.focusflow.exception.OfflineSyncRejectedException;
import dev.ysntrkc.focusflow.session.CompletedSessions;
import dev.ysntrkc.focusflow.session.SegmentResponse;
import dev.ysntrkc.focusflow.session.SessionChanged;
import dev.ysntrkc.focusflow.session.SessionSource;
import dev.ysntrkc.focusflow.task.TaskReferences;
import dev.ysntrkc.focusflow.timer.OfflineSyncRequest.LiveState;
import dev.ysntrkc.focusflow.timer.OfflineSyncRequest.OfflineOutcome;
import dev.ysntrkc.focusflow.timer.OfflineSyncRequest.OfflineSession;
import dev.ysntrkc.focusflow.timer.OfflineSyncResponse.Result;
import dev.ysntrkc.focusflow.timer.TimerRepository.AppliedCommand;
import dev.ysntrkc.focusflow.timer.TimerRepository.ReceiptKind;
import dev.ysntrkc.focusflow.timer.TimerState.ActiveSession;
import lombok.RequiredArgsConstructor;
import tools.jackson.databind.ObjectMapper;

@Service
@RequiredArgsConstructor
class OfflineSyncService {
  private static final UUID OFFLINE_NAMESPACE =
      UUID.fromString("37d7cd09-4d34-591f-a129-ae642e64b2b5");
  private final TimerService timer;
  private final TimerRepository timers;
  private final CompletedSessions sessions;
  private final TaskReferences tasks;
  private final ObjectMapper mapper;
  private final ApplicationEventPublisher events;

  @Transactional
  public OfflineSyncResponse sync(UUID userId, OfflineSyncRequest request) {
    TimerRow row = timer.lockOrCreate(userId);
    Instant now = timer.now();
    request.validateEnvelope(row.getVersion());
    var receipt = timers.receiptKind(userId, request.syncId());
    if (receipt.isPresent() && receipt.get() != ReceiptKind.OFFLINE_SYNC) {
      throw new OfflineSyncRejectedException("The sync id belongs to a timer command");
    }
    UUID[] appliedIds = request.appliedCommandIds().toArray(UUID[]::new);
    if (appliedIds.length > 0 && timers.hasSyncReceipt(userId, appliedIds)) {
      throw new OfflineSyncRejectedException("An applied command id belongs to an offline sync");
    }
    if (receipt.isPresent()) {
      return new OfflineSyncResponse(
          timer.expire(userId, row, now).snapshot(now), Result.ALREADY_APPLIED);
    }
    Set<UUID> applied = Set.copyOf(request.appliedCommandIds());
    var commands = timers.recentCommands(userId);
    Instant lastCommandAt =
        commands.stream()
            .filter(
                command ->
                    command.getVersion() <= request.baseVersion()
                        || applied.contains(command.getId()))
            .map(AppliedCommand::getAppliedAt)
            .max(Comparator.naturalOrder())
            .orElse(null);
    request.validatePayload(now, lastCommandAt);
    var beforeExpiry = row.state(mapper);
    var expiry = timer.expireState(userId, row, beforeExpiry, now, SessionSource.LIVE);
    var current = expiry.state();

    UUID expiredId = request.baseVersion() < current.version() ? row.getExpiredSessionId() : null;
    boolean missingModeForServerFlow =
        isMissingModeForServerFlow(userId, beforeExpiry, expiredId, request);
    boolean adopt =
        !missingModeForServerFlow
            && canAdopt(request.baseVersion(), row.getUserChangedVersion(), commands, applied)
            && (expiredId == null || sessions.isUnedited(userId, expiredId));
    var deviceSessions = new ArrayList<>(request.sessions());
    if (!adopt) {
      finishSeparately(request.live(), request.deviceNow(), deviceSessions);
    }
    var activeTasks = lockTasks(userId, deviceSessions, adopt ? request.live() : null);
    TimerState state;
    if (adopt) {
      var alreadyStored =
          commands.stream()
              .filter(
                  command ->
                      command.getVersion() > request.baseVersion()
                          && applied.contains(command.getId()))
              .map(AppliedCommand::getStoredSessionId)
              .filter(Objects::nonNull)
              .collect(Collectors.toSet());
      state =
          adopt(
              userId,
              row,
              current,
              beforeExpiry,
              request,
              deviceSessions,
              expiredId,
              alreadyStored,
              activeTasks,
              now);
      if (appliedIds.length > 0) {
        timers.recordConsumed(userId, appliedIds, now, state.version());
      }
    } else {
      UUID liveId = current.active() == null ? null : current.active().id();
      for (var session : deviceSessions) {
        UUID id =
            session.id().equals(liveId) || sessions.exists(userId, session.id())
                ? offlineCopyId(request.syncId(), session.id())
                : session.id();
        store(userId, id, session, activeTasks, now, true, 0);
        events.publishEvent(new SessionChanged(userId, id));
      }
      state = current;
      timer.publishExpiry(userId, beforeExpiry, expiry, now);
    }
    timers.recordSync(userId, request.syncId(), now, state.version());
    return new OfflineSyncResponse(
        state.snapshot(now), adopt ? Result.ADOPTED : Result.STORED_SEPARATELY);
  }

  private boolean isMissingModeForServerFlow(
      UUID userId, TimerState beforeExpiry, UUID expiredId, OfflineSyncRequest request) {
    var serverFlowIds = new HashSet<UUID>();
    if (beforeExpiry.active() != null && beforeExpiry.mode() == TimerMode.FLOW) {
      serverFlowIds.add(beforeExpiry.active().id());
    }
    if (expiredId != null && sessions.isFlow(userId, expiredId)) {
      serverFlowIds.add(expiredId);
    }
    if (serverFlowIds.isEmpty()) {
      return false;
    }
    if (request.live().sessionId() != null
        && serverFlowIds.contains(request.live().sessionId())
        && request.live().mode() == null) {
      return true;
    }
    return request.sessions().stream()
        .anyMatch(session -> serverFlowIds.contains(session.id()) && session.mode() == null);
  }

  static boolean canAdopt(
      long base, long lastChange, List<AppliedCommand> commands, Set<UUID> applied) {
    for (var command : commands) {
      if (lastChange <= base) {
        return true;
      }
      if (command.getVersion() > lastChange) {
        continue;
      }
      // A gap means the change was another sync or fell outside the command replay window.
      if (command.getVersion() != lastChange
          || !applied.contains(command.getId())
          || command.getPreviousChange() == null) {
        return false;
      }
      lastChange = command.getPreviousChange();
    }
    return lastChange <= base;
  }

  private TimerState adopt(
      UUID userId,
      TimerRow row,
      TimerState current,
      TimerState beforeExpiry,
      OfflineSyncRequest request,
      List<OfflineSession> deviceSessions,
      UUID expiredId,
      Set<UUID> alreadyStored,
      Set<UUID> activeTasks,
      Instant now) {
    UUID liveId = request.live().sessionId();
    if (liveId != null && !liveId.equals(expiredId) && sessions.exists(userId, liveId)) {
      throw new OfflineSyncRejectedException("The active session id is already stored");
    }
    for (var session : deviceSessions) {
      if (!session.id().equals(expiredId)
          && !alreadyStored.contains(session.id())
          && sessions.exists(userId, session.id())) {
        throw new OfflineSyncRejectedException("A session id is already stored");
      }
    }
    var changed = new LinkedHashSet<UUID>();
    long replacementVersion = 0;
    if (expiredId != null) {
      row.clearLastCompletedSession();
      timers.flush();
      replacementVersion = sessions.removeExpiry(userId, expiredId);
      changed.add(expiredId);
    }
    UUID lastCompleted =
        expiredId == null
            ? current.lastCompletedSessionId()
            : sessions.latestCountedTimerSessionId(userId);
    for (var session :
        deviceSessions.stream().sorted(Comparator.comparing(OfflineSession::endedAt)).toList()) {
      if (!alreadyStored.contains(session.id())) {
        long version = session.id().equals(expiredId) ? replacementVersion : 0;
        store(userId, session.id(), session, activeTasks, now, false, version);
        changed.add(session.id());
      }
      lastCompleted = session.id();
    }
    long adoptedVersion = current.version() + 1;
    var live = request.live();
    var active = active(live, activeTasks);
    Instant lastCommandAt = null;
    if (live.status() != TimerStatus.IDLE) {
      lastCommandAt = live.segmentStartedAt() == null ? live.startedAt() : live.segmentStartedAt();
      if (beforeExpiry.active() != null
          && beforeExpiry.active().id().equals(liveId)
          && beforeExpiry.lastCommandAt() != null
          && beforeExpiry.lastCommandAt().isAfter(lastCommandAt)
          && (live.endsAt() == null || beforeExpiry.lastCommandAt().isBefore(live.endsAt()))) {
        lastCommandAt = beforeExpiry.lastCommandAt();
      }
    }
    var adopted =
        new TimerState(
            adoptedVersion,
            live.status(),
            live.phase(),
            live.effectiveMode(),
            active,
            live.endsAt(),
            live.pausedRemaining(),
            live.cycleIndex(),
            live.suggestedNextPhase(),
            live.suggestedBreakSeconds(),
            lastCompleted,
            lastFocusedAt(userId, current, expiredId != null, deviceSessions),
            null,
            lastCommandAt);
    if (live.status() == TimerStatus.RUNNING) {
      Instant witnessedAt = request.deviceNow();
      if (!witnessedAt.isBefore(live.endsAt())) {
        witnessedAt = live.segmentStartedAt() == null ? live.startedAt() : live.segmentStartedAt();
      }
      Instant serverSeenAt = null;
      if (beforeExpiry.active() != null && beforeExpiry.active().id().equals(liveId)) {
        serverSeenAt = beforeExpiry.lastSeenAt();
      } else if (liveId.equals(expiredId)) {
        serverSeenAt = row.getExpiredLastSeenAt();
      }
      if (serverSeenAt != null
          && serverSeenAt.isBefore(live.endsAt())
          && serverSeenAt.isAfter(witnessedAt)) {
        witnessedAt = serverSeenAt;
      }
      adopted = adopted.seenAt(witnessedAt);
    }
    row.expired(null, null);
    row.update(adopted, now, mapper);
    if (expiredId != null && expiredId.equals(liveId)) {
      row.setActiveSessionVersion(replacementVersion);
    }
    var finalState = timer.expireState(userId, row, adopted, now, SessionSource.OFFLINE);
    if (finalState.storedSession() != null) {
      changed.add(finalState.storedSession().id());
    }
    row.userChanged(adoptedVersion);
    changed.forEach(id -> events.publishEvent(new SessionChanged(userId, id)));
    timer.publish(userId, finalState, now);
    return finalState.state();
  }

  // Derived here, so an upload needs no field for it and older clients keep working.
  private Instant lastFocusedAt(
      UUID userId, TimerState current, boolean expiryRemoved, List<OfflineSession> deviceSessions) {
    Instant uploaded =
        deviceSessions.stream()
            .map(session -> session.segments().getLast().endedAt())
            .max(Comparator.naturalOrder())
            .orElse(null);
    // The removed expiry had moved the server's value; go back to what is still counted.
    Instant known =
        expiryRemoved ? sessions.latestCountedTimerFocusEnd(userId) : current.lastFocusedAt();
    if (uploaded == null) {
      return known;
    }
    return known == null || uploaded.isAfter(known) ? uploaded : known;
  }

  private static void finishSeparately(
      LiveState live, Instant deviceNow, List<OfflineSession> deviceSessions) {
    if (live.sessionId() == null || live.phase() != TimerPhase.FOCUS) {
      return;
    }
    var active =
        new ActiveSession(
            live.sessionId(),
            live.startedAt(),
            live.taskId(),
            live.segmentStartedAt(),
            live.segments(),
            live.intent(),
            live.longBreakEvery());
    Instant end =
        live.endsAt() != null && live.endsAt().isBefore(deviceNow) ? live.endsAt() : deviceNow;
    boolean hitFlowCap =
        live.effectiveMode() == TimerMode.FLOW
            && live.endsAt() != null
            && !live.endsAt().isAfter(deviceNow);
    OfflineOutcome outcome =
        hitFlowCap ? OfflineOutcome.AUTO_COMPLETED : OfflineOutcome.INTERRUPTED;
    Instant attendedUntil =
        hitFlowCap
            ? (live.segmentStartedAt() != null ? live.segmentStartedAt() : live.startedAt())
            : null;
    deviceSessions.add(
        new OfflineSession(
            active.id(),
            active.startedAt(),
            end,
            outcome,
            live.effectiveMode(),
            attendedUntil,
            active.intent(),
            active.segmentsAt(end)));
  }

  private Set<UUID> lockTasks(UUID userId, List<OfflineSession> sessions, LiveState live) {
    var ids = new HashSet<UUID>();
    for (var session : sessions) {
      session.segments().forEach(segment -> ids.add(segment.taskId()));
    }
    if (live != null) {
      ids.add(live.taskId());
      live.segments().forEach(segment -> ids.add(segment.taskId()));
    }
    ids.remove(null);
    return tasks.lockActiveForShare(userId, ids);
  }

  private static ActiveSession active(LiveState live, Set<UUID> tasks) {
    if (live.sessionId() == null) {
      return null;
    }
    UUID task = live.taskId() != null && tasks.contains(live.taskId()) ? live.taskId() : null;
    return new ActiveSession(
        live.sessionId(),
        live.startedAt(),
        task,
        live.segmentStartedAt(),
        sanitize(live.segments(), tasks),
        live.intent(),
        live.longBreakEvery());
  }

  private void store(
      UUID userId,
      UUID id,
      OfflineSession session,
      Set<UUID> tasks,
      Instant now,
      boolean separate,
      long version) {
    boolean overlaps =
        separate
            || sessions.overlapsCounted(
                userId, session.startedAt(), session.endedAt(), session.segments());
    sessions.store(
        userId,
        id,
        session.startedAt(),
        session.endedAt(),
        session.outcome().storedOutcome(),
        session.effectiveMode(),
        session.intent(),
        sanitize(session.segments(), tasks),
        now,
        SessionSource.OFFLINE,
        session.attendedUntil(),
        overlaps,
        version);
  }

  private static List<SegmentResponse> sanitize(List<SegmentResponse> segments, Set<UUID> tasks) {
    return segments.stream()
        .map(
            segment ->
                segment.taskId() == null || tasks.contains(segment.taskId())
                    ? segment
                    : segment.withTask(null))
        .toList();
  }

  private static UUID offlineCopyId(UUID syncId, UUID id) {
    try {
      MessageDigest sha1 = MessageDigest.getInstance("SHA-1");
      sha1.update(
          ByteBuffer.allocate(16)
              .putLong(OFFLINE_NAMESPACE.getMostSignificantBits())
              .putLong(OFFLINE_NAMESPACE.getLeastSignificantBits())
              .array());
      byte[] hash = sha1.digest((syncId + "/" + id).getBytes(StandardCharsets.UTF_8));
      hash[6] = (byte) ((hash[6] & 0x0f) | 0x50);
      hash[8] = (byte) ((hash[8] & 0x3f) | 0x80);
      var bits = ByteBuffer.wrap(hash);
      return new UUID(bits.getLong(), bits.getLong());
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException("SHA-1 unavailable for UUIDv5", e);
    }
  }
}
