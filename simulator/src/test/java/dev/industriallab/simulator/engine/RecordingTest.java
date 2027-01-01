package dev.industriallab.simulator.engine;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.industriallab.simulator.SimulatorException;
import dev.industriallab.simulator.plant.Quality;
import dev.industriallab.simulator.plant.Tag;
import dev.industriallab.simulator.plant.TagSample;
import dev.industriallab.simulator.recording.RecordingInfo;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class RecordingTest {

  @TempDir Path dataDir;
  private EngineFixture fixture;
  private SimulationEngine engine;

  @BeforeEach
  void setUp() {
    fixture = new EngineFixture(dataDir);
    engine = fixture.engine;
  }

  /** Records {@code ticks} ticks and returns what clients saw, starting with the initial state. */
  private List<Map<Tag, TagSample>> record(int ticks) {
    var seen = new ArrayList<Map<Tag, TagSample>>();
    engine.startRecording();
    seen.add(engine.snapshot().observed());
    for (int i = 0; i < ticks; i++) {
      fixture.tick();
      seen.add(engine.snapshot().observed());
    }
    return seen;
  }

  private static Map<Tag, TagSample> shifted(Map<Tag, TagSample> samples, Duration by) {
    var result = new java.util.EnumMap<Tag, TagSample>(Tag.class);
    samples.forEach((tag, s) -> result.put(tag, s.at(s.sourceTimestamp().plus(by))));
    return result;
  }

  @Test
  void replayRepeatsWhatClientsSawFaultsIncludedAndThenThePlantGoesOn() {
    fixture.ticks(5);
    fixture.addFault("BAD_QUALITY", "PumpStation1.Inflow", 1.0, null);
    fixture.addFault("DELAY", "PumpStation1.Tank.Level", 1.4, Map.of("delayMs", 400));
    Instant recordedFrom = fixture.clock.instant();
    List<Map<Tag, TagSample>> seen = record(10);
    RecordingInfo info = engine.stopRecording();
    assertThat(info.durationMs()).isEqualTo(2000);
    assertThat(info.active()).isFalse();
    assertThat(seen.getFirst().get(Tag.INFLOW).quality()).isEqualTo(Quality.BAD);

    fixture.ticks(100);
    Object levelBeforeReplay = fixture.actual(Tag.TANK_LEVEL).value();
    var shift = Duration.between(recordedFrom, fixture.clock.instant());

    engine.startReplay(info.id(), 1);
    assertThat(engine.snapshot().observed()).isEqualTo(shifted(seen.getFirst(), shift));
    for (int i = 1; i <= 10; i++) {
      fixture.tick();
      assertThat(engine.snapshot().observed()).isEqualTo(shifted(seen.get(i), shift));
      assertThat(engine.snapshot().replay().positionMs()).isEqualTo(i * 200L);
    }

    fixture.tick();
    assertThat(engine.snapshot().replay()).isNull();
    assertThat((Double) fixture.actual(Tag.TANK_LEVEL).value())
        .as("the plant was paused, not reset")
        .isCloseTo((Double) levelBeforeReplay, org.assertj.core.data.Offset.offset(0.5));
  }

  @Test
  void speedScalesTheReplay() {
    List<Map<Tag, TagSample>> seen = record(20);
    String id = engine.stopRecording().id();

    engine.startReplay(id, 5);
    fixture.ticks(2);
    assertThat(fixture.observed(Tag.TANK_LEVEL).value())
        .isEqualTo(seen.get(10).get(Tag.TANK_LEVEL).value());
    fixture.ticks(3);
    assertThat(engine.snapshot().replay()).isNull();
  }

  @Test
  void faultsApplyOnTopOfAReplayAndWritesAreRefused() {
    record(5);
    engine.startReplay(engine.stopRecording().id(), 1);
    fixture.addFault("BAD_QUALITY", "PumpStation1.Pressure", null);
    assertThat(fixture.observed(Tag.PRESSURE).quality()).isEqualTo(Quality.BAD);
    assertThat(fixture.actual(Tag.PRESSURE).quality()).isEqualTo(Quality.GOOD);

    assertConflict(() -> engine.write(Map.of(Tag.AUTO_MODE, false)));
    engine.stopReplay();
    engine.write(Map.of(Tag.AUTO_MODE, false));
  }

  @Test
  void operationsOutOfPlaceAreRefused() {
    assertConflict(engine::stopRecording);
    assertConflict(engine::stopReplay);

    String id = engine.startRecording().id();
    assertConflict(engine::startRecording);
    assertConflict(() -> engine.startReplay(id, 1));
    engine.stopRecording();

    engine.startReplay(id, 1);
    assertConflict(() -> engine.startReplay(id, 1));
    assertConflict(engine::startRecording);
  }

  @Test
  void unknownIdsAndPathsAreNotFound() throws IOException {
    Files.writeString(dataDir.resolve("secret.jsonl"), "{}\n");
    for (String id : List.of("nope", "../secret", "/etc/passwd", "", "a.b")) {
      assertThatThrownBy(() -> new EngineFixture(dataDir.resolve("sub")).engine.startReplay(id, 1))
          .isInstanceOfSatisfying(
              SimulatorException.class,
              e -> assertThat(e.reason()).isEqualTo(SimulatorException.Reason.NOT_FOUND));
    }
    for (double speed : new double[] {0, -1, 0.05, 101, Double.NaN}) {
      assertThatThrownBy(() -> engine.startReplay("secret", speed)).hasMessageContaining("speed");
    }
  }

  @Test
  void listsNewestFirstWithTheActiveOneMarkedAndSkipsForeignFiles() throws IOException {
    assertThat(engine.recordings()).isEmpty();
    record(3);
    String first = engine.stopRecording().id();
    fixture.tick();
    String second = engine.startRecording().id();
    Files.writeString(dataDir.resolve("other.jsonl"), "not a recording\n");
    Files.writeString(dataDir.resolve("notes.txt"), "hello");

    assertThat(engine.recordings())
        .extracting(RecordingInfo::id, RecordingInfo::durationMs, RecordingInfo::active)
        .containsExactly(
            org.assertj.core.groups.Tuple.tuple(second, 0L, true),
            org.assertj.core.groups.Tuple.tuple(first, 600L, false));
  }

  @Test
  void twoRecordingsInTheSameInstantGetDifferentIds() {
    String first = engine.startRecording().id();
    engine.stopRecording();
    assertThat(engine.startRecording().id()).isNotEqualTo(first);
  }

  @Test
  void aRecordingCutShortByACrashReplaysUpToTheCut() throws IOException {
    record(5);
    String id = engine.stopRecording().id();
    Path file = dataDir.resolve(id + ".jsonl");
    String content = Files.readString(file);
    Files.writeString(file, content.substring(0, content.length() - 100));

    assertThat(engine.recordings()).singleElement().extracting("durationMs").isEqualTo(800L);
    engine.startReplay(id, 1);
    fixture.ticks(4);
    assertThat(engine.snapshot().replay().positionMs()).isEqualTo(800);
    fixture.tick();
    assertThat(engine.snapshot().replay()).isNull();
  }

  @Test
  void aRecordingWithoutFramesCannotBeReplayed() throws IOException {
    String id = engine.startRecording().id();
    engine.stopRecording();
    Path file = dataDir.resolve(id + ".jsonl");
    Files.writeString(file, Files.readAllLines(file).getFirst() + "\n");
    assertConflict(() -> engine.startReplay(id, 1));
  }

  @Test
  void recordingStopsAtTheMaximumDuration() {
    fixture = new EngineFixture(dataDir, Duration.ofSeconds(1));
    engine = fixture.engine;
    engine.startRecording();
    fixture.ticks(7);
    assertThat(engine.snapshot().recordingId()).isNull();
    assertThat(engine.recordings()).singleElement().extracting("durationMs").isEqualTo(1000L);
  }

  private static void assertConflict(org.assertj.core.api.ThrowableAssert.ThrowingCallable call) {
    assertThatThrownBy(call)
        .isInstanceOfSatisfying(
            SimulatorException.class,
            e -> assertThat(e.reason()).isEqualTo(SimulatorException.Reason.CONFLICT));
  }
}
