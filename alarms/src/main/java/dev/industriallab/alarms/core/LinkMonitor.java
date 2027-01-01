package dev.industriallab.alarms.core;

import java.time.Clock;
import java.time.Instant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** What is known of the connection to the server, and its entry in the application log. */
public final class LinkMonitor {

  /** A problem and when it last happened. */
  public record Problem(String message, Instant timestamp) {}

  /**
   * @param since when it came up or went down; null if it has never been up.
   * @param reconnections times it came up again after having been up.
   * @param lastError stays after the problem is solved.
   */
  public record State(boolean up, Instant since, long reconnections, Problem lastError) {}

  private static final Logger log = LoggerFactory.getLogger(LinkMonitor.class);

  private final String name;
  private final String endpoint;
  private final Clock clock;
  private State state = new State(false, null, 0, null);

  public LinkMonitor(String name, String endpoint, Clock clock) {
    this.name = name;
    this.endpoint = endpoint;
    this.clock = clock;
  }

  public String name() {
    return name;
  }

  public String endpoint() {
    return endpoint;
  }

  public synchronized State state() {
    return state;
  }

  public synchronized boolean isUp() {
    return state.up();
  }

  public synchronized void up() {
    long reconnections = state.since() == null ? 0 : state.reconnections() + 1;
    state = new State(true, clock.instant(), reconnections, state.lastError());
    log.info("{} connected to {}", name, endpoint);
  }

  /** The connection is lost, or an attempt to connect failed. */
  public synchronized void down(String reason) {
    Instant since = state.up() ? clock.instant() : state.since();
    state = new State(false, since, state.reconnections(), state.lastError());
    error(reason);
  }

  /** Closed on purpose. */
  public synchronized void closed() {
    if (state.up()) {
      state = new State(false, clock.instant(), state.reconnections(), state.lastError());
    }
  }

  /** Each problem is logged when it appears, not every time it is found again. */
  public synchronized void error(String message) {
    Problem previous = state.lastError();
    if (previous == null || !previous.message().equals(message)) {
      log.warn("{} {}: {}", name, endpoint, message);
    } else {
      log.debug("{} {}: {}", name, endpoint, message);
    }
    var problem = new Problem(message, clock.instant());
    state = new State(state.up(), state.since(), state.reconnections(), problem);
  }

  /** The most specific message of an exception. */
  public static String describe(Throwable error) {
    String message = null;
    for (Throwable e = error; e != null; e = e.getCause()) {
      if (e.getMessage() != null && !e.getMessage().isBlank()) {
        message = e.getMessage();
      }
      if (e.getCause() == e) {
        break;
      }
    }
    return message == null ? error.getClass().getSimpleName() : message;
  }
}
