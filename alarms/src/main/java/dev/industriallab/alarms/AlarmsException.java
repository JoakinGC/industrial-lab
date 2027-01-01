package dev.industriallab.alarms;

/** A request that cannot be served; the message is for whoever made it. */
public final class AlarmsException extends RuntimeException {

  public enum Reason {
    INVALID,
    NOT_FOUND,
    CONFLICT
  }

  private final Reason reason;

  private AlarmsException(Reason reason, String message) {
    super(message);
    this.reason = reason;
  }

  public static AlarmsException invalid(String message) {
    return new AlarmsException(Reason.INVALID, message);
  }

  public static AlarmsException notFound(String message) {
    return new AlarmsException(Reason.NOT_FOUND, message);
  }

  public static AlarmsException conflict(String message) {
    return new AlarmsException(Reason.CONFLICT, message);
  }

  public Reason reason() {
    return reason;
  }
}
