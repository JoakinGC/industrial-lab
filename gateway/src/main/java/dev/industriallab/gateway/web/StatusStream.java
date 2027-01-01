package dev.industriallab.gateway.web;

import dev.industriallab.gateway.config.GatewayProperties;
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
class StatusStream {

  private final long intervalMs;
  private final Set<Thread> senders = ConcurrentHashMap.newKeySet();

  StatusStream(GatewayProperties properties) {
    this.intervalMs = properties.streamInterval().toMillis();
  }

  SseEmitter open(Supplier<StatusView> status) {
    var emitter = new SseEmitter(0L);
    Thread sender = Thread.ofVirtual().name("sse").unstarted(() -> send(emitter, status));
    emitter.onCompletion(sender::interrupt);
    senders.add(sender);
    sender.start();
    return emitter;
  }

  private void send(SseEmitter emitter, Supplier<StatusView> status) {
    try {
      while (true) {
        emitter.send(status.get(), MediaType.APPLICATION_JSON);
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
