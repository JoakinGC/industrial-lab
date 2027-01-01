package dev.industriallab.simulator.web;

import dev.industriallab.simulator.config.SimulatorProperties;
import java.io.IOException;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;
import org.springframework.context.event.ContextClosedEvent;
import org.springframework.context.event.EventListener;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/** SSE clients. Each has its own virtual thread, so that a slow one only delays itself. */
@Component
class StateStream {

  private final long intervalMs;
  private final Set<Thread> senders = ConcurrentHashMap.newKeySet();

  StateStream(SimulatorProperties properties) {
    this.intervalMs = properties.streamInterval().toMillis();
  }

  SseEmitter open(Supplier<StateView> state) {
    var emitter = new SseEmitter(0L);
    Thread sender = Thread.ofVirtual().name("sse").unstarted(() -> send(emitter, state));
    emitter.onCompletion(sender::interrupt);
    senders.add(sender);
    sender.start();
    return emitter;
  }

  private void send(SseEmitter emitter, Supplier<StateView> state) {
    try {
      while (true) {
        emitter.send(state.get(), MediaType.APPLICATION_JSON);
        Thread.sleep(intervalMs);
      }
    } catch (InterruptedException e) {
      emitter.complete();
    } catch (IOException | IllegalStateException e) {
      // The client left; the container finishes the request.
    } finally {
      senders.remove(Thread.currentThread());
    }
  }

  /** Open streams would otherwise hold the graceful shutdown of the web server. */
  @EventListener(ContextClosedEvent.class)
  void closeAll() {
    senders.forEach(Thread::interrupt);
  }
}
