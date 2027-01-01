package dev.industriallab.alarms.engine;

import dev.industriallab.alarms.AlarmsException;
import dev.industriallab.alarms.alarm.Alarm;
import dev.industriallab.alarms.alarm.Alarm.Acknowledgement;
import dev.industriallab.alarms.alarm.AlarmEvent;
import dev.industriallab.alarms.alarm.AlarmState;
import dev.industriallab.alarms.alarm.Silence;
import dev.industriallab.alarms.core.PlantListener;
import dev.industriallab.alarms.core.Sample;
import dev.industriallab.alarms.core.Tag;
import dev.industriallab.alarms.notice.Notice;
import dev.industriallab.alarms.notice.NoticePlanner;
import dev.industriallab.alarms.rule.Condition;
import dev.industriallab.alarms.rule.Delay;
import dev.industriallab.alarms.rule.PlantState;
import dev.industriallab.alarms.rule.Rule;
import dev.industriallab.alarms.store.AlarmStore;
import dev.industriallab.alarms.store.Database;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.transaction.TransactionException;

/**
 * Judges every rule each time something changes and keeps its alarm.
 *
 * <p>A change exists once it is in the database, together with its notice. If it cannot be
 * written, the alarm stays as it was and the change is tried again shortly after.
 */
public final class AlarmEngine implements PlantListener {

  /**
   * @param maxSilence the longest a silence can last.
   * @param retention how long closed alarms are kept.
   */
  public record Settings(Duration maxSilence, Duration retention) {}

  /**
   * @param sample null until something is known of the tag.
   * @param error why the tag cannot be read, or null.
   */
  public record TagState(Tag tag, Sample sample, String error) {}

  /**
   * An open alarm and what is known now.
   *
   * @param sample of its tag, or null.
   * @param condition of its rule; unknown too if the rule no longer exists.
   * @param silence in force for its rule, or null.
   */
  public record OpenAlarm(Alarm alarm, Sample sample, Condition condition, Silence silence) {}

  /**
   * @param pendingSince since when a delay is running, or null.
   * @param alarmId of its open alarm, or null.
   */
  public record RuleState(
      Rule rule, Condition condition, Instant pendingSince, Long alarmId, Silence silence) {}

  /** A rule with its open alarm, or an open alarm whose rule is no longer in the settings. */
  private static final class Slot {
    final Rule rule;
    final Delay delay;
    Condition condition = Condition.UNKNOWN;
    /** The open one, or null. */
    Alarm alarm;
    /** The last one in force, which may have expired, or null. */
    Silence silence;

    Slot(Rule rule) {
      this.rule = rule;
      this.delay =
          rule == null ? null : new Delay(rule.activationDelay(), rule.normalizationDelay());
    }

    Silence silence(Instant now) {
      return silence != null && silence.isInForce(now) ? silence : null;
    }
  }

  private static final Logger log = LoggerFactory.getLogger(AlarmEngine.class);

  private static final int MAX_NAME = 80;
  private static final int MAX_TEXT = 500;
  /** From this many occurrences an oscillating alarm only updates its count and its times. */
  private static final int MAX_RECORDED_OCCURRENCES = 100;
  private static final Duration PURGE_INTERVAL = Duration.ofHours(1);

  private final Database database;
  private final AlarmStore store;
  private final NoticePlanner notices;
  private final Runnable onNotice;
  private final Settings settings;
  private final Clock clock;
  private final Map<String, TagState> tags = new LinkedHashMap<>();
  private final Map<String, Slot> rules = new LinkedHashMap<>();
  private final List<Slot> orphans = new ArrayList<>();
  private final PlantState plant = new Plant();
  private boolean connected;
  private boolean running;
  private Instant nextPurge = Instant.MIN;

  /**
   * @param onNotice called when there are new notices to send.
   */
  public AlarmEngine(
      List<Tag> tags,
      List<Rule> rules,
      Database database,
      AlarmStore store,
      NoticePlanner notices,
      Runnable onNotice,
      Settings settings,
      Clock clock) {
    this.database = database;
    this.store = store;
    this.notices = notices;
    this.onNotice = onNotice;
    this.settings = settings;
    this.clock = clock;
    tags.forEach(tag -> this.tags.put(tag.name(), new TagState(tag, null, null)));
    rules.forEach(rule -> this.rules.put(rule.id(), new Slot(rule)));
  }

