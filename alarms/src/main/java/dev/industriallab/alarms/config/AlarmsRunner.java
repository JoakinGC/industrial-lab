package dev.industriallab.alarms.config;

import dev.industriallab.alarms.engine.AlarmEngine;
import dev.industriallab.alarms.notice.Channels;
import dev.industriallab.alarms.opcua.OpcUaSource;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;

/** Ties the engine, the plant and the channels to the life of the application. */
@Component
class AlarmsRunner implements SmartLifecycle {

  private static final Logger log = LoggerFactory.getLogger(AlarmsRunner.class);
  private static final long TICK_MS = 200;

  private final AlarmsProperties properties;
  private final AlarmEngine engine;
  private final OpcUaSource source;
  private final Channels channels;
  private volatile ScheduledExecutorService ticker;

  AlarmsRunner(
      AlarmsProperties properties, AlarmEngine engine, OpcUaSource source, Channels channels) {
    this.properties = properties;
    this.engine = engine;
    this.source = source;
    this.channels = channels;
  }

  @Override
  public void start() {
    log.info(
        "Watching {} rules on {}; notices by {}",
        properties.rules().size(),
        properties.opcua().endpoint(),
        channels.workers().stream().map(worker -> worker.channel().name()).toList());
    var telegram = properties.notices().telegram();
    if (telegram.missing() != null
        && (AlarmsProperties.hasText(telegram.token())
            || AlarmsProperties.hasText(telegram.chatId()))) {
      log.warn("Telegram is not enabled: {}", telegram.missing());
    }
    engine.start();
    channels.start();
    source.start();
    ticker =
        Executors.newSingleThreadScheduledExecutor(
            Thread.ofPlatform().name("alarm-engine").daemon().factory());
    ticker.scheduleWithFixedDelay(this::tick, 0, TICK_MS, TimeUnit.MILLISECONDS);
  }

  private void tick() {
    try {
      engine.tick();
    } catch (RuntimeException e) {
      // An exception out of here would silently stop the schedule.
      log.error("The engine failed", e);
    }
  }

  @Override
  public void stop() {
    ticker.shutdown();
    ticker = null;
    engine.stop();
    source.stop();
    channels.stop();
  }

  @Override
  public boolean isRunning() {
    return ticker != null;
  }
}
