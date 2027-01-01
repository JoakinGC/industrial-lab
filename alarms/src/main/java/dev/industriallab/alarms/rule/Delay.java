package dev.industriallab.alarms.rule;

import java.time.Duration;
import java.time.Instant;

/**
 * Turns the condition of a rule into changes, once it has lasted long enough. Not thread safe.
 *
 * <p>When the condition stops being known, it leans towards the alarm: the wait to raise one goes
 * on, although only a reliable value can end it, while the wait to return to normal starts again.
 */
public final class Delay {

  public enum Change {
    NONE,
    ACTIVATE,
    NORMALIZE
  }

  private final Duration activation;
  private final Duration normalization;
  private Instant since;

  public Delay(Duration activation, Duration normalization) {
    this.activation = activation;
    this.normalization = normalization;
  }

  /**
   * Gives the same change again and again until the caller, having made it, calls {@link #reset}.
   *
   * @param active whether there is an alarm now.
   */
  public Change check(Condition condition, boolean active, Instant now) {
    if (condition == Condition.UNKNOWN) {
      if (active) {
        since = null;
      }
      return Change.NONE;
    }
    if (active == (condition == Condition.MET)) {
      since = null;
      return Change.NONE;
    }
    if (since == null) {
      since = now;
    }
    if (now.isBefore(since.plus(active ? normalization : activation))) {
      return Change.NONE;
    }
    return active ? Change.NORMALIZE : Change.ACTIVATE;
  }

  public void reset() {
    since = null;
  }

  /** Since when a change is waiting, or null. */
  public Instant pendingSince() {
    return since;
  }
}
