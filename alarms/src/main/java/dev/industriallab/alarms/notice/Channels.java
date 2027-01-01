package dev.industriallab.alarms.notice;

import dev.industriallab.alarms.store.NoticeStore;
import java.time.Clock;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** The channels in use, each with its own worker so that none waits for another. */
public final class Channels {

  private static final Logger log = LoggerFactory.getLogger(Channels.class);

  private final List<ChannelWorker> workers;
  private final NoticeStore store;
  private final Clock clock;

  public Channels(List<ChannelWorker> workers, NoticeStore store, Clock clock) {
    this.workers = List.copyOf(workers);
    this.store = store;
    this.clock = clock;
  }

  public List<ChannelWorker> workers() {
    return workers;
  }

  public void start() {
    List<String> names = workers.stream().map(worker -> worker.channel().name()).toList();
    int abandoned = store.abandonOthers(names, clock.instant());
    if (abandoned > 0) {
      log.warn("{} notices given up: their channels are no longer enabled", abandoned);
    }
    workers.forEach(ChannelWorker::start);
  }

  public void wakeUp() {
    workers.forEach(ChannelWorker::wakeUp);
  }

  public void stop() {
    workers.forEach(ChannelWorker::stop);
  }

  public boolean isAlive() {
    return workers.stream().allMatch(ChannelWorker::isAlive);
  }
}
