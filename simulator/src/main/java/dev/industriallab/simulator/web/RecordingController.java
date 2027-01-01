package dev.industriallab.simulator.web;

import dev.industriallab.simulator.engine.SimulationEngine;
import dev.industriallab.simulator.engine.Snapshot;
import dev.industriallab.simulator.recording.RecordingInfo;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/recordings")
class RecordingController {

  private final SimulationEngine engine;

  RecordingController(SimulationEngine engine) {
    this.engine = engine;
  }

  @GetMapping
  List<RecordingInfo> list() {
    return engine.recordings();
  }

  @PostMapping("/start")
  @ResponseStatus(HttpStatus.CREATED)
  RecordingInfo start() {
    return engine.startRecording();
  }

  @PostMapping("/stop")
  RecordingInfo stop() {
    return engine.stopRecording();
  }

  @PostMapping("/{id}/replay")
  Snapshot.ReplayStatus replay(
      @PathVariable String id, @RequestParam(defaultValue = "1") double speed) {
    return engine.startReplay(id, speed);
  }

  @PostMapping("/replay/stop")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  void stopReplay() {
    engine.stopReplay();
  }
}