  /** Goes on from where the last run was left. */
  public synchronized void start() {
    Instant now = now();
    store.silencesInForce(now).stream()
        .filter(silence -> rules.containsKey(silence.ruleId()))
        .forEach(silence -> rules.get(silence.ruleId()).silence = silence);
    for (Alarm alarm : store.open()) {
      Slot slot = rules.get(alarm.source().ruleId());
      if (slot != null) {
        slot.alarm = alarm;
        continue;
      }
      slot = new Slot(null);
      slot.alarm = alarm;
      orphans.add(slot);
      if (alarm.state().isActive()) {
        // Nobody would ever return it to normal.
        log.warn("Alarm {} ends because rule {} no longer exists", alarm.id(), alarm.source().ruleId());
        normalize(slot, now, "The rule is no longer in the settings");
      }
    }
    orphans.removeIf(slot -> slot.alarm == null);
    running = true;
  }

  /** What happens from now on is ignored; in particular, the disconnection on purpose. */
  public synchronized void stop() {
    running = false;
  }

  @Override
  public synchronized void connected() {
    connected = true;
    evaluateAll();
  }

  @Override
  public synchronized void disconnected() {
    connected = false;
    tags.replaceAll((name, state) -> new TagState(state.tag(), null, null));
    evaluateAll();
  }

  @Override
  public synchronized void accept(Tag tag, Sample sample) {
    update(new TagState(tag, sample, null));
  }

  @Override
  public synchronized void unreadable(Tag tag, String error) {
    if (!error.equals(tags.get(tag.name()).error())) {
      log.warn("{} cannot be read: {}", tag.name(), error);
    }
    update(new TagState(tag, Sample.bad(now()), error));
  }

  private void update(TagState state) {
    String name = state.tag().name();
    tags.put(name, state);
    Instant now = now();
    for (Slot slot : rules.values()) {
      if (slot.rule.uses(name)) {
        evaluate(slot, now);
      }
    }
  }

  /** Does what depends only on time. To be called several times a second. */
  public synchronized void tick() {
    if (!running) {
      return;
    }
    evaluateAll();
    Instant now = now();
    try {
      database.checkAgain();
      orphans.forEach(slot -> followUp(slot, now));
      if (notices.summarize(now)) {
        onNotice.run();
      }
      if (!now.isBefore(nextPurge)) {
        nextPurge = now.plus(PURGE_INTERVAL);
        int purged = store.purge(now.minus(settings.retention()));
        if (purged > 0) {
          log.info("{} alarms closed more than {} ago deleted", purged, settings.retention());
        }
      }
    } catch (DataAccessException | TransactionException e) {
      log.debug("Left for the next time", e);
    }
  }

  private void evaluateAll() {
    Instant now = now();
    rules.values().forEach(slot -> evaluate(slot, now));
  }

  private void evaluate(Slot slot, Instant now) {
    if (!running) {
      return;
    }
    boolean active = slot.alarm != null && slot.alarm.state().isActive();
    slot.condition = slot.rule.evaluate(active, plant);
    try {
      switch (slot.delay.check(slot.condition, active, now)) {
        case ACTIVATE -> activate(slot, now);
        case NORMALIZE -> normalize(slot, now, null);
        case NONE -> {}
      }
      followUp(slot, now);
    } catch (DataAccessException | TransactionException e) {
      // Already logged. The delay has not been reset, so it is tried again.
      log.debug("Left for the next time", e);
    }
  }

  private void activate(Slot slot, Instant now) {
    Object value = value(slot.rule.tag());
    if (slot.alarm == null) {
      change(slot, Alarm.raise(slot.rule, value, now), AlarmEvent.Type.RAISED, now, null, null);
    } else {
      change(slot, slot.alarm.reactivate(now), AlarmEvent.Type.REACTIVATED, now, null, null);
    }
    slot.delay.reset();
  }

  private void normalize(Slot slot, Instant now, String detail) {
    change(slot, slot.alarm.normalize(now), AlarmEvent.Type.NORMALIZED, now, null, detail);
    if (slot.delay != null) {
      slot.delay.reset();
    }
  }

