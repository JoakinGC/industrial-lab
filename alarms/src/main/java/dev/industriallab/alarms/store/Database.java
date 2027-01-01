package dev.industriallab.alarms.store;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import org.flywaydb.core.Flyway;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.support.TransactionTemplate;
import org.sqlite.SQLiteConfig;
import org.sqlite.SQLiteConfig.JournalMode;
import org.sqlite.SQLiteConfig.SynchronousMode;
import org.sqlite.SQLiteConfig.TransactionMode;
import org.sqlite.SQLiteDataSource;

/**
 * The SQLite file, brought up to date when it is opened.
 *
 * <p>What is committed is on disk: it survives the sudden death of the process and also a power
 * cut, as far as the disk tells the truth.
 */
public final class Database implements AutoCloseable {

  /** The last write failed, and why. */
  public record Failure(String message, Instant timestamp) {}

  private static final Logger log = LoggerFactory.getLogger(Database.class);

  private static final Duration CHECK_INTERVAL = Duration.ofSeconds(10);

  private final HikariDataSource connections;
  private final JdbcClient jdbc;
  private final TransactionTemplate transactions;
  private final Clock clock;
  private final AtomicReference<Failure> failure = new AtomicReference<>();

  private Database(HikariDataSource connections, Clock clock) {
    this.connections = connections;
    this.jdbc = JdbcClient.create(connections);
    this.transactions = new TransactionTemplate(new JdbcTransactionManager(connections));
    this.clock = clock;
  }

  public static Database open(Path file, Clock clock) {
    Path path = file.toAbsolutePath();
    try {
      Files.createDirectories(path.getParent());
    } catch (IOException e) {
      throw new IllegalStateException("Cannot create the directory of the database " + path, e);
    }
    var options = new SQLiteConfig();
    // Readers do not wait for the writer.
    options.setJournalMode(JournalMode.WAL);
    // The default of WAL can lose the last transactions in a power cut.
    options.setSynchronous(SynchronousMode.FULL);
    options.enforceForeignKeys(true);
    // Two writers take turns; without IMMEDIATE, one that began by reading would fail instead.
    options.setTransactionMode(TransactionMode.IMMEDIATE);
    options.setBusyTimeout(5_000);
    var source = new SQLiteDataSource(options);
    source.setUrl("jdbc:sqlite:" + path);

    var pool = new HikariConfig();
    pool.setPoolName("alarms-db");
    pool.setDataSource(source);
    pool.setMaximumPoolSize(4);
    pool.setMinimumIdle(1);
    pool.setConnectionTimeout(10_000);
    var connections = new HikariDataSource(pool);
    try {
      Flyway.configure().dataSource(connections).load().migrate();
    } catch (RuntimeException e) {
      connections.close();
      throw e;
    }
    return new Database(connections, clock);
  }

  JdbcClient jdbc() {
    return jdbc;
  }

  /** Runs everything or nothing. Inside another transaction, it is part of that one. */
  public <T> T write(Supplier<T> work) {
    try {
      T result = transactions.execute(status -> work.get());
      if (failure.getAndSet(null) != null) {
        log.info("The database can be written again");
      }
      return result;
    } catch (DataAccessException | TransactionException e) {
      String message = String.valueOf(e.getMostSpecificCause().getMessage());
      Failure previous = failure.getAndSet(new Failure(message, clock.instant()));
      if (previous == null || !previous.message().equals(message)) {
        log.error("Cannot write to the database", e);
      }
      throw e;
    }
  }

  /**
   * If the last write failed a while ago, tries another one that changes nothing, to know whether
   * the problem is over.
   */
  public void checkAgain() {
    Failure last = failure.get();
    if (last != null && !clock.instant().isBefore(last.timestamp().plus(CHECK_INTERVAL))) {
      write(() -> jdbc.sql("PRAGMA user_version = 1").update());
    }
  }

  /** Null if the last write went well. */
  public Failure failure() {
    return failure.get();
  }

  @Override
  public void close() {
    connections.close();
  }
}
