package dev.industriallab.simulator.web;

import static dev.industriallab.simulator.SimulatorException.invalid;
import static dev.industriallab.simulator.SimulatorException.notFound;

import dev.industriallab.simulator.engine.SimulationEngine;
import dev.industriallab.simulator.link.LinkSupervisor;
import dev.industriallab.simulator.plant.Tag;
import java.util.Map;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

@RestController
@RequestMapping("/api")
class StateController {

  record TagWrite(Object value) {}

  private final SimulationEngine engine;
  private final LinkSupervisor links;
  private final StateStream stream;

  StateController(SimulationEngine engine, LinkSupervisor links, StateStream stream) {
    this.engine = engine;
    this.links = links;
    this.stream = stream;
  }

  @GetMapping("/state")
  StateView state() {
    return StateView.of(engine.snapshot(), links.status());
  }

  @GetMapping(path = "/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
  SseEmitter stream() {
    return stream.open(this::state);
  }

  @PostMapping("/tags/{id}")
  StateView.TagView write(@PathVariable String id, @RequestBody TagWrite body) {
    Tag tag = Tag.byId(id).orElseThrow(() -> notFound("There is no tag '" + id + "'"));
    if (body.value() == null) {
      throw invalid("'value' is required");
    }
    engine.write(Map.of(tag, body.value()));
    return StateView.tagView(tag, engine.snapshot());
  }
}
