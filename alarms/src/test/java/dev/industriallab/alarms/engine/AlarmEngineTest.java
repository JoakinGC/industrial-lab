package dev.industriallab.alarms.engine;

import static dev.industriallab.alarms.alarm.AlarmState.ACTIVE_ACKED;
import static dev.industriallab.alarms.alarm.AlarmState.ACTIVE_UNACKED;
import static dev.industriallab.alarms.alarm.AlarmState.CLOSED;
import static dev.industriallab.alarms.alarm.AlarmState.NORMAL_UNACKED;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.industriallab.alarms.AlarmsException;
import dev.industriallab.alarms.AlarmsException.Reason;
import dev.industriallab.alarms.MutableClock;
import dev.industriallab.alarms.alarm.Alarm;
import dev.industriallab.alarms.alarm.AlarmEvent.Type;
import dev.industriallab.alarms.rule.Condition;
import dev.industriallab.alarms.rule.Rule;
import dev.industriallab.alarms.rule.Rules;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class AlarmEngineTest {

  private static final Rule HIGH = Rules.high("high", "Level", 90, 3);

  @TempDir Path directory;
  private final MutableClock clock = new MutableClock();
  private EngineFixture app;

  private void start(Rule... rules) {
    app = new EngineFixture(directory, clock, rules);
  }

  /** Kill and start again. */
  private void restart(Rule... rules) {
    app.close();
    start(rules);
  }

  @AfterEach
  void close() {
    app.close();
  }

  // --- Life of an alarm

  @Test
  void fromRaisedToClosed() {
    start(Rules.delayed(HIGH, 5, 10));
    app.connected();
    app.value("Level", 95.0);
    app.seconds(4);
    assertThat(app.open()).isEmpty();
    app.seconds(1);
    Instant raised = clock.instant();
    Alarm alarm = app.alarm();
    assertThat(alarm.state()).isEqualTo(ACTIVE_UNACKED);
    assertThat(alarm.raisedAt()).isEqualTo(raised);
    assertThat(alarm.raisedValue()).isEqualTo(95.0);

    app.engine.acknowledge(alarm.id(), " Ana ", " voy ");
    assertThat(app.state()).isEqualTo(ACTIVE_ACKED);
    app.value("Level", 88.0);
    app.seconds(60);
    assertThat(app.state()).as("within the hysteresis").isEqualTo(ACTIVE_ACKED);
    app.value("Level", 86.0);
    app.seconds(9);
    assertThat(app.state()).isEqualTo(ACTIVE_ACKED);
    app.seconds(1);
    assertThat(app.open()).isEmpty();

    Alarm closed = app.store.find(alarm.id()).orElseThrow();
    assertThat(closed.state()).isEqualTo(CLOSED);
    assertThat(closed.closedAt()).isEqualTo(clock.instant());
    assertThat(closed.acknowledgement().by()).isEqualTo("Ana");
    assertThat(closed.acknowledgement().comment()).isEqualTo("voy");
    assertThat(app.events(alarm.id()))
        .containsExactly(Type.RAISED, Type.NOTIFIED, Type.ACKNOWLEDGED, Type.NORMALIZED);
  }

  @Test
  void activeAgainBeforeBeingAcknowledgedIsTheSameAlarmWithoutAnotherNotice() {
    start(HIGH);
    app.connected();
    app.value("Level", 95.0);
    long id = app.alarm().id();
    app.value("Level", 50.0);
    assertThat(app.state()).isEqualTo(NORMAL_UNACKED);
    app.seconds(1);
    app.value("Level", 97.0);
    assertThat(app.state()).isEqualTo(ACTIVE_UNACKED);
    assertThat(app.alarm().id()).isEqualTo(id);
    assertThat(app.alarm().occurrences()).isEqualTo(2);
    assertThat(app.alarm().raisedValue()).isEqualTo(95.0);
    assertThat(app.alarm().activatedAt()).isEqualTo(clock.instant());
    assertThat(app.told()).containsExactly("RAISED " + id);
  }

  @Test
  void activeAgainAfterBeingClosedIsANewAlarm() {
    start(HIGH);
    app.connected();
    app.value("Level", 95.0);
    long first = app.alarm().id();
    app.value("Level", 50.0);
    app.engine.acknowledge(first, "Ana", null);
    assertThat(app.open()).isEmpty();
    app.value("Level", 95.0);
    long second = app.alarm().id();
    assertThat(second).isNotEqualTo(first);
    assertThat(app.told()).containsExactly("RAISED " + first, "RAISED " + second);
  }

  @Test
  void acknowledgingTwiceKeepsTheFirstOne() {
    start(HIGH);
    app.connected();
    app.value("Level", 95.0);
    long id = app.alarm().id();
    app.engine.acknowledge(id, "Ana", "voy");
    Instant when = clock.instant();
    app.seconds(5);
    Alarm again = app.engine.acknowledge(id, "Luis", "yo también");
    assertThat(again.state()).isEqualTo(ACTIVE_ACKED);
    assertThat(again.acknowledgement().by()).isEqualTo("Ana");
    assertThat(again.acknowledgement().at()).isEqualTo(when);
    assertThat(app.events(id)).filteredOn(Type.ACKNOWLEDGED::equals).hasSize(1);
  }

  @Test
  void aClosedAlarmOrOneThatDoesNotExistCannotBeAcknowledged() {
    start(HIGH);
    app.connected();
    app.value("Level", 95.0);
    long id = app.alarm().id();
    app.value("Level", 50.0);
    app.engine.acknowledge(id, "Ana", null);
    assertReason(Reason.CONFLICT, () -> app.engine.acknowledge(id, "Ana", null));
    assertReason(Reason.NOT_FOUND, () -> app.engine.acknowledge(999, "Ana", null));
    assertThat(app.store.find(id).orElseThrow().state()).isEqualTo(CLOSED);
  }

  @Test
  void acknowledgingNeedsAReasonableName() {
    start(HIGH);
    app.connected();
    app.value("Level", 95.0);
    long id = app.alarm().id();
    for (String name : new String[] {null, "  ", "x".repeat(81), "a\nb", "a\u0007"}) {
      assertReason(Reason.INVALID, () -> app.engine.acknowledge(id, name, null));
    }
    assertReason(Reason.INVALID, () -> app.engine.acknowledge(id, "Ana", "x".repeat(501)));
    assertThat(app.state()).isEqualTo(ACTIVE_UNACKED);
  }

  @Test
  void acknowledgingDoesNotInterruptTheWaitToReturnToNormal() {
    start(Rules.delayed(HIGH, 0, 10));
    app.connected();
    app.value("Level", 95.0);
    app.value("Level", 50.0);
    app.seconds(9);
    app.engine.acknowledge(app.alarm().id(), "Ana", null);
    app.seconds(1);
    assertThat(app.open()).isEmpty();
  }

  @Test
  void anOscillationDoesNotFillTheHistory() {
    start(HIGH);
    app.connected();
    for (int i = 0; i < 300; i++) {
      app.value("Level", 95.0);
      app.value("Level", 50.0);
    }
    assertThat(app.alarm().occurrences()).isEqualTo(300);
    assertThat(app.store.events(app.alarm().id())).hasSizeLessThan(210);
    assertThat(app.told()).hasSize(1);
  }

  // --- Values that are not reliable, and lost communication

  @Test
  void aBadValueNeitherEndsAnAlarmNorRaisesIt() {
    start(HIGH);
    app.connected();
    app.bad("Level");
    app.seconds(60);
    assertThat(app.open()).isEmpty();
    app.value("Level", 95.0);
    app.bad("Level");
    app.seconds(3600);
    assertThat(app.state()).isEqualTo(ACTIVE_UNACKED);
    assertThat(app.engine.open().getFirst().condition()).isEqualTo(Condition.UNKNOWN);
    app.value("Level", 50.0);
    assertThat(app.state()).isEqualTo(NORMAL_UNACKED);
  }

  @Test
  void aBadValueStartsAgainTheWaitToReturnToNormal() {
    start(Rules.delayed(HIGH, 0, 10));
    app.connected();
    app.value("Level", 95.0);
    app.value("Level", 50.0);
    app.seconds(9);
    app.bad("Level");
    app.seconds(20);
    app.value("Level", 50.0);
    app.seconds(9);
    assertThat(app.state()).isEqualTo(ACTIVE_UNACKED);
    app.seconds(1);
    assertThat(app.state()).isEqualTo(NORMAL_UNACKED);
  }

  @Test
  void lostCommunicationIsOneAlarmAndLeavesTheOthersAsTheyWere() {
    start(
        Rules.noCommunication("link"),
        HIGH,
        Rules.low("low", "Pressure", 1, 0),
        Rules.badQuality("level-bad", "Level"),
        Rules.badQuality("pressure-bad", "Pressure"));
    app.connected();
    app.value("Level", 95.0);
    app.value("Pressure", 2.0);
    app.engine.disconnected();
    app.seconds(3600);
    assertThat(app.open())
        .extracting(alarm -> alarm.source().ruleId())
        .containsExactly("link", "high");
    assertThat(app.open()).allMatch(alarm -> alarm.state() == ACTIVE_UNACKED);

    app.engine.connected();
    assertThat(app.open()).filteredOn(a -> a.source().ruleId().equals("high"))
        .as("nothing is known yet")
        .allMatch(alarm -> alarm.state() == ACTIVE_UNACKED);
    app.value("Level", 50.0);
    assertThat(app.open()).allMatch(alarm -> alarm.state() == NORMAL_UNACKED).hasSize(2);
  }

  @Test
  void aShortCutIsForgiven() {
    start(Rules.delayed(Rules.noCommunication("link"), 10, 5));
    app.connected();
    app.engine.disconnected();
    app.seconds(9);
    app.engine.connected();
    app.seconds(60);
    assertThat(app.open()).isEmpty();
  }

  @Test
  void aPlantThatNeverAnsweredIsALostCommunicationToo() {
    start(Rules.delayed(Rules.noCommunication("link"), 10, 5));
    app.seconds(11);
    assertThat(app.state()).isEqualTo(ACTIVE_UNACKED);
  }

  @Test
  void aTagThatCannotBeReadHasBadQuality() {
    start(Rules.badQuality("level-bad", "Level"));
    app.connected();
    app.engine.unreadable(app.engine.tags().getFirst().tag(), "no such node");
    assertThat(app.state()).isEqualTo(ACTIVE_UNACKED);
    assertThat(app.engine.tags().getFirst().error()).isEqualTo("no such node");
  }

  // --- Restarts

  @Test
  void afterARestartOpenAlarmsGoOnWithoutBeingToldAgain() {
    Rule[] rules = {HIGH, Rules.low("low", "Pressure", 1, 0), Rules.bool("stop", "Running", false, null)};
    start(rules);
    app.connected();
    app.value("Level", 95.0);
    app.value("Pressure", 0.5);
    app.value("Running", false);
    app.value("Pressure", 2.0);
    long acked = app.open().stream().filter(a -> a.source().ruleId().equals("stop")).findFirst().orElseThrow().id();
    app.engine.acknowledge(acked, "Ana", null);
    var before = app.open();
    var told = app.told();
    assertThat(before)
        .extracting(Alarm::state)
        .containsExactlyInAnyOrder(ACTIVE_UNACKED, NORMAL_UNACKED, ACTIVE_ACKED);

    restart(rules);
    assertThat(app.open()).isEqualTo(before);
    app.seconds(5);
    app.connected();
    app.value("Level", 96.0);
    app.value("Pressure", 2.0);
    app.value("Running", false);
    app.seconds(5);
    assertThat(app.open()).isEqualTo(before);
    assertThat(app.all()).hasSize(3);
    assertThat(app.told()).isEqualTo(told);

    app.value("Running", true);
    assertThat(app.store.find(acked).orElseThrow().state()).isEqualTo(CLOSED);
  }

  @Test
  void anAlarmThatEndedWhileTheApplicationWasStoppedReturnsToNormal() {
    start(HIGH);
    app.connected();
    app.value("Level", 95.0);
    restart(HIGH);
    app.connected();
    app.value("Level", 50.0);
    assertThat(app.state()).isEqualTo(NORMAL_UNACKED);
  }

  @Test
  void theEscalationIsNotLostNorRepeatedByRestarts() {
    start(HIGH);
    app.connected();
    app.value("Level", 95.0);
    long id = app.alarm().id();
    app.seconds(300);
    restart(HIGH);
    app.seconds(299);
    assertThat(app.told()).containsExactly("RAISED " + id);
    app.seconds(1);
    assertThat(app.told()).containsExactly("RAISED " + id, "ESCALATED " + id);
    restart(HIGH);
    app.seconds(1200);
    assertThat(app.told()).hasSize(2);
  }

  @Test
  void anAlarmWhoseRuleIsRemovedDoesNotStayActiveForever() {
    Rule other = Rules.low("low", "Pressure", 1, 0);
    start(HIGH, other);
    app.connected();
    app.value("Level", 95.0);
    app.value("Pressure", 0.0);
    long level = app.open().stream().filter(a -> a.source().ruleId().equals("high")).findFirst().orElseThrow().id();
    long pressure = app.open().stream().filter(a -> a.source().ruleId().equals("low")).findFirst().orElseThrow().id();
    app.engine.acknowledge(pressure, "Ana", null);

    restart(Rules.badQuality("another", "Running"));
    assertThat(app.alarm().id()).isEqualTo(level);
    assertThat(app.state()).as("somebody still has to see it").isEqualTo(NORMAL_UNACKED);
    assertThat(app.store.find(pressure).orElseThrow().state()).isEqualTo(CLOSED);
    app.engine.acknowledge(level, "Ana", null);
    assertThat(app.open()).isEmpty();
  }

  @Test
  void theDisconnectionOfAnOrderlyStopIsNotAnAlarm() {
    start(Rules.noCommunication("link"));
    app.connected();
    app.engine.stop();
    app.engine.disconnected();
    app.seconds(5);
    assertThat(app.open()).isEmpty();
  }

  // --- Escalation

  @Test
  void anAlarmNobodyAcknowledgesIsEscalatedOnce() {
    start(HIGH);
    app.connected();
    app.value("Level", 95.0);
    long id = app.alarm().id();
    app.value("Level", 50.0);
    app.seconds(599);
    assertThat(app.told()).containsExactly("RAISED " + id);
    app.seconds(1);
    assertThat(app.told()).as("also if it is over: nobody has seen it")
        .containsExactly("RAISED " + id, "ESCALATED " + id);
    app.seconds(3600);
    assertThat(app.told()).hasSize(2);
  }

  @Test
  void anAcknowledgedAlarmIsNotEscalated() {
    start(HIGH);
    app.connected();
    app.value("Level", 95.0);
    app.seconds(599);
    app.engine.acknowledge(app.alarm().id(), "Ana", null);
    app.seconds(3600);
    assertThat(app.told()).hasSize(1);
  }

  // --- Silences

  @Test
  void aSilencedAlarmIsRecordedAndToldWhenTheSilenceExpiresIfItIsStillActive() {
    start(HIGH);
    app.connected();
    app.engine.silence("high", Duration.ofMinutes(30), "mantenimiento", "Ana");
    app.value("Level", 95.0);
    long id = app.alarm().id();
    app.seconds(30 * 60 - 1);
    assertThat(app.told()).as("neither raised nor escalated").isEmpty();
    app.seconds(1);
    assertThat(app.told()).containsExactly("RAISED " + id);
    assertThat(app.engine.silences()).isEmpty();
    app.seconds(599);
    assertThat(app.told()).as("the escalation counts from the notice").hasSize(1);
    app.seconds(1);
    assertThat(app.told()).containsExactly("RAISED " + id, "ESCALATED " + id);
  }

  @Test
  void whatCameAndWentDuringASilenceIsNotTold() {
    start(HIGH);
    app.connected();
    app.engine.silence("high", Duration.ofMinutes(30), "mantenimiento", "Ana");
    app.value("Level", 95.0);
    app.value("Level", 50.0);
    app.seconds(7200);
    assertThat(app.told()).isEmpty();
    assertThat(app.state()).isEqualTo(NORMAL_UNACKED);
    app.value("Level", 95.0);
    assertThat(app.told()).as("active again, now without silence").hasSize(1);
  }

  @Test
  void aSilenceOnlyAffectsItsRuleAndSurvivesARestart() {
    Rule other = Rules.low("low", "Pressure", 1, 0);
    start(HIGH, other);
    app.engine.silence("high", Duration.ofMinutes(30), "mantenimiento", "Ana");
    restart(HIGH, other);
    app.connected();
    app.value("Level", 95.0);
    app.value("Pressure", 0.0);
    assertThat(app.told()).hasSize(1);
    assertThat(app.engine.silences()).hasSize(1);
  }

  @Test
  void removingASilenceTellsAtOnceWhatIsActive() {
    start(HIGH);
    app.connected();
    var silence = app.engine.silence("high", Duration.ofMinutes(30), "mantenimiento", "Ana");
    app.value("Level", 95.0);
    var ended = app.engine.endSilence(silence.id(), "Luis");
    assertThat(ended.endedBy()).isEqualTo("Luis");
    assertThat(app.told()).hasSize(1);
    assertReason(Reason.CONFLICT, () -> app.engine.endSilence(silence.id(), "Luis"));
    assertReason(Reason.NOT_FOUND, () -> app.engine.endSilence(999, "Luis"));
  }

  @Test
  void aNewSilenceReplacesTheOneThereIsWithoutAGap() {
    start(HIGH);
    app.connected();
    app.value("Pressure", 0.0);
    var first = app.engine.silence("high", Duration.ofMinutes(5), "uno", "Ana");
    app.value("Level", 95.0);
    app.engine.silence("high", Duration.ofMinutes(60), "dos", "Luis");
    app.seconds(3599);
    assertThat(app.told()).isEmpty();
    assertThat(app.engine.silences()).extracting("reason").containsExactly("dos");
    assertThat(app.store.findSilence(first.id()).orElseThrow().endedBy()).isEqualTo("Luis");
  }

  @Test
  void aSilenceNeedsAnEndAReasonAnAuthorAndARule() {
    start(HIGH);
    Duration hour = Duration.ofHours(1);
    assertReason(Reason.INVALID, () -> app.engine.silence("high", null, "x", "Ana"));
    assertReason(Reason.INVALID, () -> app.engine.silence("high", Duration.ZERO, "x", "Ana"));
    assertReason(Reason.INVALID, () -> app.engine.silence("high", Duration.ofHours(25), "x", "Ana"));
    assertReason(Reason.INVALID, () -> app.engine.silence("high", hour, " ", "Ana"));
    assertReason(Reason.INVALID, () -> app.engine.silence("high", hour, "x", null));
    assertReason(Reason.INVALID, () -> app.engine.silence(null, hour, "x", "Ana"));
    assertReason(Reason.NOT_FOUND, () -> app.engine.silence("nope", hour, "x", "Ana"));
    assertThat(app.engine.silences()).isEmpty();
  }

  // --- The database

  @Test
  void aChangeThatCannotBeWrittenIsTriedAgain() throws Exception {
    start(HIGH);
    app.connected();
    execute("CREATE TRIGGER broken BEFORE INSERT ON notices BEGIN SELECT RAISE(ABORT, 'full'); END");
    app.value("Level", 95.0);
    assertThat(app.alarm().notifiedAt()).isNull();
    assertThat(app.database.failure().message()).contains("full");
    app.seconds(3);
    assertThat(app.told()).isEmpty();
    execute("CREATE TRIGGER broken2 BEFORE UPDATE ON alarms BEGIN SELECT RAISE(ABORT, 'full'); END");
    app.value("Level", 50.0);
    assertThat(app.state()).as("what is not written has not happened").isEqualTo(ACTIVE_UNACKED);

    execute("DROP TRIGGER broken");
    execute("DROP TRIGGER broken2");
    app.value("Level", 95.0);
    app.seconds(1);
    assertThat(app.told()).hasSize(1);
    assertThat(app.database.failure()).isNull();
    assertThat(app.events(app.alarm().id())).containsExactly(Type.RAISED, Type.NOTIFIED);
  }

  private void execute(String sql) throws Exception {
    try (var connection =
            DriverManager.getConnection("jdbc:sqlite:" + directory.resolve("alarms.db"));
        var statement = connection.createStatement()) {
      statement.execute(sql);
    }
  }

  // --- Retention

  @Test
  void onlyOldClosedAlarmsAreDeleted() {
    Rule other = Rules.low("low", "Pressure", 1, 0);
    start(HIGH, other);
    app.connected();
    app.value("Pressure", 0.0);
    long open = app.alarm().id();
    app.value("Level", 95.0);
    app.value("Level", 50.0);
    long closed = app.open().stream().mapToLong(Alarm::id).max().orElseThrow();
    app.engine.acknowledge(closed, "Ana", null);

    clock.advance(EngineFixture.RETENTION.minusHours(1));
    app.engine.tick();
    assertThat(app.all()).hasSize(2);
    clock.advance(Duration.ofHours(2));
    app.engine.tick();
    assertThat(app.all()).extracting(Alarm::id).containsExactly(open);
    assertThat(app.store.events(closed)).isEmpty();
  }

  private static void assertReason(Reason reason, Runnable action) {
    assertThatThrownBy(action::run)
        .isInstanceOfSatisfying(
            AlarmsException.class, e -> assertThat(e.reason()).isEqualTo(reason));
  }
}
