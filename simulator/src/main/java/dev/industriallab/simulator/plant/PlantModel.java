package dev.industriallab.simulator.plant;

import java.util.EnumMap;
import java.util.Map;
import java.util.Random;
import java.util.Set;

/**
 * Physical model of the pumping station: variable inflow, tank, two pumps, outlet.
 *
 * <p>Deterministic: the state depends only on the seed, the sequence of {@link #step} calls and the
 * commands written in between. It never looks at a clock. Not thread safe.
 */
public final class PlantModel {

  static final double TANK_CAPACITY_M3 = 5.0;

  static final double PUMP1_START_LEVEL = 70.0;
  static final double PUMP1_STOP_LEVEL = 30.0;
  static final double PUMP2_START_LEVEL = 85.0;
  static final double PUMP2_STOP_LEVEL = 50.0;

  private static final double INFLOW_MEAN = 60.0;
  private static final double INFLOW_SWING = 25.0;
  private static final double INFLOW_PERIOD_S = 600.0;
  private static final double INFLOW_NOISE = 4.0;
  private static final double INFLOW_NOISE_TAU_S = 30.0;

  private static final double PUMP_NOMINAL_FLOW = 90.0;
  /** Flow each pump loses when both push into the same pipe. */
  private static final double PARALLEL_LOSS = 0.1;

  private static final double PUMP_RAMP_TAU_S = 1.5;

  private static final double PUMP_NOMINAL_CURRENT = 9.5;
  private static final double PUMP_INRUSH_CURRENT = 20.0;

  private static final double STATIC_PRESSURE = 1.5;
  private static final double PRESSURE_PER_FLOW_SQUARED = 0.6;

  private static final double TEMPERATURE_MEAN = 16.0;
  private static final double TEMPERATURE_SWING = 3.0;
  private static final double TEMPERATURE_PERIOD_S = 3600.0;

  private final Random random;

  private double elapsedSeconds;
  private double inflowNoise;
  private double volume = TANK_CAPACITY_M3 / 2;
  private double inflow = INFLOW_MEAN;
  private double outflow;
  private boolean autoMode = true;
  private final Pump pump1 = new Pump();
  private final Pump pump2 = new Pump();

  public PlantModel(long seed) {
    this.random = new Random(seed);
  }

  /**
   * Advances the plant.
   *
   * @param dt seconds to advance.
   * @param trippedPumps numbers (1, 2) of the pumps that cannot run whatever their command says.
   */
  public void step(double dt, Set<Integer> trippedPumps) {
    elapsedSeconds += dt;

    inflowNoise +=
        -inflowNoise * dt / INFLOW_NOISE_TAU_S
            + INFLOW_NOISE * Math.sqrt(2 * dt / INFLOW_NOISE_TAU_S) * random.nextGaussian();
    inflow =
        Math.max(
            0,
            INFLOW_MEAN
                + INFLOW_SWING * Math.sin(2 * Math.PI * elapsedSeconds / INFLOW_PERIOD_S)
                + inflowNoise);

    if (autoMode) {
      controlByLevel();
    }

    pump1.step(dt, trippedPumps.contains(1));
    pump2.step(dt, trippedPumps.contains(2));

    double capacity =
        PUMP_NOMINAL_FLOW
            * (pump1.speed + pump2.speed)
            * (1 - PARALLEL_LOSS * Math.min(pump1.speed, pump2.speed));
    // An empty tank can only deliver what is flowing in.
    double available = volume * 3600 / dt + inflow;
    outflow = Math.min(capacity, available);
    double load = capacity > 0 ? outflow / capacity : 0;
    pump1.updateCurrent(load);
    pump2.updateCurrent(load);

    // Above 100 % the tank overflows and the excess is lost.
    volume = Math.clamp(volume + (inflow - outflow) * dt / 3600, 0, TANK_CAPACITY_M3);
  }

  /** Hysteresis: between the two thresholds of a pump its command is left alone. */
  private void controlByLevel() {
    double level = level();
    if (level >= PUMP1_START_LEVEL) {
      pump1.command = true;
    } else if (level <= PUMP1_STOP_LEVEL) {
      pump1.command = false;
    }
    if (level >= PUMP2_START_LEVEL) {
      pump2.command = true;
    } else if (level <= PUMP2_STOP_LEVEL) {
      pump2.command = false;
    }
  }

  /** Applies an operator command. Only the writable (boolean) tags are allowed. */
  public void write(Tag tag, boolean value) {
    switch (tag) {
      case PUMP1_COMMAND -> pump1.command = value;
      case PUMP2_COMMAND -> pump2.command = value;
      case AUTO_MODE -> autoMode = value;
      default -> throw new IllegalArgumentException("not writable: " + tag.id());
    }
  }

  public Map<Tag, Object> values() {
    var values = new EnumMap<Tag, Object>(Tag.class);
    values.put(Tag.TANK_LEVEL, level());
    values.put(Tag.TANK_TEMPERATURE, temperature());
    values.put(Tag.INFLOW, inflow);
    values.put(Tag.OUTFLOW, outflow);
    values.put(Tag.PRESSURE, pressure());
    values.put(Tag.PUMP1_RUNNING, pump1.running);
    values.put(Tag.PUMP2_RUNNING, pump2.running);
    values.put(Tag.PUMP1_COMMAND, pump1.command);
    values.put(Tag.PUMP2_COMMAND, pump2.command);
    values.put(Tag.PUMP1_CURRENT, pump1.current);
    values.put(Tag.PUMP2_CURRENT, pump2.current);
    values.put(Tag.AUTO_MODE, autoMode);
    return values;
  }

  private double level() {
    return 100 * volume / TANK_CAPACITY_M3;
  }

  private double temperature() {
    return TEMPERATURE_MEAN
        + TEMPERATURE_SWING * Math.sin(2 * Math.PI * elapsedSeconds / TEMPERATURE_PERIOD_S);
  }

  private double pressure() {
    double relativeFlow = outflow / PUMP_NOMINAL_FLOW;
    return STATIC_PRESSURE + PRESSURE_PER_FLOW_SQUARED * relativeFlow * relativeFlow;
  }

  private static final class Pump {
    private boolean command;
    private boolean running;
    private double speed;
    private double current;

    void step(double dt, boolean tripped) {
      running = command && !tripped;
      double target = running ? 1 : 0;
      speed += (target - speed) * (1 - Math.exp(-dt / PUMP_RAMP_TAU_S));
      if (Math.abs(target - speed) < 0.005) {
        speed = target;
      }
    }

    void updateCurrent(double load) {
      current =
          running
              ? PUMP_NOMINAL_CURRENT * (0.4 + 0.6 * speed * load)
                  + PUMP_INRUSH_CURRENT * (1 - speed)
              : 0;
    }
  }
}
