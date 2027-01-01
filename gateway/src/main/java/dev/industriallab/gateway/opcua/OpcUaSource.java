package dev.industriallab.gateway.opcua;

import dev.industriallab.gateway.core.Backoff;
import dev.industriallab.gateway.core.Collector;
import dev.industriallab.gateway.core.LinkMonitor;
import dev.industriallab.gateway.core.Tag;
import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Keeps a subscription to every tag for as long as it runs.
 *
 * <p>Whatever goes wrong with the connection, the answer is the same: throw everything away and
 * start again from the beginning, reading the namespace indexes too. It costs what changed during
 * the outage, but it is right in every case: cut cable, expired session, restarted server.
 */
public final class OpcUaSource {

  /**
   * @param publishingInterval how often the server sends what it has sampled.
   * @param keepAlive how often an idle connection is checked.
   */
  public record Settings(URI endpoint, Duration publishingInterval, Duration keepAlive) {}

  private static final Logger log = LoggerFactory.getLogger(OpcUaSource.class);

  /** How often the tags the server did not accept are tried again. */
  private static final Duration TAG_RETRY = Duration.ofSeconds(30);

  private final Settings settings;
  private final List<Tag> tags;
  private final Collector collector;
  private final LinkMonitor link;
  private final Runnable onLinkChange;
  private final Backoff backoff;
  private final ValueConverter converter;
  private final CountDownLatch stopping = new CountDownLatch(1);
  private final Thread worker =
      Thread.ofPlatform().name("opcua-source").daemon().unstarted(this::run);

  /**
   * @param onLinkChange called when the link comes up, goes down or fails again.
   */
  public OpcUaSource(
      Settings settings,
      List<Tag> tags,
      Collector collector,
      LinkMonitor link,
      Runnable onLinkChange,
      Backoff backoff,
      Clock clock) {
    this.settings = settings;
    this.tags = tags;
    this.collector = collector;
    this.link = link;
    this.onLinkChange = onLinkChange;
    this.backoff = backoff;
    this.converter = new ValueConverter(clock);
  }

  public void start() {
    worker.start();
  }

  public void stop() {
    stopping.countDown();
    worker.interrupt();
    try {
      worker.join(Duration.ofSeconds(4));
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
  }

  public boolean isAlive() {
    return worker.isAlive();
  }

  private void run() {
    while (stopping.getCount() > 0) {
      var session = new OpcUaSession(settings, tags, collector, converter);
      try {
        session.open();
        link.up();
        onLinkChange.run();
        backoff.reset();
        String reason = session.awaitLoss(TAG_RETRY);
        session.discard();
        link.down(reason);
      } catch (InterruptedException e) {
        break;
      } catch (Exception | LinkageError e) {
        session.discard();
        link.down(LinkMonitor.describe(e));
        log.debug("Cannot connect", e);
      } finally {
        session.close(stopping.getCount() == 0);
      }
      // Also if it has never connected: a previous run may have left good values in the broker.
      collector.disconnected();
      onLinkChange.run();
      try {
        stopping.await(backoff.next(), TimeUnit.MILLISECONDS);
      } catch (InterruptedException e) {
        break;
      }
    }
    link.closed();
  }
}
