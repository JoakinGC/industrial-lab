package dev.industriallab.simulator.web;

import dev.industriallab.simulator.engine.SimulationEngine;
import dev.industriallab.simulator.fault.Fault;
import dev.industriallab.simulator.fault.FaultRequest;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/faults")
class FaultController {

  private final SimulationEngine engine;

  FaultController(SimulationEngine engine) {
    this.engine = engine;
  }

  @GetMapping
  List<Fault> list() {
    return engine.snapshot().faults();
  }

  @PostMapping
  @ResponseStatus(HttpStatus.CREATED)
  Fault add(@RequestBody FaultRequest request) {
    return engine.addFault(request);
  }

  @DeleteMapping("/{id}")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  void remove(@PathVariable String id) {
    engine.removeFault(id);
  }

  @DeleteMapping
  @ResponseStatus(HttpStatus.NO_CONTENT)
  void clear() {
    engine.clearFaults();
  }
}
