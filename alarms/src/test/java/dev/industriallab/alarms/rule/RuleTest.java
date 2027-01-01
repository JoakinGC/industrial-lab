package dev.industriallab.alarms.rule;

import static dev.industriallab.alarms.rule.Condition.MET;
import static dev.industriallab.alarms.rule.Condition.NOT_MET;
import static dev.industriallab.alarms.rule.Condition.UNKNOWN;
import static org.assertj.core.api.Assertions.assertThat;

import dev.industriallab.alarms.core.Quality;
import dev.industriallab.alarms.core.Sample;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class RuleTest {

  private static final class Plant implements PlantState {
    final Map<String, Sample> samples = new HashMap<>();
    boolean connected = true;

    Plant with(String tag, Object value, Quality quality) {
      samples.put(tag, new Sample(value, quality, Instant.EPOCH));
      return this;
    }

    @Override
    public boolean isConnected() {
      return connected;
    }

    @Override
    public Sample sample(String tag) {
      return samples.get(tag);
    }
  }

  private static Plant level(Object value) {
    return new Plant().with("Level", value, Quality.GOOD);
  }

  @ParameterizedTest
  @CsvSource({
    // value, with an alarm, expected; threshold 90 and hysteresis 3
    "89.9, false, NOT_MET", "90, false, MET", "95, false, MET",
    "95, true, MET", "89, true, MET", "87, true, MET", "86.9, true, NOT_MET",
  })
  void highUsesTheHysteresisOnlyToReturnToNormal(double value, boolean active, Condition expected) {
    assertThat(Rules.high("r", "Level", 90, 3).evaluate(active, level(value))).isEqualTo(expected);
  }

  @ParameterizedTest
  @CsvSource({
    "20.1, false, NOT_MET", "20, false, MET", "5, true, MET", "23, true, MET", "23.1, true, NOT_MET",
  })
  void lowIsTheMirrorOfHigh(double value, boolean active, Condition expected) {
    assertThat(Rules.low("r", "Level", 20, 3).evaluate(active, level(value))).isEqualTo(expected);
  }

  @Test
  void aValueThatIsNotReliableDecidesNothing() {
    Rule high = Rules.high("r", "Level", 90, 3);
    assertThat(high.evaluate(true, new Plant())).as("nothing received").isEqualTo(UNKNOWN);
    assertThat(high.evaluate(true, new Plant().with("Level", null, Quality.BAD))).isEqualTo(UNKNOWN);
    assertThat(high.evaluate(true, new Plant().with("Level", 10.0, Quality.UNCERTAIN)))
        .isEqualTo(UNKNOWN);
    assertThat(high.evaluate(true, level(true))).as("not a number").isEqualTo(UNKNOWN);
    Plant cut = level(10.0);
    cut.connected = false;
    assertThat(high.evaluate(true, cut)).isEqualTo(UNKNOWN);
  }

  @ParameterizedTest
  @CsvSource(
      nullValues = "bad",
      value = {
        // running, command, expected
        "false, true, MET", "true, true, NOT_MET", "false, false, NOT_MET", "true, false, NOT_MET",
        "bad, true, UNKNOWN", "false, bad, UNKNOWN", "bad, bad, UNKNOWN",
        // One of the two is enough to know that it is not happening.
        "bad, false, NOT_MET", "true, bad, NOT_MET",
      })
  void aPumpOrderedToRunThatIsStopped(Boolean running, Boolean command, Condition expected) {
    Rule rule = Rules.bool("r", "Running", false, new Rule.Guard("Command", true));
    var plant =
        new Plant()
            .with("Running", running, running == null ? Quality.BAD : Quality.GOOD)
            .with("Command", command, command == null ? Quality.BAD : Quality.GOOD);
    assertThat(rule.evaluate(false, plant)).isEqualTo(expected);
  }

  @Test
  void badQualityIsAboutTheTagAndNotAboutTheConnection() {
    Rule rule = Rules.badQuality("r", "Level");
    assertThat(rule.evaluate(false, level(1.0))).isEqualTo(NOT_MET);
    assertThat(rule.evaluate(false, new Plant().with("Level", null, Quality.BAD))).isEqualTo(MET);
    assertThat(rule.evaluate(false, new Plant().with("Level", 1.0, Quality.UNCERTAIN))).isEqualTo(MET);
    Plant cut = new Plant();
    cut.connected = false;
    assertThat(rule.evaluate(false, cut)).isEqualTo(UNKNOWN);
    assertThat(Rules.noCommunication("c").evaluate(false, cut)).isEqualTo(MET);
    assertThat(Rules.noCommunication("c").evaluate(true, level(1.0))).isEqualTo(NOT_MET);
  }
}
