package okay.tiny.spring;

import static okay.tiny.Async.await;
import static okay.tiny.Fx.*;
import static okay.tiny.spring.Reactive.mono;
import static okay.tiny.spring.Reactive.work;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import okay.tiny.Async;
import okay.tiny.Fx;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import reactor.core.publisher.Mono;

/**
 * A WebFlux server — Netty, no thread to a request: a controller returns `mono(program)`, and the program waits for
 * a `Mono` as a work. A real server on a port of its own, asked by the JDK's client.
 */
@SpringBootTest(classes = WebFluxTest.Application.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = "spring.main.web-application-type=reactive")
class WebFluxTest {
  sealed interface Prices {
    record Of(String sku) implements Prices, Op<Integer, Prices> {}
  }

  /** The use case: nothing of Reactor, nothing of Spring. */
  static <R extends Prices & Async> Comp<String, R> quote(String sku, Async.Work<Integer> rate) {
    return perform(new Prices.Of(sku)).flatMap(price -> await(rate).map(percent ->
        sku + " " + price * percent / 100 + " on " + Thread.currentThread().isVirtual()));
  }

  @SpringBootConfiguration
  @EnableAutoConfiguration
  @RestController
  static class Application {
    static volatile String wentOnOn;

    @GetMapping("/quote/{sku}")
    Mono<String> quote(@PathVariable("sku") String sku) {
      // a reactive client: the rate comes later, on a thread of Reactor's
      Mono<Integer> rate = Mono.delay(Duration.ofMillis(20)).map(tick -> 50);
      Comp<String, Async> program = Fx.<Async, String>row().handler(handling(Prices.class, op -> switch (op) {
        case Prices.Of of -> {
          if (of.sku().equals("none")) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "no such thing");
          yield answer(of, 200);
        }
      })).handle(WebFluxTest.quote(sku, work(rate)).map(said -> {
        wentOnOn = Thread.currentThread().getName();
        return said;
      }));
      return mono(program);
    }
  }

  @Value("${local.server.port}") int port;

  HttpResponse<String> get(String path) throws Exception {
    return HttpClient.newHttpClient().send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
        .build(), HttpResponse.BodyHandlers.ofString());
  }

  @Test
  void aControllerReturnsAProgramAsAMono() throws Exception {
    HttpResponse<String> quoted = get("/quote/tea");
    assertEquals(200, quoted.statusCode());
    assertEquals("tea 100 on false", quoted.body());
    // after its wait the program went on on the thread that ended the Mono, Reactor's timer: none waited for it
    assertTrue(Application.wentOnOn.startsWith("parallel-"), Application.wentOnOn);

    // what a handler throws is the Mono's error, and WebFlux answers with it as it would any
    assertEquals(404, get("/quote/none").statusCode());
  }
}
