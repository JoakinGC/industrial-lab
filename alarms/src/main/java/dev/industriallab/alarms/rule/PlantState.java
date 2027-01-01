package dev.industriallab.alarms.rule;

import dev.industriallab.alarms.core.Sample;

/** What rules look at. */
public interface PlantState {

  boolean isConnected();

  /** Last sample of a tag since there is contact, or null if none has arrived yet. */
  Sample sample(String tag);
}
