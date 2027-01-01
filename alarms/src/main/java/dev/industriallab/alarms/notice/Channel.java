package dev.industriallab.alarms.notice;

import java.time.Duration;

/** A way to reach people. Each has its own thread. */
public interface Channel {

  /** A notice could not be delivered. The message is shown and stored: no secrets in it. */
  final class DeliveryException extends Exception {

    private final Duration retryAfter;

    public DeliveryException(String message) {
      this(message, null);
    }

    /**
     * @param retryAfter what the other side asks to wait, or null.
     */
    public DeliveryException(String message, Duration retryAfter) {
      super(message);
      this.retryAfter = retryAfter;
    }

    public Duration retryAfter() {
      return retryAfter;
    }
  }

  String name();

  /** Where notices go, without any secret, or null. */
  String target();

  /**
   * Returns once the notice is delivered. It takes a limited time.
   *
   * @param id the same in every attempt, so that the other side can recognise a repeated one.
   */
  void send(long id, Notice notice) throws DeliveryException, InterruptedException;
}
