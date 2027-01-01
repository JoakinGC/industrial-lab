package dev.industriallab.alarms.config;

import dev.industriallab.alarms.core.LinkMonitor;
import dev.industriallab.alarms.notice.Channels;
import dev.industriallab.alarms.opcua.OpcUaSource;
import dev.industriallab.alarms.store.Database;
import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.springframework.stereotype.Component;

/**
 * Down if the application itself cannot do its work. A plant or a channel that does not answer is
 * not a failure of the application, and restarting it would not help.
 */
@Component("alarms")
class AlarmsHealthIndicator implements HealthIndicator {

  private final OpcUaSource source;
  private final Channels channels;
  private final Database database;
  private final LinkMonitor link;

  AlarmsHealthIndicator(
      OpcUaSource source, Channels channels, Database database, LinkMonitor link) {
    this.source = source;
    this.channels = channels;
    this.database = database;
    this.link = link;
  }

  @Override
  public Health health() {
    boolean writable = database.failure() == null;
    boolean ok = source.isAlive() && channels.isAlive() && writable;
    return (ok ? Health.up() : Health.down())
        .withDetail("databaseWritable", writable)
        .withDetail("plantConnected", link.isUp())
        .build();
  }
}
