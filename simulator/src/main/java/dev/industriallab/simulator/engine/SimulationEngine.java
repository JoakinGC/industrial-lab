package dev.industriallab.simulator.engine;

import static dev.industriallab.simulator.SimulatorException.conflict;
import static dev.industriallab.simulator.SimulatorException.invalid;
import static dev.industriallab.simulator.SimulatorException.notFound;

import dev.industriallab.simulator.SimulatorException;
import dev.industriallab.simulator.fault.Fault;
import dev.industriallab.simulator.fault.FaultInjector;
import dev.industriallab.simulator.fault.FaultRequest;
import dev.industriallab.simulator.plant.PlantModel;
import dev.industriallab.simulator.plant.Tag;
import dev.industriallab.simulator.plant.TagSample;
import dev.industriallab.simulator.recording.RecordingInfo;
import dev.industriallab.simulator.recording.RecordingReader;
import dev.industriallab.simulator.recording.RecordingStore;
import dev.industriallab.simulator.recording.RecordingWriter;
import java.io.Closeable;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The simulator without any protocol: plant, faults, recording and replay.
 *
 * <p>Whoever owns it calls {@link #tick()} periodically; each call advances the plant by the same
 * fixed amount, so the clock only affects time stamps, expiries and replays. Commands and faults
 * take effect in {@link #snapshot()} before the call that makes them returns.
 */
public final class SimulationEngine {

  private static final Logger log = LoggerFactory.getLogger(SimulationEngine.class);

  static final double MIN_REPLAY_SPEED = 0.1;
  static final double MAX_REPLAY_SPEED = 100;

  private record Replay(RecordingReader reader, double speed, Instant startedAt) {
    long positionAt(Instant now) {
      return (long) (Duration.between(startedAt, now).toMillis() * speed);
    }
  }

  private final Clock clock;
  private final Duration tick;
  private final PlantModel plant;
  private final FaultInjector faults;
  private final RecordingStore recordings;
  private final Duration maxRecordingDuration;

  private RecordingWriter recording;
  private Replay replay;
  private volatile Snapshot snapshot;

  public SimulationEngine(
      Clock clock,
      long seed,
      Duration tick,
      RecordingStore recordings,
      Duration maxRecordingDuration) {
    this.clock = clock;
    this.tick = tick;
    this.plant = new PlantModel(seed);
    this.faults = new FaultInjector(seed, tick);
    this.recordings = recordings;
    this.maxRecordingDuration = maxRecordingDuration;
    publish(now());
  }

  /** Latest state. Never blocks. */
  public Snapshot snapshot() {
    return snapshot;
  }

  public synchronized void tick() {
    Instant now = now();
    faults.removeExpired(now);

    if (replay != null && !replay.reader().advanceTo(replay.positionAt(now))) {
      log.info("Replay of {} finished", replay.reader().id());
      endReplay();
    }
    if (replay == null) {
      plant.step(tick.toMillis() / 1000.0, faults.trippedPumps());
    }
    publish(now);
    record(now);
  }

  public synchronized void write(Map<Tag, ?> values) {
    if (replay != null) {
      throw conflict("The plant cannot be operated during a replay");
    }
    values.forEach(
        (tag, value) -> {
          if (!tag.writable()) {
            throw new SimulatorException(
                SimulatorException.Reason.READ_ONLY, tag.id() + " is read-only");
          }
          if (!tag.type().accepts(value)) {
            throw invalid(tag.id() + " needs a " + tag.type().label() + " value");
          }
        });
    values.forEach((tag, value) -> plant.write(tag, (Boolean) value));
    publish(now());
  }

  public synchronized Fault addFault(FaultRequest request) {
    Instant now = now();
    Fault fault = faults.add(request, now);
    log.info("Fault {} added: {} on {}", fault.id(), fault.type(), fault.target());
    publish(now);
    return fault;
  }

  public synchronized void removeFault(String id) {
    if (!faults.remove(id)) {
      throw notFound("There is no active fault '" + id + "'");
    }
    publish(now());
  }

  public synchronized void clearFaults() {
    faults.clear();
    publish(now());
  }

  public synchronized RecordingInfo startRecording() {
    if (recording != null) {
      throw conflict("Already recording " + recording.id());
    }
    if (replay != null) {
      throw conflict("Cannot record during a replay");
    }
    Instant now = now();
    try {
      recording = recordings.create(now);
      publish(now);
      recording.append(now, snapshot.observed());
    } catch (IOException e) {
      endRecording();
      publish(now);
      throw new UncheckedIOException("Cannot write the recording", e);
    }
    return activeRecordingInfo();
  }

  public synchronized RecordingInfo stopRecording() {
    if (recording == null) {
      throw conflict("There is no recording in progress");
    }
    RecordingInfo info = activeRecordingInfo();
    endRecording();
    publish(now());
    return new RecordingInfo(
        info.id(), info.startedAt(), info.durationMs(), info.sizeBytes(), false);
  }

  public synchronized List<RecordingInfo> recordings() {
    return recordings.list(recording == null ? null : recording.id());
  }

  public synchronized Snapshot.ReplayStatus startReplay(String id, double speed) {
    if (!(speed >= MIN_REPLAY_SPEED && speed <= MAX_REPLAY_SPEED)) {
      throw invalid(
          "'speed' must be between " + MIN_REPLAY_SPEED + " and " + (long) MAX_REPLAY_SPEED);
    }
    if (recording != null) {
      throw conflict("Cannot replay while recording; stop recording " + recording.id() + " first");
    }
    if (replay != null) {
      throw conflict("Already replaying " + replay.reader().id());
    }
    Instant now = now();
    replay = new Replay(recordings.open(id), speed, now);
    publish(now);
    return snapshot.replay();
  }

  public synchronized void stopReplay() {
    if (replay == null) {
      throw conflict("There is no replay in progress");
    }
    endReplay();
    publish(now());
  }

  /** Closes the files in use. */
  public synchronized void close() {
    endRecording();
    endReplay();
  }

  private void publish(Instant now) {
    Map<Tag, TagSample> actual = replay != null ? replay.reader().samples(now) : plantSamples(now);
    Map<Tag, TagSample> observed = faults.apply(actual, now);
    snapshot =
        new Snapshot(
            now,
            observed,
            actual,
            faults.faults(),
            faults.droppedLinks(),
            recording == null ? null : recording.id(),
            replay == null
                ? null
                : new Snapshot.ReplayStatus(
                    replay.reader().id(),
                    replay.speed(),
                    replay.reader().position(),
                    replay.reader().durationMs()));
  }

  private Map<Tag, TagSample> plantSamples(Instant now) {
    var samples = new EnumMap<Tag, TagSample>(Tag.class);
    plant
        .values()
        .forEach(
            (tag, value) ->
                samples.put(
                    tag,
                    TagSample.good(
                        // Three decimals: a sensor has no more, and the JSON stays readable.
                        value instanceof Double d ? Math.round(d * 1000) / 1000.0 : value, now)));
    return Collections.unmodifiableMap(samples);
  }

  private void record(Instant now) {
    if (recording == null) {
      return;
    }
    try {
      recording.append(now, snapshot.observed());
    } catch (IOException e) {
      log.error("Recording {} stopped: cannot write to it", recording.id(), e);
      endRecording();
      return;
    }
    if (recording.elapsed(now).compareTo(maxRecordingDuration) >= 0) {
      log.info("Recording {} stopped: it reached the maximum duration", recording.id());
      endRecording();
    }
  }

  private RecordingInfo activeRecordingInfo() {
    return recordings().stream()
        .filter(RecordingInfo::active)
        .findFirst()
        .orElseThrow(() -> new IllegalStateException("the recording in progress is unreadable"));
  }

  private void endRecording() {
    closeQuietly(recording);
    recording = null;
  }

  private void endReplay() {
    closeQuietly(replay == null ? null : replay.reader());
    replay = null;
  }

  private static void closeQuietly(Closeable closeable) {
    if (closeable != null) {
      try {
        closeable.close();
      } catch (IOException e) {
        log.warn("Error closing a recording file", e);
      }
    }
  }

  private Instant now() {
    return clock.instant().truncatedTo(ChronoUnit.MILLIS);
  }
}
