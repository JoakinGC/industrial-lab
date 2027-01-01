package dev.industriallab.alarms.core;

/** Receives what is known of the plant. */
public interface PlantListener {

  /** There is contact. The values follow, or may have already come. */
  void connected();

  /** There is no contact, or an attempt failed: nothing is known of any tag from now on. */
  void disconnected();

  void accept(Tag tag, Sample sample);

  /** The server is there, but this tag cannot be read. */
  void unreadable(Tag tag, String error);
}
