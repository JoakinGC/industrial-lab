package dev.industriallab.gateway.config;

import dev.industriallab.gateway.buffer.DiskBuffer;
import dev.industriallab.gateway.core.LinkMonitor;
import dev.industriallab.gateway.mqtt.MqttPublisher;
import dev.industriallab.gateway.opcua.OpcUaSource;
import java.util.Map;
import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.springframework.stereotype.Component;

/**
 * Down if the gateway itself cannot do its work. A server or a broker that is missing is not a
 * failure of the gateway, and restarting it would not help.
 */
@Component("gateway")
class GatewayHealthIndicator implements HealthIndicator {

  private final OpcUaSource source;
  private final MqttPublisher publisher;
  private final DiskBuffer buffer;
  private final LinkMonitor opcUaLink;
  private final LinkMonitor mqttLink;

  GatewayHealthIndicator(
      OpcUaSource source,
      MqttPublisher publisher,
      DiskBuffer buffer,
      LinkMonitor opcUaLink,
      LinkMonitor mqttLink) {
    this.source = source;
    this.publisher = publisher;
    this.buffer = buffer;
    this.opcUaLink = opcUaLink;
    this.mqttLink = mqttLink;
  }

  @Override
  public Health health() {
    boolean writable = !buffer.stats().failing();
    boolean ok = source.isAlive() && publisher.isAlive() && writable;
    return (ok ? Health.up() : Health.down())
        .withDetail("bufferWritable", writable)
        .withDetail("links", Map.of("OPCUA", opcUaLink.isUp(), "MQTT", mqttLink.isUp()))
        .build();
  }
}