  /** The notices an open alarm is due, now that it may have been silenced for a while. */
  private void followUp(Slot slot, Instant now) {
    Alarm alarm = slot.alarm;
    if (alarm == null || !alarm.state().isUnacknowledged() || slot.silence(now) != null) {
      return;
    }
    if (alarm.notifiedAt() == null) {
      // If it came and went during a silence, it only stays in the list.
      if (alarm.state().isActive()) {
        tell(slot, alarm.notified(now), Notice.Kind.RAISED, AlarmEvent.Type.NOTIFIED, now);
      }
    } else if (alarm.escalatedAt() == null
        && slot.rule != null
        && !slot.rule.escalateAfter().isZero()
        && !now.isBefore(alarm.notifiedAt().plus(slot.rule.escalateAfter()))) {
      tell(slot, alarm.escalate(now), Notice.Kind.ESCALATED, AlarmEvent.Type.ESCALATED, now);
    }
  }

  private void tell(
      Slot slot, Alarm next, Notice.Kind kind, AlarmEvent.Type type, Instant now) {
    change(slot, next, type, now, null, null, alarm -> notices.add(Notice.of(kind, alarm, now), now));
    onNotice.run();
  }

  private void change(
      Slot slot, Alarm next, AlarmEvent.Type type, Instant now, String by, String detail) {
    change(slot, next, type, now, by, detail, alarm -> {});
  }

  /** Writes a change with whatever goes with it and, only then, makes it real. */
  private void change(
      Slot slot,
      Alarm next,
      AlarmEvent.Type type,
      Instant now,
      String by,
      String detail,
      Consumer<Alarm> more) {
    Alarm written =
        database.write(
            () -> {
              Alarm alarm = next.id() == 0 ? next.withId(store.insert(next)) : next;
              if (next.id() != 0) {
                store.update(alarm);
              }
              if (isRecorded(type, alarm)) {
                Object value = value(alarm.source().tag());
                store.addEvent(
                    alarm.id(), new AlarmEvent(now, type, alarm.state(), value, by, detail));
              }
              more.accept(alarm);
              return alarm;
            });
    slot.alarm = written.state() == AlarmState.CLOSED ? null : written;
    if (type != AlarmEvent.Type.NOTIFIED && isRecorded(type, written)) {
      log.info(
          "Alarm {} of rule {} {}: {}",
          written.id(), written.source().ruleId(), type, written.state());
    }
  }

  private static boolean isRecorded(AlarmEvent.Type type, Alarm alarm) {
    return switch (type) {
      case REACTIVATED, NORMALIZED -> alarm.occurrences() <= MAX_RECORDED_OCCURRENCES;
      default -> true;
    };
  }

  /**
   * Somebody says they know. The first one counts: acknowledging again changes nothing.
   *
   * @param comment may be null.
   */
  public synchronized Alarm acknowledge(long id, String by, String comment) {
    var acknowledgement =
        new Acknowledgement(now(), name("by", by), optionalText("comment", comment));
    Slot slot =
        slots().stream()
            .filter(s -> s.alarm != null && s.alarm.id() == id)
            .findFirst()
            .orElseThrow(
                () ->
                    store.find(id).isPresent()
                        ? AlarmsException.conflict("Alarm " + id + " is already closed")
                        : AlarmsException.notFound("There is no alarm " + id));
    if (!slot.alarm.state().isUnacknowledged()) {
      return slot.alarm;
    }
    Alarm next = slot.alarm.acknowledge(acknowledgement);
    change(
        slot, next, AlarmEvent.Type.ACKNOWLEDGED, acknowledgement.at(), acknowledgement.by(),
        acknowledgement.comment());
    orphans.removeIf(s -> s.alarm == null);
    return next;
  }

  /** Stops the notices of a rule for a while. It replaces the silence it may have. */
  public synchronized Silence silence(String ruleId, Duration duration, String reason, String by) {
    String author = name("by", by);
    String why = text("reason", reason);
    if (duration == null
        || duration.compareTo(Duration.ofMinutes(1)) < 0
        || duration.compareTo(settings.maxSilence()) > 0) {
      throw AlarmsException.invalid(
          "durationMinutes is required, between 1 and " + settings.maxSilence().toMinutes());
    }
    if (ruleId == null || ruleId.isBlank()) {
      throw AlarmsException.invalid("ruleId is required");
    }
    Slot slot = rules.get(ruleId);
    if (slot == null) {
      throw AlarmsException.notFound("There is no rule '" + ruleId + "'");
    }
    Instant now = now();
    slot.silence =
        database.write(
            () -> {
              if (slot.silence(now) != null) {
                store.endSilence(slot.silence.id(), author, now);
              }
              return store.insert(
                  new Silence(0, ruleId, why, author, now, now.plus(duration), null, null));
            });
    log.info("Rule {} silenced until {}", ruleId, slot.silence.expiresAt());
    return slot.silence;
  }

