package dev.industriallab.simulator;

/** A request the simulator refuses. Each protocol maps the {@link Reason} to its own error. */
public class SimulatorException extends RuntimeException {

  public enum Reason {
    /** The request itself is wrong. */
    INVALID,
    /** It names something that does not exist. */
    NOT_FOUND,
    /** The tag cannot be written. */
    READ_ONLY,
    /** It is valid, but not in the current state of the simulator. */
    CONFLICT
  }

  private final Reason reason;

  public SimulatorException(Reason reason, String message) {
    super(message);
    this.reason = reason;
  }

  public Reason reason() {
    return reason;
  }

  public static SimulatorException invalid(String message) {
    return new SimulatorException(Reason.INVALID, message);
  }

  public static SimulatorException notFound(String message) {
    return new SimulatorException(Reason.NOT_FOUND, message);
  }

  public static SimulatorException conflict(String message) {
    return new SimulatorException(Reason.CONFLICT, message);
  }
}
