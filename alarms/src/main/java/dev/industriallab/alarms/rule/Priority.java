package dev.industriallab.alarms.rule;

/** From the least to the most urgent. The database keeps the position: do not reorder. */
public enum Priority {
  LOW,
  MEDIUM,
  HIGH,
  /** Its notices are never grouped, and go out before any other. */
  CRITICAL
}
