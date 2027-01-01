package dev.industriallab.simulator.fault;

import dev.industriallab.simulator.SimulatorException;
import dev.industriallab.simulator.plant.TagSample;
import dev.industriallab.simulator.Protocol;
import dev.industriallab.simulator.plant.Tag;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;

/**
 * Keeps the active faults and turns actual samples into the ones clients observe.
 *
 * <p>Faults on the same tag combine in a fixed order: delay, freeze, noise, flood, bad quality. Not
 * thread safe.
 */
public final class FaultInjector {

  static final int MAX_ACTIVE_FAULTS = 100;

  private record Active(Fault fault, Map<Tag, TagSample> frozen) {}

  private record Past(Instant at, Map<Tag, TagSample> samples) {}

  private final FaultValidator validator;
  private final Random random;
  private final List<Active> active = new ArrayList<>();
  private final ArrayDeque<Past> history = new ArrayDeque<>();
  private long nextId = 1;

  public FaultInjector(long seed, Duration tick) {
    this.random = new Random(seed);
    this.validator = new FaultValidator(tick);
  }

  public Fault add(FaultRequest request, Instant now) {
    Fault fault = validator.validate(request, "f" + nextId, now);
    if (active.size() >= MAX_ACTIVE_FAULTS) {
      throw SimulatorException.conflict(
          "There are already " + MAX_ACTIVE_FAULTS + " active faults; remove some first");
    }
    nextId++;
    active.add(new Active(fault, new EnumMap<>(Tag.class)));
    return fault;
  }

  public boolean remove(String id) {
    return active.removeIf(a -> a.fault().id().equals(id));
  }

  public void clear() {
    active.clear();
  }

  public void removeExpired(Instant now) {
    active.removeIf(a -> a.fault().hasExpired(now));
  }

  public List<Fault> faults() {
    return active.stream().map(Active::fault).toList();
  }

  public Set<Integer> trippedPumps() {
    var pumps = new HashSet<Integer>();
    for (Active a : active) {
      if (a.fault().type() == FaultType.PUMP_TRIP) {
        pumps.add(a.fault().target().equals(FaultValidator.PUMP_1) ? 1 : 2);
      }
    }
    return pumps;
  }

  public Set<Protocol> droppedLinks() {
    var dropped = EnumSet.noneOf(Protocol.class);
    for (Active a : active) {
      if (a.fault().type() == FaultType.CONNECTION_DROP) {
        if (a.fault().target().equals(FaultValidator.ALL)) {
          return Collections.unmodifiableSet(EnumSet.allOf(Protocol.class));
        }
        dropped.add(Protocol.valueOf(a.fault().target()));
      }
    }
    return Collections.unmodifiableSet(dropped);
  }

  /** Samples clients see at {@code now}, given the actual ones. */
  public Map<Tag, TagSample> apply(Map<Tag, TagSample> actual, Instant now) {
    remember(actual, now);

    var observed = new EnumMap<Tag, TagSample>(Tag.class);
    actual.forEach((tag, sample) -> observed.put(tag, apply(tag, sample, now)));
    return Collections.unmodifiableMap(observed);
  }

  private TagSample apply(Tag tag, TagSample actual, Instant now) {
    TagSample sample = actual;

    long delay = 0;
    for (Active a : on(tag, FaultType.DELAY)) {
      delay = Math.max(delay, (long) a.fault().parameter("delayMs"));
    }
    if (delay > 0) {
      sample = samplesAt(now.minusMillis(delay)).get(tag);
    }

    for (Active a : on(tag, FaultType.SENSOR_FREEZE)) {
      TagSample entering = sample;
      sample = a.frozen().computeIfAbsent(tag, t -> entering).at(now);
    }

    for (Active a : on(tag, FaultType.SENSOR_NOISE)) {
      if (sample.value() instanceof Double value) {
        Number stdDev = a.fault().parameters().get("stdDev");
        double sigma = stdDev != null ? stdDev.doubleValue() : FaultValidator.defaultNoise(tag);
        sample =
            TagSample.good(round(value + sigma * random.nextGaussian()), sample.sourceTimestamp());
      }
    }

    for (Active a : on(tag, FaultType.ALARM_FLOOD)) {
      sample = TagSample.good(round(floodValue(a.fault(), tag, now)), now);
    }

    if (!on(tag, FaultType.BAD_QUALITY).isEmpty()) {
      sample = TagSample.bad(now);
    }
    return sample;
  }

  /** Square wave: half a period above the threshold, half a period below. */
  private static double floodValue(Fault fault, Tag tag, Instant now) {
    Number threshold = fault.parameters().get("threshold");
    Number amplitude = fault.parameters().get("amplitude");
    double centre = threshold != null ? threshold.doubleValue() : tag.alarmThreshold();
    double offset =
        amplitude != null ? amplitude.doubleValue() : FaultValidator.defaultFloodAmplitude(tag);
    long elapsed = Math.max(0, Duration.between(fault.startedAt(), now).toMillis());
    boolean high = (long) (elapsed / (fault.parameter("periodMs") / 2)) % 2 == 0;
    return high ? centre + offset : centre - offset;
  }

  private List<Active> on(Tag tag, FaultType type) {
    if (active.isEmpty()) {
      return List.of();
    }
    return active.stream()
        .filter(a -> a.fault().type() == type)
        .filter(
            a ->
                a.fault().target().equals(tag.id())
                    || a.fault().target().equals(FaultValidator.ALL)
                        && (tag.type() == Tag.Type.DOUBLE || !numericOnly(type)))
        .toList();
  }

  private static boolean numericOnly(FaultType type) {
    return type == FaultType.SENSOR_NOISE || type == FaultType.ALARM_FLOOD;
  }

  private void remember(Map<Tag, TagSample> actual, Instant now) {
    history.addLast(new Past(now, actual));
    // Keep one entry older than the longest delay, so that the longest delay finds a value.
    Instant oldest = now.minusMillis(FaultValidator.MAX_DELAY_MS);
    while (history.size() > 1 && isSecondOlderThan(oldest)) {
      history.removeFirst();
    }
  }

  private boolean isSecondOlderThan(Instant limit) {
    var iterator = history.iterator();
    iterator.next();
    return !iterator.next().at().isAfter(limit);
  }

  /** Newest samples not after {@code instant}; the oldest known ones if there are none. */
  private Map<Tag, TagSample> samplesAt(Instant instant) {
    var iterator = history.descendingIterator();
    Past past = iterator.next();
    while (past.at().isAfter(instant) && iterator.hasNext()) {
      past = iterator.next();
    }
    return past.samples();
  }

  static double round(double value) {
    return Math.round(value * 1000) / 1000.0;
  }
}
