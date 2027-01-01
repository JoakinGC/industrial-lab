package dev.industriallab.alarms.notice;

import dev.industriallab.alarms.notice.Channel.DeliveryException;
import dev.industriallab.alarms.store.NoticeStore;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.transaction.TransactionException;

/**
 * Sends the notices of one channel, one after another, in a thread of its own.
 *
 * <p>At least once: if the process dies between sending a notice and writing that it was sent, it
 * is sent again.
 */
public final class ChannelWorker {

  /**
   * @param minDelay wait after the first failed attempt; it doubles after each one.
   * @param maxDelay limit of that wait.
   */
  public record Retries(int attempts, Duration minDelay, Duration maxDelay) {}

  /**
   * How the channel is doing since the application started. Null what has not happened.
   *
   * @param lastError stays after the problem is solved.
   */
  public record Health(Instant lastDeliveryAt, String lastError, Instant lastErrorAt) {}

  private static final Logger log = LoggerFactory.getLogger(ChannelWorker.class);

  /** Also finds what became due by itself, such as a retry. */
  private static final long POLL_MS = 200;
  private static final long STORAGE_RETRY_MS = 1_000;
  private static final Duration MAX_RETRY_AFTER = Duration.ofHours(1);

  private final Channel channel;
  private final NoticeStore store;
  private final Retries retries;
  private final Clock clock;
  private final Semaphore wakeUp = new Semaphore(0);
  private final Thread thread;
  private volatile boolean stopping;
  private volatile Health health = new Health(null, null, null);
  /** Result of the last attempt, until it is written. Only the thread uses it. */
  private Runnable unwritten;

  public ChannelWorker(Channel channel, NoticeStore store, Retries retries, Clock clock) {
    this.channel = channel;
    this.store = store;
    this.retries = retries;
    this.clock = clock;
    this.thread =
        Thread.ofPlatform().name("notices-" + channel.name().toLowerCase()).daemon().unstarted(this::run);
  }

  public Channel channel() {
    return channel;
  }

  public Health health() {
    return health;
  }

  public void start() {
    thread.start();
  }

  /** Waits a little for the attempt under way, which would otherwise be repeated later. */
  public void stop() {
    stopping = true;
    wakeUp();
    try {
      if (!thread.join(Duration.ofSeconds(3))) {
        thread.interrupt();
        thread.join(Duration.ofSeconds(1));
      }
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
  }

  public boolean isAlive() {
    return thread.isAlive();
  }

  /** There may be a new notice. */
  public void wakeUp() {
    if (wakeUp.availablePermits() == 0) {
      wakeUp.release();
    }
  }

  private void run() {
    while (!stopping) {
      try {
        if (!sendNext()) {
          wakeUp.tryAcquire(POLL_MS, TimeUnit.MILLISECONDS);
        }
      } catch (InterruptedException e) {
        break;
      } catch (DataAccessException | TransactionException e) {
        // Already logged if it was a write.
        log.debug("The queue of notices cannot be used", e);
        try {
          Thread.sleep(STORAGE_RETRY_MS);
        } catch (InterruptedException interrupted) {
          break;
        }
      } catch (RuntimeException e) {
        // A failure of the program must not leave the channel dead. The class is enough: the
        // message could carry an address.
        log.error("Unexpected {} in channel {}", e.getClass().getName(), channel.name());
        try {
          Thread.sleep(STORAGE_RETRY_MS);
        } catch (InterruptedException interrupted) {
          break;
        }
      }
    }
  }

  /**
   * Makes one attempt with the most urgent notice that is due.
   *
   * @return false if there was none.
   */
  boolean sendNext() throws InterruptedException {
    // Without this, a full disk would mean sending the same notice again and again.
    writeResult();
    QueuedNotice next = store.nextDue(channel.name(), clock.instant()).orElse(null);
    if (next == null) {
      return false;
    }
    int attempt = next.attempts() + 1;
    try {
      channel.send(next.id(), next.notice());
      Instant now = clock.instant();
      health = new Health(now, health.lastError(), health.lastErrorAt());
      unwritten = () -> store.delivered(next.id(), attempt, now);
    } catch (DeliveryException e) {
      Instant now = clock.instant();
      health = new Health(health.lastDeliveryAt(), e.getMessage(), now);
      Instant retryAt = attempt >= retries.attempts() ? null : now.plus(delay(attempt, e.retryAfter()));
      if (retryAt == null) {
        log.error(
            "Notice {} given up in channel {} after {} attempts: {}",
            next.id(), channel.name(), attempt, e.getMessage());
      } else {
        log.warn(
            "Notice {} not delivered by channel {}, attempt {}: {}",
            next.id(), channel.name(), attempt, e.getMessage());
      }
      unwritten = () -> store.failed(next.id(), attempt, e.getMessage(), retryAt, now);
    }
    writeResult();
    return true;
  }

  private void writeResult() {
    if (unwritten != null) {
      unwritten.run();
      unwritten = null;
    }
  }

  private Duration delay(int attempt, Duration retryAfter) {
    // The shift is limited so that it cannot overflow.
    Duration delay = retries.minDelay().multipliedBy(1L << Math.min(attempt - 1, 20));
    if (delay.compareTo(retries.maxDelay()) > 0) {
      delay = retries.maxDelay();
    }
    if (retryAfter != null && retryAfter.compareTo(delay) > 0) {
      delay = retryAfter.compareTo(MAX_RETRY_AFTER) > 0 ? MAX_RETRY_AFTER : retryAfter;
    }
    return delay;
  }
}
