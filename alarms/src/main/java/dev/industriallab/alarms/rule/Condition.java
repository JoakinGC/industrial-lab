package dev.industriallab.alarms.rule;

/** Whether what a rule watches for is happening. */
public enum Condition {
  MET,
  NOT_MET,
  /** There is no reliable value to tell. It neither raises an alarm nor returns it to normal. */
  UNKNOWN;

  static Condition of(boolean met) {
    return met ? MET : NOT_MET;
  }

  /** Both at once. One that is certainly not met decides, whatever the other is. */
  Condition and(Condition other) {
    if (this == NOT_MET || other == NOT_MET) {
      return NOT_MET;
    }
    return this == UNKNOWN || other == UNKNOWN ? UNKNOWN : MET;
  }
}
