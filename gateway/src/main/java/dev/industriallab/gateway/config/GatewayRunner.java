package dev.industriallab.gateway.config;

import dev.industriallab.gateway.buffer.DiskBuffer;
import dev.industriallab.gateway.core.LinkMonitor;
import dev.industriallab.gateway.mqtt.MqttPublisher;
import dev.industriallab.gateway.opcua.OpcUaSource;
import java.io.IOException;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;

/** Ties both connections to the life of the application, which does not wait for them. */
@Component
class GatewayRunner implements SmartLifecycle {

  private static final Logger log = LoggerFactory.getLogger(GatewayRunner.class);

  private final OpcUaSource source;
  private final MqttPublisher publisher;
  private final DiskBuffer buffer;
  private final GatewayProperties properties;
  private volatile ScheduledExecutorService syncer;

  GatewayRunner(
      OpcUaSource source,
      MqttPublisher publisher,
      DiskBuffer buffer,
      GatewayProperties properties) {
    this.source = source;
    this.publisher = publisher;
    this.buffer = buffer;
    this.properties = properties;
  }

  @Override
  public void start() {
    log.info(
        "Publishing {} tags of {} to {}",
        properties.tags().size(),
        properties.opcua().endpoint(),
        properties.topic("#"));
    if (!GatewayProperties.isBlank(properties.mqtt().username())
        && !properties.mqtt().tls().enabled()) {
      log.warn("The MQTT password travels unencrypted, because TLS is not enabled");
    }
    publisher.start();
    source.start();
    syncer =
        Executors.newSingleThreadScheduledExecutor(
            Thread.ofPlatform().name("buffer-sync").daemon().factory());
    syncer.scheduleWithFixedDelay(this::sync, 1, 1, TimeUnit.SECONDS);
  }

  private void sync() {
    try {
      buffer.sync();
    } catch (IOException | RuntimeException e) {
      // An exception out of here would silently stop the schedule.
      log.warn("Cannot force the buffer to disk: {}", LinkMonitor.describe(e));
    }
  }

  @Override
  public void stop() {
    source.stop();
    publisher.stop();
    syncer.shutdown();
    syncer = null;
  }

  @Override
  public boolean isRunning() {
    return syncer != null;
  }
}
