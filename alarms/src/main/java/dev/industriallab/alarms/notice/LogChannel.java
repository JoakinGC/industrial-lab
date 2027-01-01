package dev.industriallab.alarms.notice;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Writes notices in the log of the application. */
public final class LogChannel implements Channel {

  private static final Logger log = LoggerFactory.getLogger(LogChannel.class);

  @Override
  public String name() {
    return "LOG";
  }

  @Override
  public String target() {
    return null;
  }

  @Override
  public void send(long id, Notice notice) {
    log.warn("Notice {}: {}", id, NoticeText.of(notice).replace("\n", " | "));
  }
}
