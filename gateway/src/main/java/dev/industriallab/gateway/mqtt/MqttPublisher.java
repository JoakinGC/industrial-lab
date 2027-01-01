package dev.industriallab.gateway.mqtt;

import com.hivemq.client.mqtt.exceptions.MqttEncodeException;
import com.hivemq.client.mqtt.mqtt5.exceptions.Mqtt5PubAckException;
import com.hivemq.client.mqtt.mqtt5.exceptions.Mqtt5PubRecException;
import com.hivemq.client.mqtt.mqtt5.message.publish.Mqtt5PublishResult;
import dev.industriallab.gateway.buffer.BufferedMessage;
import dev.industriallab.gateway.buffer.DiskBuffer;
import dev.industriallab.gateway.core.Backoff;
import dev.industriallab.gateway.core.LinkMonitor;
import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BooleanSupplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Sends the buffer to the broker, in order, and removes from it only what the broker confirms.
 *
 * <p>All the work is done by one thread, woken up when there is something to do. After any
 * failure it connects again and starts from the first message not confirmed: those that did arrive
 * but whose confirmation was lost arrive twice, at most {@link #MAX_IN_FLIGHT} each time.
 */
public final class MqttPublisher {

  private record InFlight(
      BufferedMessage message, CompletableFuture<Mqtt5PublishResult> result, long sentAt) {}

  private static final Logger log = LoggerFactory.getLogger(MqttPublisher.class);

  private static final int MAX_IN_FLIGHT = 100;
  private static final Duration CONFIRMATION_TIMEOUT = Duration.ofSeconds(30);
  private static final Duration STOP_TIMEOUT = Duration.ofSeconds(2);

  private final MqttSettings settings;
  private final DiskBuffer buffer;
  private final LinkMonitor link;
  private final BooleanSupplier opcUaUp;
  private final Backoff backoff;
  private final Clock clock;

  private final Semaphore wakeUp = new Semaphore(0);
  private final AtomicLong published = new AtomicLong();
  private volatile boolean stopping;
  private final Thread worker =
      Thread.ofPlatform().name("mqtt-publisher").daemon().unstarted(this::run);

  /**
   * @param opcUaUp state of the other side, for the status message.
   */
  public MqttPublisher(
      MqttSettings settings,
      DiskBuffer buffer,
      LinkMonitor link,
      BooleanSupplier opcUaUp,
      Backoff backoff,
      Clock clock) {
    this.settings = settings;
    this.buffer = buffer;
    this.link = link;
    this.opcUaUp = opcUaUp;
    this.backoff = backoff;
    this.clock = clock;
  }

  public void start() {
    worker.start();
  }

  /** Waits a little for what is on its way; the rest stays in the buffer for the next run. */
  public void stop() {
    stopping = true;
    wakeUp();
    try {
      if (!worker.join(STOP_TIMEOUT.plusSeconds(3))) {
        worker.interrupt();
      }
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
  }

  public boolean isAlive() {
    return worker.isAlive();
  }

  /** Messages confirmed by the broker since the start. */
  public long published() {
    return published.get();
  }

  /** There is a new message in the buffer, or the state of OPC UA may have changed. */
  public void wakeUp() {
    // One permit is enough; more would only make the thread go round for nothing.
    if (wakeUp.availablePermits() == 0) {
      wakeUp.release();
    }
  }

  private void run() {
    while (!stopping) {
      try {
        buffer.rewind();
        MqttConnection connection = MqttConnection.open(settings, this::wakeUp);
        link.up();
        try {
          serve(connection);
          connection.close();
          link.closed();
          return;
        } finally {
          connection.abandon();
        }
      } catch (InterruptedException e) {
        break;
      } catch (Exception | LinkageError e) {
        link.down(LinkMonitor.describe(e));
        log.debug("MQTT failure", e);
      }
      try {
        pause(backoff.next());
      } catch (InterruptedException e) {
        break;
      }
    }
    link.closed();
  }

  /** Returns when the gateway is stopping, and throws if the connection stops being useful. */
  private void serve(MqttConnection connection) throws Exception {
    Deque<InFlight> inFlight = new ArrayDeque<>();
    Boolean announced = null;
    while (!stopping) {
      confirm(connection, inFlight);
      if (connection.lost() != null) {
        throw new IOException(connection.lost());
      }
      boolean up = opcUaUp.getAsBoolean();
      if (announced == null || announced != up) {
        announced = up;
        announce(connection, new GatewayState("ONLINE", up ? "UP" : "DOWN", now()));
      }
      BufferedMessage message;
      while (inFlight.size() < MAX_IN_FLIGHT && (message = buffer.next()) != null) {
        var result = connection.publish(message.topic(), message.payload());
        inFlight.add(new InFlight(message, result, System.nanoTime()));
        result.whenComplete((r, e) -> wakeUp());
      }
      if (!inFlight.isEmpty() && age(inFlight.getFirst()).compareTo(CONFIRMATION_TIMEOUT) > 0) {
        throw new IOException("The broker does not confirm the messages");
      }
      await(1_000);
    }

    long deadline = System.nanoTime() + STOP_TIMEOUT.toNanos();
    while (!inFlight.isEmpty() && connection.lost() == null && System.nanoTime() < deadline) {
      confirm(connection, inFlight);
      await(50);
    }
    // Waits for this one, or the disconnection could overtake it.
    announce(connection, new GatewayState("OFFLINE", "UNKNOWN", now()))
        .get(1, TimeUnit.SECONDS);
  }

  private void await(long ms) throws InterruptedException {
    if (wakeUp.tryAcquire(ms, TimeUnit.MILLISECONDS)) {
      wakeUp.drainPermits();
    }
  }

  private void pause(long ms) throws InterruptedException {
    long end = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(ms);
    long left;
    while (!stopping && (left = end - System.nanoTime()) > 0) {
      wakeUp.tryAcquire(left, TimeUnit.NANOSECONDS);
    }
  }

  /** Removes from the buffer what is confirmed, up to the first message that is not. */
  private void confirm(MqttConnection connection, Deque<InFlight> inFlight) throws Exception {
    while (!inFlight.isEmpty() && inFlight.getFirst().result().isDone()) {
      InFlight first = inFlight.getFirst();
      Throwable failure = failure(first.result());
      if (failure instanceof MqttEncodeException) {
        // It breaks a limit of the broker, such as its maximum size, and would block the rest.
        buffer.reject(first.message());
        link.error(
            "Discarded a message for %s that cannot be sent: %s"
                .formatted(first.message().topic(), LinkMonitor.describe(failure)));
      } else if (failure != null) {
        // Kept: the cause may be solved in the broker, for example if it is a permission.
        throw new IOException(
            connection.lost() != null
                ? connection.lost()
                : "Not published to " + first.message().topic() + ": " + describe(failure));
      } else {
        published.incrementAndGet();
        backoff.reset();
        acknowledge(first.message());
      }
      inFlight.removeFirst();
    }
  }

  private void acknowledge(BufferedMessage message) {
    try {
      buffer.acknowledge(message);
    } catch (IOException e) {
      // The broker has it; at worst it will be sent again after a restart.
      log.warn("Cannot update the position of the buffer: {}", LinkMonitor.describe(e));
    }
  }

  private static Throwable failure(CompletableFuture<Mqtt5PublishResult> result)
      throws InterruptedException {
    try {
      return result.get().getError().orElse(null);
    } catch (ExecutionException e) {
      return e.getCause();
    }
  }

  private CompletableFuture<Mqtt5PublishResult> announce(
      MqttConnection connection, GatewayState state) {
    CompletableFuture<Mqtt5PublishResult> result = connection.publishState(state);
    result.whenComplete(
        (r, e) -> {
          Throwable failure = e != null ? e : r.getError().orElse(null);
          if (failure != null && connection.lost() == null) {
            link.error("Status not published: " + describe(failure));
          }
        });
    return result;
  }

  private static String describe(Throwable failure) {
    return switch (failure) {
      case Mqtt5PubAckException e -> "the broker answered " + e.getMqttMessage().getReasonCode();
      case Mqtt5PubRecException e -> "the broker answered " + e.getMqttMessage().getReasonCode();
      default -> LinkMonitor.describe(failure);
    };
  }

  private String now() {
    return clock.instant().toString();
  }

  private static Duration age(InFlight message) {
    return Duration.ofNanos(System.nanoTime() - message.sentAt());
  }
}
