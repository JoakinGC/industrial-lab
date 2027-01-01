package dev.industriallab.alarms.config;

import dev.industriallab.alarms.config.AlarmsProperties.Notices;
import dev.industriallab.alarms.core.Backoff;
import dev.industriallab.alarms.core.LinkMonitor;
import dev.industriallab.alarms.engine.AlarmEngine;
import dev.industriallab.alarms.notice.Channel;
import dev.industriallab.alarms.notice.ChannelWorker;
import dev.industriallab.alarms.notice.Channels;
import dev.industriallab.alarms.notice.LogChannel;
import dev.industriallab.alarms.notice.NoticePlanner;
import dev.industriallab.alarms.notice.NoticePlanner.Grouping;
import dev.industriallab.alarms.notice.NoticePlanner.Route;
import dev.industriallab.alarms.notice.TelegramChannel;
import dev.industriallab.alarms.notice.WebhookChannel;
import dev.industriallab.alarms.opcua.OpcUaSource;
import dev.industriallab.alarms.store.AlarmStore;
import dev.industriallab.alarms.store.Database;
import dev.industriallab.alarms.store.NoticeStore;
import java.net.URI;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Puts the pieces together. {@link AlarmsRunner} starts and stops them. */
@Configuration(proxyBeanMethods = false)
class AlarmsConfiguration {

  @Bean
  Clock clock() {
    return Clock.systemUTC();
  }

  @Bean
  Database database(AlarmsProperties properties, Clock clock) {
    return Database.open(properties.database(), clock);
  }

  @Bean
  AlarmStore alarmStore(Database database) {
    return new AlarmStore(database);
  }

  @Bean
  NoticeStore noticeStore(Database database) {
    return new NoticeStore(database);
  }

  @Bean
  LinkMonitor link(AlarmsProperties properties, Clock clock) {
    return new LinkMonitor("OPCUA", properties.opcua().endpoint(), clock);
  }

  @Bean(destroyMethod = "")
  Channels channels(AlarmsProperties properties, NoticeStore store, Clock clock) {
    Notices notices = properties.notices();
    var retries =
        new ChannelWorker.Retries(
            notices.attempts(), notices.retry().minDelay(), notices.retry().maxDelay());
    var channels = new ArrayList<Channel>();
    if (notices.log().enabled()) {
      channels.add(new LogChannel());
    }
    var webhook = notices.webhook();
    if (AlarmsProperties.hasText(webhook.url())) {
      String token = AlarmsProperties.hasText(webhook.token()) ? webhook.token().value() : null;
      channels.add(
          new WebhookChannel(URI.create(webhook.url().value()), token, notices.timeout()));
    }
    var telegram = notices.telegram();
    if (telegram.missing() == null) {
      channels.add(
          new TelegramChannel(
              URI.create(telegram.apiUrl()),
              telegram.token().value(),
              telegram.chatId().value(),
              notices.timeout()));
    }
    return new Channels(
        channels.stream().map(c -> new ChannelWorker(c, store, retries, clock)).toList(),
        store,
        clock);
  }

  @Bean
  NoticePlanner noticePlanner(
      AlarmsProperties properties, Channels channels, NoticeStore store, Database database) {
    Notices notices = properties.notices();
    List<Route> routes =
        channels.workers().stream()
            .map(worker -> worker.channel().name())
            .map(
                name ->
                    new Route(
                        name,
                        switch (name) {
                          case "WEBHOOK" -> notices.webhook().minPriority();
                          case "TELEGRAM" -> notices.telegram().minPriority();
                          default -> notices.log().minPriority();
                        }))
            .toList();
    var grouping = new Grouping(notices.group().window(), notices.group().maxSingle());
    return new NoticePlanner(routes, grouping, store, database);
  }

  @Bean
  AlarmEngine alarmEngine(
      AlarmsProperties properties,
      Database database,
      AlarmStore store,
      NoticePlanner planner,
      Channels channels,
      Clock clock) {
    return new AlarmEngine(
        properties.resolvedTags(),
        properties.resolvedRules(),
        database,
        store,
        planner,
        channels::wakeUp,
        new AlarmEngine.Settings(properties.maxSilence(), properties.retention()),
        clock);
  }

  @Bean(destroyMethod = "")
  OpcUaSource opcUaSource(
      AlarmsProperties properties, AlarmEngine engine, LinkMonitor link, Clock clock) {
    var opcua = properties.opcua();
    return new OpcUaSource(
        new OpcUaSource.Settings(
            URI.create(opcua.endpoint()), opcua.publishingInterval(), opcua.keepAlive()),
        properties.resolvedTags(),
        engine,
        link,
        new Backoff(properties.reconnect().minDelay(), properties.reconnect().maxDelay()),
        clock);
  }
}
