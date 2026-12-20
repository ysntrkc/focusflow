package dev.ysntrkc.focusflow.timer;

import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

import jakarta.servlet.http.HttpServletRequest;

import org.springframework.http.MediaType;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import dev.ysntrkc.focusflow.run.RunFinished;
import dev.ysntrkc.focusflow.session.SessionChanged;
import lombok.RequiredArgsConstructor;

@Component
@RequiredArgsConstructor
class EventBroadcaster {
  private static final int MAX_EMITTERS = 5;
  private static final int QUEUE_CAPACITY = 16;
  private static final Write HEARTBEAT =
      subscription -> subscription.emitter.send(SseEmitter.event().comment("heartbeat"));
  private static final Write STOP = subscription -> {};
  private final Clock clock;
  private final Map<UUID, LinkedHashSet<Subscription>> subscribers = new LinkedHashMap<>();

  SseEmitter open(
      UUID userId,
      Instant expiresAt,
      Supplier<TimerSnapshot> snapshot,
      HttpServletRequest request) {
    var subscription = new Subscription(userId, expiresAt);
    Subscription oldest = add(subscription);
    if (oldest != null) {
      oldest.close();
    }
    try {
      TimerSnapshot initial = snapshot.get();
      EventStreamConfig.startWhenReady(request, () -> subscription.start(initial));
      return subscription.emitter;
    } catch (RuntimeException e) {
      subscription.close();
      throw e;
    }
  }

  @TransactionalEventListener
  public void afterCommit(TimerChanged event) {
    for (Subscription subscription : connections(event.userId())) {
      subscription.offer(writer -> writer.sendChange(event));
    }
  }

  @TransactionalEventListener
  public void afterCommit(SessionChanged event) {
    for (Subscription subscription : connections(event.userId())) {
      subscription.offer(writer -> writer.sendSession("session-changed", event.sessionId()));
    }
  }

  @TransactionalEventListener
  public void afterCommit(RunFinished event) {
    var payload =
        new RunFinishedPayload(
            event.runId(),
            event.name(),
            event.status().name(),
            event.durationSeconds(),
            event.metrics());
    for (Subscription subscription : connections(event.userId())) {
      subscription.offer(writer -> writer.sendRunFinished(payload));
    }
  }

  @Scheduled(fixedDelayString = "25s", scheduler = "eventHeartbeatScheduler")
  public void heartbeat() {
    List<Subscription> connections = new ArrayList<>();
    synchronized (this) {
      subscribers.values().forEach(connections::addAll);
    }
    connections.forEach(subscription -> subscription.offer(HEARTBEAT));
  }

  private synchronized Subscription add(Subscription subscription) {
    var connections = subscribers.computeIfAbsent(subscription.userId, id -> new LinkedHashSet<>());
    connections.add(subscription);
    return connections.size() > MAX_EMITTERS ? connections.removeFirst() : null;
  }

  private synchronized List<Subscription> connections(UUID userId) {
    var connections = subscribers.get(userId);
    return connections == null ? List.of() : List.copyOf(connections);
  }

  private synchronized void remove(Subscription subscription) {
    var connections = subscribers.get(subscription.userId);
    if (connections != null) {
      connections.remove(subscription);
      if (connections.isEmpty()) {
        subscribers.remove(subscription.userId);
      }
    }
  }

  @FunctionalInterface
  private interface Write {
    void send(Subscription subscription) throws IOException;
  }

  private final class Subscription {
    private final UUID userId;
    private final Instant expiresAt;
    private final SseEmitter emitter;
    private final ArrayBlockingQueue<Write> queue = new ArrayBlockingQueue<>(QUEUE_CAPACITY);
    private volatile boolean closed;

    Subscription(UUID userId, Instant expiresAt) {
      this.userId = userId;
      this.expiresAt = expiresAt;
      emitter = new SseEmitter(Math.max(1L, remaining().toMillis()));
      emitter.onCompletion(this::close);
      emitter.onTimeout(this::close);
      emitter.onError(error -> close());
    }

    void start(TimerSnapshot snapshot) {
      Thread.ofVirtual().name("timer-events-writer").start(() -> write(snapshot));
    }

    synchronized void offer(Write event) {
      if (!closed && !queue.offer(event)) {
        close();
      }
    }

    synchronized void close() {
      if (!closed) {
        closed = true;
        queue.clear();
        queue.offer(STOP);
        remove(this);
      }
    }

    private Duration remaining() {
      return Duration.between(clock.instant(), expiresAt);
    }

    private boolean isOpen() {
      return !closed && expiresAt.isAfter(clock.instant());
    }

    private void write(TimerSnapshot initial) {
      try {
        if (isOpen()) {
          sendSnapshot(initial);
        }
        while (isOpen()) {
          Write event = queue.poll(remaining().toNanos(), TimeUnit.NANOSECONDS);
          if (event == null || !isOpen()) {
            break;
          }
          event.send(this);
        }
      } catch (IOException | IllegalStateException e) {
        // A failed write ends the stream. Reconnecting sends a fresh snapshot.
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
      } finally {
        close();
        emitter.complete();
      }
    }

    private void sendChange(TimerChanged event) throws IOException {
      sendSnapshot(event.snapshot());
      if (event.completedSessionId() != null) {
        sendSession("session-completed", event.completedSessionId());
      }
    }

    private void sendSession(String name, UUID id) throws IOException {
      if (isOpen()) {
        emitter.send(
            SseEmitter.event()
                .name(name)
                .data(Map.of("sessionId", id), MediaType.APPLICATION_JSON));
      }
    }

    private void sendRunFinished(RunFinishedPayload payload) throws IOException {
      if (isOpen()) {
        emitter.send(
            SseEmitter.event().name("run-finished").data(payload, MediaType.APPLICATION_JSON));
      }
    }

    private void sendSnapshot(TimerSnapshot snapshot) throws IOException {
      emitter.send(SseEmitter.event().name("timer").data(snapshot, MediaType.APPLICATION_JSON));
    }
  }

  private record RunFinishedPayload(
      UUID runId, String name, String status, long durationSeconds, Map<String, Number> metrics) {}
}
