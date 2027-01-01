package dev.industriallab.alarms.notice;

import static dev.industriallab.alarms.notice.QueuedNotice.Status.DELIVERED;
import static dev.industriallab.alarms.notice.QueuedNotice.Status.GROUPED;
import static dev.industriallab.alarms.notice.QueuedNotice.Status.HELD;
import static dev.industriallab.alarms.notice.QueuedNotice.Status.PENDING;
import static org.assertj.core.api.Assertions.assertThat;

import dev.industriallab.alarms.alarm.Alarm;
import dev.industriallab.alarms.notice.NoticePlanner.Route;
import dev.industriallab.alarms.rule.Priority;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class NoticePlannerTest {

  private static final Route ALL = new Route("ALL", Priority.LOW);
  private static final Route URGENT = new Route("URGENT", Priority.HIGH);

  @TempDir Path directory;
  private NoticeFixture app;

  @BeforeEach
  void open() {
    app = new NoticeFixture(directory, ALL, URGENT);
  }

  @AfterEach
  void close() {
    app.close();
  }

  private boolean summarize() {
    return app.planner.summarize(app.clock.instant());
  }

  @Test
  void aFloodIsAFewNoticesAndASummary() {
    app.raise(200, Priority.MEDIUM);
    assertThat(app.count("ALL", PENDING)).isEqualTo(3);
    assertThat(app.count("ALL", HELD)).isEqualTo(197);
    assertThat(summarize()).isFalse();
    app.clock.advance(NoticeFixture.WINDOW.minusMillis(1));
    assertThat(summarize()).isFalse();
    app.clock.advance(Duration.ofMillis(1));
    assertThat(summarize()).isTrue();

    assertThat(app.count("ALL", HELD)).isZero();
    // The page of the search ends before the first ones.
    assertThat(app.store.search(List.of(GROUPED), "ALL", null, 0, 1).total()).isEqualTo(197);
    Notice.Summary summary = app.summaries("ALL").getFirst().summary();
    assertThat(summary.total()).isEqualTo(197);
    assertThat(summary.items()).hasSize(20);
    assertThat(summary.omitted()).isEqualTo(177);
    assertThat(app.queue("URGENT")).isEmpty();
    assertThat(summarize()).isFalse();
  }

  @Test
  void aNewCriticalAlarmDoesNotWaitForTheFlood() {
    app.raise(50, Priority.HIGH);
    app.raise(1, Priority.CRITICAL);
    app.raise(50, Priority.HIGH);
    var next = app.store.nextDue("ALL", app.clock.instant()).orElseThrow();
    assertThat(next.notice().priority()).as("the first one to go").isEqualTo(Priority.CRITICAL);
    app.clock.advance(NoticeFixture.WINDOW);
    summarize();
    assertThat(app.summaries("ALL").getFirst().summary().byPriority())
        .as("told on its own, not among the rest")
        .isEqualTo(Map.of(Priority.HIGH, 97));
  }

  @Test
  void criticalOnesDoNotUseUpTheRoomOfTheOthers() {
    app.raise(10, Priority.CRITICAL);
    app.raise(3, Priority.LOW);
    assertThat(app.count("ALL", PENDING)).isEqualTo(13);
    assertThat(app.count("ALL", HELD)).isZero();
  }

  @Test
  void aFloodThatGoesOnIsOneSummaryPerWindowUntilItCalmsDown() {
    for (int second = 0; second < 120; second++) {
      app.raise(1, Priority.LOW);
      app.clock.advance(Duration.ofSeconds(1));
      summarize();
    }
    assertThat(app.count("ALL", PENDING)).as("3 single ones and the summaries").isLessThanOrEqualTo(3 + 4);
    assertThat(app.summaries("ALL").size()).isBetween(3, 4);

    for (int i = 0; i < 61; i++) {
      app.clock.advance(Duration.ofSeconds(1));
      summarize();
    }
    assertThat(app.count("ALL", HELD)).isZero();
    long pending = app.count("ALL", PENDING);
    app.raise(1, Priority.LOW);
    assertThat(app.count("ALL", PENDING)).as("alone again").isEqualTo(pending + 1);
  }

  @Test
  void aSingleHeldNoticeGoesAsItIs() {
    app.raise(4, Priority.LOW);
    app.clock.advance(NoticeFixture.WINDOW);
    assertThat(summarize()).isTrue();
    assertThat(app.summaries("ALL")).isEmpty();
    assertThat(app.count("ALL", PENDING)).isEqualTo(4);
  }

  @Test
  void theSummaryPutsTheMostUrgentFirstAndSaysHowTheyAreNow() {
    app.raise(3, Priority.LOW);
    app.raise(2, Priority.LOW);
    Alarm over = app.alarm(Priority.HIGH);
    app.planner.add(Notice.of(Notice.Kind.RAISED, over, app.clock.instant()), app.clock.instant());
    app.alarms.update(over.normalize(app.clock.instant()));
    app.clock.advance(NoticeFixture.WINDOW);
    summarize();
    Notice notice = app.summaries("ALL").getFirst();
    assertThat(notice.priority()).isEqualTo(Priority.HIGH);
    assertThat(notice.summary().items().getFirst().id()).isEqualTo(over.id());
    assertThat(notice.summary().active()).isEqualTo(2);
    assertThat(NoticeText.of(notice))
        .startsWith("RESUMEN: 3 avisos (1 ALTA, 2 BAJA); 2 siguen activas\n- ALTA: Mensaje de rule-6");
  }

  @Test
  void anEscalationReachesEveryChannel() {
    app.raise(1, Priority.LOW);
    assertThat(app.queue("URGENT")).isEmpty();
    var now = app.clock.instant();
    app.planner.add(Notice.of(Notice.Kind.ESCALATED, app.alarm(Priority.LOW), now), now);
    assertThat(app.queue("URGENT")).hasSize(1);
  }

  @Test
  void whatIsHeldSurvivesARestart() {
    app.raise(10, Priority.LOW);
    NoticePlanner restarted = app.planner(ALL, URGENT);
    app.clock.advance(NoticeFixture.WINDOW);
    assertThat(restarted.summarize(app.clock.instant())).isTrue();
    assertThat(app.summaries("ALL").getFirst().summary().total()).isEqualTo(7);
  }

  @Test
  void whatWaitsForAChannelNoLongerInUseIsGivenUp() {
    app.raise(5, Priority.HIGH);
    app.store.abandonOthers(List.of("ALL"), app.clock.instant());
    assertThat(app.count("ALL", PENDING)).isEqualTo(3);
    assertThat(app.queue("URGENT"))
        .hasSize(5)
        .allMatch(n -> n.status() == QueuedNotice.Status.FAILED && n.lastError() != null);
    app.store.delivered(app.queue("ALL").getFirst().id(), 1, app.clock.instant());
    assertThat(app.count("ALL", DELIVERED)).isEqualTo(1);
  }
}
