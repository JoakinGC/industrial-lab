package dev.industriallab.gateway.core;

import java.time.Duration;

/** Growing wait between attempts. Used by a single thread. */
public final class Backoff {

  private final long min;
  private final long max;
  private long next;

  public Backoff(Duration min, Duration max) {
    this.min = min.toMillis();
    this.max = max.toMillis();
    this.next = this.min;
  }

  /** Milliseconds to wait now; twice as many the next time, up to the maximum. */
  public long next() {
    long delay = next;
    next = Math.min(max, next * 2);
    return delay;
  }

  public void reset() {
    next = min;
  }
}
