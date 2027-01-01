package dev.industriallab.alarms.store;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.industriallab.alarms.MutableClock;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;

class DatabaseTest {

  @TempDir Path directory;

  private Database open() {
    return Database.open(directory.resolve("new/alarms.db"), Clock.systemUTC());
  }

  private static String text(JdbcClient jdbc, String sql) {
    return jdbc.sql(sql).query(String.class).single();
  }

  @Test
  void itIsCreatedOnceAndCommitsReachTheDisk() {
    try (Database database = open()) {
      JdbcClient jdbc = database.jdbc();
      assertThat(text(jdbc, "PRAGMA journal_mode")).isEqualTo("wal");
      assertThat(text(jdbc, "PRAGMA synchronous")).as("FULL").isEqualTo("2");
      assertThat(text(jdbc, "PRAGMA foreign_keys")).isEqualTo("1");
    }
    try (Database database = open()) {
      assertThat(text(database.jdbc(), "SELECT count(*) FROM flyway_schema_history")).isEqualTo("1");
    }
    assertThat(Files.exists(directory.resolve("new/alarms.db"))).isTrue();
  }

  @Test
  void aProblemThatIsOverIsForgottenWithoutWaitingForTheNextAlarm() {
    var clock = new MutableClock();
    try (Database database = Database.open(directory.resolve("alarms.db"), clock)) {
      assertThatThrownBy(
              () -> database.write(() -> database.jdbc().sql("INSERT INTO nowhere VALUES (1)").update()))
          .isInstanceOf(DataAccessException.class);
      database.checkAgain();
      assertThat(database.failure()).as("too soon").isNotNull();
      clock.advance(Duration.ofSeconds(10));
      database.checkAgain();
      assertThat(database.failure()).isNull();
      assertThat(text(database.jdbc(), "PRAGMA user_version")).as("a real write").isEqualTo("1");
    }
  }

  @Test
  void aRuleCannotHaveTwoOpenAlarms() {
    try (Database database = open()) {
      String insert =
          """
          INSERT INTO alarms (rule_id, type, priority, message, state, raised_at, activated_at,
            occurrences) VALUES ('r', 'HIGH', 1, 'm', '%s', 0, 0, 1)""";
      JdbcClient jdbc = database.jdbc();
      jdbc.sql(insert.formatted("CLOSED")).update();
      jdbc.sql(insert.formatted("ACTIVE_ACKED")).update();
      assertThatThrownBy(() -> jdbc.sql(insert.formatted("NORMAL_UNACKED")).update())
          .isInstanceOf(DataAccessException.class);
    }
  }

  @Test
  void aTransactionIsAllOrNothing() {
    try (Database database = open()) {
      String insert =
          """
          INSERT INTO silences (rule_id, reason, created_by, created_at, expires_at)
          VALUES ('r', 'x', 'y', 0, 1)""";
      assertThatThrownBy(
              () ->
                  database.write(
                      () -> {
                        database.jdbc().sql(insert).update();
                        return database.jdbc().sql("INSERT INTO nowhere VALUES (1)").update();
                      }))
          .isInstanceOf(DataAccessException.class);
      assertThat(database.failure().message()).contains("nowhere");
      assertThat(text(database.jdbc(), "SELECT count(*) FROM silences")).isEqualTo("0");
      database.write(() -> database.jdbc().sql(insert).update());
      assertThat(database.failure()).isNull();
    }
  }
}
