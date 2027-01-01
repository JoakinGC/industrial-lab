package dev.industriallab.alarms.web;

import dev.industriallab.alarms.AlarmsException;
import dev.industriallab.alarms.alarm.AlarmEvent;
import dev.industriallab.alarms.alarm.AlarmState;
import dev.industriallab.alarms.alarm.Silence;
import dev.industriallab.alarms.core.LinkMonitor;
import dev.industriallab.alarms.engine.AlarmEngine;
import dev.industriallab.alarms.notice.QueuedNotice;
import dev.industriallab.alarms.rule.Priority;
import dev.industriallab.alarms.store.AlarmStore;
import dev.industriallab.alarms.store.Database;
import dev.industriallab.alarms.store.NoticeStore;
import dev.industriallab.alarms.store.Page;
import dev.industriallab.alarms.web.StatusView.ErrorView;
import dev.industriallab.alarms.web.StatusView.LinkView;
import dev.industriallab.alarms.web.StatusView.TagView;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/** The HTTP API; described in docs/SPEC.md. */
@RestController
@RequestMapping("/api")
class ApiController {

  /** An alarm with all that has happened to it. */
  record AlarmDetail(AlarmView alarm, List<AlarmEvent> events, List<NoticeView> notices) {}

  record AcknowledgeRequest(String by, String comment) {}

  record SilenceRequest(String ruleId, Integer durationMinutes, String reason, String by) {}

  record EndSilenceRequest(String by) {}

  private static final int MAX_PAGE_SIZE = 200;

  private final AlarmEngine engine;
  private final AlarmStore alarms;
  private final NoticeStore notices;
  private final Database database;
  private final LinkMonitor link;
  private final ChannelViews channels;
  private final StatusStream stream;
  private final Clock clock;
  private final Instant startedAt;

  ApiController(
      AlarmEngine engine,
      AlarmStore alarms,
      NoticeStore notices,
      Database database,
      LinkMonitor link,
      ChannelViews channels,
      StatusStream stream,
      Clock clock) {
    this.engine = engine;
    this.alarms = alarms;
    this.notices = notices;
    this.database = database;
    this.link = link;
    this.channels = channels;
    this.stream = stream;
    this.clock = clock;
    this.startedAt = clock.instant();
  }

  @GetMapping("/status")
  StatusView status() {
    List<AlarmView> open = open();
    return new StatusView(
        clock.instant(),
        startedAt,
        Map.of(link.name(), LinkView.of(link)),
        StatusView.count(open),
        open,
        engine.silences(),
        channels.all(),
        engine.tags().stream().map(TagView::of).toList(),
        ErrorView.of(database.failure()));
  }

  @GetMapping(path = "/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
  SseEmitter stream() {
    return stream.open(this::status);
  }

  @GetMapping("/alarms")
  List<AlarmView> open() {
    return engine.open().stream().map(AlarmView::of).toList();
  }

  @GetMapping("/alarms/{id}")
  AlarmDetail alarm(@PathVariable long id) {
    return new AlarmDetail(
        view(id),
        alarms.events(id),
        notices.search(null, null, id, 0, MAX_PAGE_SIZE).map(NoticeView::of).items());
  }

  /** With what is known now, if it is open. */
  private AlarmView view(long id) {
    return engine.open().stream()
        .filter(open -> open.alarm().id() == id)
        .findFirst()
        .map(AlarmView::of)
        .or(() -> alarms.find(id).map(AlarmView::of))
        .orElseThrow(() -> AlarmsException.notFound("There is no alarm " + id));
  }

  @PostMapping(path = "/alarms/{id}/acknowledge", consumes = MediaType.APPLICATION_JSON_VALUE)
  AlarmView acknowledge(@PathVariable long id, @RequestBody AcknowledgeRequest request) {
    engine.acknowledge(id, request.by(), request.comment());
    return view(id);
  }

  @GetMapping("/history")
  Page<AlarmView> history(
      @RequestParam(required = false) List<AlarmState> state,
      @RequestParam(required = false) List<Priority> priority,
      @RequestParam(required = false) String ruleId,
      @RequestParam(required = false) String tag,
      @RequestParam(required = false) Instant from,
      @RequestParam(required = false) Instant to,
      @RequestParam(defaultValue = "0") int page,
      @RequestParam(defaultValue = "50") int size) {
    checkPage(page, size);
    var filter = new AlarmStore.Filter(state, priority, ruleId, tag, from, to);
    return alarms.search(filter, page, size).map(AlarmView::of);
  }

  @GetMapping("/rules")
  List<RuleView> rules() {
    return engine.rules().stream().map(RuleView::of).toList();
  }

  /** All there have been; those in force are in the status. */
  @GetMapping("/silences")
  Page<Silence> silences(
      @RequestParam(required = false) String ruleId,
      @RequestParam(defaultValue = "0") int page,
      @RequestParam(defaultValue = "50") int size) {
    checkPage(page, size);
    return alarms.silences(ruleId, page, size);
  }

  @PostMapping(path = "/silences", consumes = MediaType.APPLICATION_JSON_VALUE)
  @ResponseStatus(HttpStatus.CREATED)
  Silence silence(@RequestBody SilenceRequest request) {
    Duration duration =
        request.durationMinutes() == null ? null : Duration.ofMinutes(request.durationMinutes());
    return engine.silence(request.ruleId(), duration, request.reason(), request.by());
  }

  @PostMapping(path = "/silences/{id}/end", consumes = MediaType.APPLICATION_JSON_VALUE)
  Silence endSilence(@PathVariable long id, @RequestBody EndSilenceRequest request) {
    return engine.endSilence(id, request.by());
  }

  @GetMapping("/notices")
  Page<NoticeView> notices(
      @RequestParam(required = false) List<QueuedNotice.Status> status,
      @RequestParam(required = false) String channel,
      @RequestParam(required = false) Long alarmId,
      @RequestParam(defaultValue = "0") int page,
      @RequestParam(defaultValue = "50") int size) {
    checkPage(page, size);
    return notices.search(status, channel, alarmId, page, size).map(NoticeView::of);
  }

  private static void checkPage(int page, int size) {
    if (page < 0 || size < 1 || size > MAX_PAGE_SIZE) {
      throw AlarmsException.invalid(
          "page must be 0 or more, and size between 1 and " + MAX_PAGE_SIZE);
    }
  }
}
