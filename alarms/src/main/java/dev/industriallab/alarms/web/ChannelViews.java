package dev.industriallab.alarms.web;

import dev.industriallab.alarms.config.AlarmsProperties;
import dev.industriallab.alarms.notice.ChannelWorker;
import dev.industriallab.alarms.notice.Channels;
import dev.industriallab.alarms.rule.Priority;
import dev.industriallab.alarms.store.NoticeStore;
import dev.industriallab.alarms.web.StatusView.ChannelView;
import dev.industriallab.alarms.web.StatusView.ErrorView;
import java.util.List;
import org.springframework.stereotype.Component;

/** Every channel there is, also those not enabled, and how it is doing. */
@Component
class ChannelViews {

  private final AlarmsProperties.Notices settings;
  private final Channels channels;
  private final NoticeStore store;

  ChannelViews(AlarmsProperties properties, Channels channels, NoticeStore store) {
    this.settings = properties.notices();
    this.channels = channels;
    this.store = store;
  }

  List<ChannelView> all() {
    return List.of(
        view("LOG", settings.log().minPriority(), "It is turned off in the settings"),
        view("WEBHOOK", settings.webhook().minPriority(), "It has no address"),
        view("TELEGRAM", settings.telegram().minPriority(), settings.telegram().missing()));
  }

  private ChannelView view(String name, Priority minPriority, String disabledReason) {
    NoticeStore.Totals totals = store.totals(name);
    ChannelWorker worker =
        channels.workers().stream()
            .filter(w -> w.channel().name().equals(name))
            .findFirst()
            .orElse(null);
    if (worker == null) {
      return new ChannelView(
          name, false, disabledReason, null, minPriority.name(), totals.waiting(),
          totals.failed(), null, null);
    }
    ChannelWorker.Health health = worker.health();
    return new ChannelView(
        name,
        true,
        null,
        worker.channel().target(),
        minPriority.name(),
        totals.waiting(),
        totals.failed(),
        health.lastDeliveryAt(),
        health.lastError() == null
            ? null
            : new ErrorView(health.lastError(), health.lastErrorAt()));
  }
}
