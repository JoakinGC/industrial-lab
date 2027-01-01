package dev.industriallab.alarms.rule;

public enum RuleType {
  /** The value is at or above a threshold. */
  HIGH,
  /** The value is at or below a threshold. */
  LOW,
  /** A boolean has a given value. */
  BOOLEAN,
  /** The server is there, but does not vouch for the value of the tag. */
  BAD_QUALITY,
  /** There is no contact with the server. */
  NO_COMMUNICATION;

  public boolean hasThreshold() {
    return this == HIGH || this == LOW;
  }

  /** Whether it judges a value of the plant, and so needs a reliable one. */
  public boolean isProcess() {
    return hasThreshold() || this == BOOLEAN;
  }
}