  /** Ends a silence before its time. */
  public synchronized Silence endSilence(long id, String by) {
    String author = name("by", by);
    Instant now = now();
    Silence silence =
        store.findSilence(id).orElseThrow(() -> AlarmsException.notFound("There is no silence " + id));
    if (!silence.isInForce(now)) {
      throw AlarmsException.conflict("Silence " + id + " has already ended");
    }
    database.write(
        () -> {
          store.endSilence(id, author, now);
          return null;
        });
    Slot slot = rules.get(silence.ruleId());
    if (slot != null) {
      slot.silence = null;
      evaluate(slot, now);
    }
    log.info("Silence of rule {} ended", silence.ruleId());
    return store.findSilence(id).orElseThrow();
  }

  public synchronized List<TagState> tags() {
    return List.copyOf(tags.values());
  }

  public synchronized List<RuleState> rules() {
    Instant now = now();
    return rules.values().stream()
        .map(
            slot ->
                new RuleState(
                    slot.rule,
                    slot.condition,
                    slot.delay.pendingSince(),
                    slot.alarm == null ? null : slot.alarm.id(),
                    slot.silence(now)))
        .toList();
  }

  /** The most urgent first and, among equals, the last one raised. */
  public synchronized List<OpenAlarm> open() {
    Instant now = now();
    return slots().stream()
        .filter(slot -> slot.alarm != null)
        .map(slot -> open(slot, now))
        .sorted(
            (a, b) -> {
              int priority = b.alarm().source().priority().compareTo(a.alarm().source().priority());
              return priority != 0 ? priority : Long.compare(b.alarm().id(), a.alarm().id());
            })
        .toList();
  }

  private OpenAlarm open(Slot slot, Instant now) {
    TagState tag = tags.get(slot.alarm.source().tag());
    return new OpenAlarm(
        slot.alarm, tag == null ? null : tag.sample(), slot.condition, slot.silence(now));
  }

  public synchronized List<Silence> silences() {
    Instant now = now();
    return rules.values().stream()
        .map(slot -> slot.silence(now))
        .filter(silence -> silence != null)
        .toList();
  }

  private List<Slot> slots() {
    var all = new ArrayList<>(rules.values());
    all.addAll(orphans);
    return all;
  }

  private Object value(String tag) {
    Sample sample = tag == null ? null : plant.sample(tag);
    return sample == null ? null : sample.value();
  }

  /** With the precision of the database, so that nothing changes when it is read back. */
  private Instant now() {
    return clock.instant().truncatedTo(ChronoUnit.MILLIS);
  }

  private static String name(String field, String value) {
    String name = text(field, value);
    if (name.length() > MAX_NAME) {
      throw AlarmsException.invalid(field + " is longer than " + MAX_NAME + " characters");
    }
    if (name.contains("\n")) {
      throw AlarmsException.invalid(field + " must be a single line");
    }
    return name;
  }

  private static String text(String field, String value) {
    String text = optionalText(field, value);
    if (text == null) {
      throw AlarmsException.invalid(field + " is required");
    }
    return text;
  }

  private static String optionalText(String field, String value) {
    if (value == null || value.isBlank()) {
      return null;
    }
    String text = value.strip();
    if (text.length() > MAX_TEXT) {
      throw AlarmsException.invalid(field + " is longer than " + MAX_TEXT + " characters");
    }
    if (text.chars().anyMatch(c -> Character.isISOControl(c) && c != '\n')) {
      throw AlarmsException.invalid(field + " contains control characters");
    }
    return text;
  }

  private final class Plant implements PlantState {

    @Override
    public boolean isConnected() {
      return connected;
    }

    @Override
    public Sample sample(String tag) {
      TagState state = tags.get(tag);
      return state == null ? null : state.sample();
    }
  }
}
