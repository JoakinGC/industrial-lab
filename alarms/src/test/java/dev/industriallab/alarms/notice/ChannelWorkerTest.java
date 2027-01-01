package dev.industriallab.alarms.notice;

import static dev.industriallab.alarms.notice.QueuedNotice.Status.DELIVERED;
import static dev.industriallab.alarms.notice.QueuedNotice.Status.FAILED;
import static dev.industriallab.alarms.notice.QueuedNotice.Status.PENDING;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.industriallab.alarms.notice.NoticePlanner.Route;
import dev.industriallab.alarms.rule.Priority;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.dao.DataAccessException;

class ChannelWorkerTest {

  private static final Route TEST = new Route("TEST", Priority.LOW);

  /** Fails with what it is told, or else remembers what it was given. */
  private static final class FakeChannel implements Channel {
    final List<Long> sent = new ArrayList<>();
    DeliveryException failure;

    @Override
    public String name() {
      return "TEST";
    }

    @Override
    public String target() {
      return null;
    }

    @Override
    public void send(long id, Notice notice) throws DeliveryException {
      if (failure != null) {
        throw failure;
      }
      sent.add(id);
    }
  }

  @TempDir Path directory;
  private final FakeChannel channel = new FakeChannel();
  private NoticeFixture app;
  private ChannelWorker worker;

  @BeforeEach
  void open() {
    app = new NoticeFixture(directory, TEST);
    var retries = new ChannelWorker.Retries(5, Duration.ofSeconds(10), Duration.ofSeconds(60));
    worker = new ChannelWorker(channel, app.store, retries, app.clock);
  }

  @AfterEach
  void close() {
    app.close();
  }

  private QueuedNotice only() {
    return app.queue("TEST").getFirst();
  }

  @Test
  void theMostUrgentGoesFirstAndEachOneOnce() throws Exception {
    app.raise(2, Priority.LOW);
    app.raise(1, Priority.CRITICAL);
    while (worker.sendNext()) {}
    assertThat(channel.sent).containsExactly(3L, 1L, 2L);
    assertThat(app.queue("TEST")).allMatch(n -> n.status() == DELIVERED && n.attempts() == 1);
    assertThat(worker.health().lastDeliveryAt()).isEqualTo(app.clock.instant());
  }

  @Test
  void eachFailureWaitsLongerAndTheLastOneGivesUp() throws Exception {
    channel.failure = new Channel.DeliveryException("no way");
    app.raise(1, Priority.LOW);
    var waits = new ArrayList<Long>();
    while (true) {
      assertThat(worker.sendNext()).isTrue();
      assertThat(worker.sendNext()).as("not before its time").isFalse();
      QueuedNotice notice = only();
      assertThat(notice.lastError()).isEqualTo("no way");
      if (notice.status() == FAILED) {
        break;
      }
      Instant next = notice.nextAttemptAt();
      Duration wait = Duration.between(app.clock.instant(), next);
      waits.add(wait.toSeconds());
      app.clock.advance(wait);
    }
    assertThat(waits).containsExactly(10L, 20L, 40L, 60L);
    assertThat(only().attempts()).isEqualTo(5);
    assertThat(only().finishedAt()).isEqualTo(app.clock.instant());
    assertThat(app.store.totals("TEST").failed()).isEqualTo(1);
    app.clock.advance(Duration.ofDays(1));
    assertThat(worker.sendNext()).isFalse();
  }

  @Test
  void aNoticeThatFailsDoesNotHoldTheNextOnes() throws Exception {
    channel.failure = new Channel.DeliveryException("not now");
    app.raise(1, Priority.CRITICAL);
    worker.sendNext();
    channel.failure = null;
    app.raise(1, Priority.LOW);
    assertThat(worker.sendNext()).isTrue();
    assertThat(channel.sent).containsExactly(2L);
    app.clock.advance(Duration.ofSeconds(10));
    assertThat(worker.sendNext()).isTrue();
    assertThat(channel.sent).containsExactly(2L, 1L);
    assertThat(only().attempts()).isEqualTo(2);
    assertThat(worker.health().lastError()).as("stays after it is solved").isEqualTo("not now");
  }

  @Test
  void theOtherSideCanAskForMoreTimeWithinReason() throws Exception {
    app.raise(1, Priority.LOW);
    channel.failure = new Channel.DeliveryException("busy", Duration.ofSeconds(45));
    worker.sendNext();
    assertThat(only().nextAttemptAt()).isEqualTo(app.clock.instant().plusSeconds(45));
    app.clock.advance(Duration.ofSeconds(45));
    channel.failure = new Channel.DeliveryException("busy", Duration.ofDays(9));
    worker.sendNext();
    assertThat(only().nextAttemptAt()).isEqualTo(app.clock.instant().plusSeconds(3600));
  }

  @Test
  void anUnwrittenDeliveryIsNotSentAgain() throws Exception {
    app.raise(1, Priority.LOW);
    execute("CREATE TRIGGER broken BEFORE UPDATE ON notices BEGIN SELECT RAISE(ABORT, 'full'); END");
    for (int i = 0; i < 3; i++) {
      assertThatThrownBy(worker::sendNext).isInstanceOf(DataAccessException.class);
    }
    assertThat(channel.sent).hasSize(1);
    assertThat(only().status()).isEqualTo(PENDING);
    execute("DROP TRIGGER broken");
    assertThat(worker.sendNext()).isFalse();
    assertThat(channel.sent).hasSize(1);
    assertThat(only().status()).isEqualTo(DELIVERED);
  }

  private void execute(String sql) throws Exception {
    try (var connection =
            DriverManager.getConnection("jdbc:sqlite:" + directory.resolve("alarms.db"));
        var statement = connection.createStatement()) {
      statement.execute(sql);
    }
  }
}
