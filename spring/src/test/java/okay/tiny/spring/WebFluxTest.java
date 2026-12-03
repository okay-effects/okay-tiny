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
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import okay.tiny.Has;
import okay.tiny.Async;
import okay.tiny.Fx;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Bean;
import org.springframework.http.HttpStatus;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.web.server.ServerHttpSecurity;
import org.springframework.security.core.context.ReactiveSecurityContextHolder;
import org.springframework.security.core.userdetails.MapReactiveUserDetailsService;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.web.server.SecurityWebFilterChain;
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

  sealed interface Who {
    record Current() implements Who, Op<String, Who> {}
  }

  /** Who is signed in, on WebFlux: Reactor keeps it in its context, and the program's works have that context. */
  static <B, R extends Async> Handler<Who, B, B, R> who() {
    return handling(Who.class, op -> switch (op) {
      case Who.Current current -> on(current, (s, k) -> Async.<String, R>await(work(
          ReactiveSecurityContextHolder.getContext().map(context -> context.getAuthentication().getName())
              .defaultIfEmpty("nobody"))).flatMap(name -> k.apply(name, s)));
    });
  }

  @SpringBootConfiguration
  @EnableAutoConfiguration
  @RestController
  static class Application {
    static volatile String wentOnOn;

    @Bean
    SecurityWebFilterChain chain(ServerHttpSecurity http) {
      return http.csrf(csrf -> csrf.disable())
          .authorizeExchange(exchanges -> exchanges.pathMatchers("/who/**").authenticated().anyExchange().permitAll())
          .httpBasic(Customizer.withDefaults()).build();
    }

    @Bean
    MapReactiveUserDetailsService users() {
      return new MapReactiveUserDetailsService(
          User.withUsername("tess").password("{noop}secret").roles("TELLER").build());
    }

    /** After a wait — on another thread — the program asks who it is for. */
    @GetMapping("/who")
    Mono<String> who() {
      Mono<Integer> later = Mono.delay(Duration.ofMillis(20)).map(tick -> 1);
      return mono(Has.<Async, String>row().then(at -> putWho(at, WebFluxTest.who())).handle(
          await(work(later)).flatMap(waited -> perform(new Who.Current())).map(name -> "for " + name)));
    }

    @GetMapping("/quote/{sku}")
    Mono<String> quote(@PathVariable("sku") String sku) {
      // a reactive client: the rate comes later, on a thread of Reactor's
      Mono<Integer> rate = Mono.delay(Duration.ofMillis(20)).map(tick -> 50);
      Comp<String, Async> program = Has.<Async, String>row()
          .then(at -> putPrices(at, handling(Prices.class, op -> switch (op) {
        case Prices.Of of -> {
          if (of.sku().equals("none")) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "no such thing");
          yield answer(of, 200);
        }
      }))).handle(WebFluxTest.quote(sku, work(rate)).map(said -> {
        wentOnOn = Thread.currentThread().getName();
        return said;
      }));
      return mono(program);
    }
  }

  @Value("${local.server.port}") int port;

  HttpResponse<String> get(String path) throws Exception { return get(path, null); }

  HttpResponse<String> get(String path, String user) throws Exception {
    HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path));
    if (user != null) {
      request.header("Authorization", "Basic "
          + Base64.getEncoder().encodeToString((user + ":secret").getBytes(StandardCharsets.UTF_8)));
    }
    return HttpClient.newHttpClient().send(request.build(), HttpResponse.BodyHandlers.ofString());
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

  /** Reactor's context goes through the program: who is signed in is known to a handler, after a wait too. */
  @Test
  void whoIsSignedInIsKnownToAProgramOnWebFlux() throws Exception {
    assertEquals(401, get("/who").statusCode());
    HttpResponse<String> answered = get("/who", "tess");
    assertEquals(200, answered.statusCode());
    assertEquals("for tess", answered.body());
  }

  @SuppressWarnings("unchecked")
  static <R, P, M extends P, X, A, B> Has<R, M, ? extends Who, X, B> putWho(Has<R, P, M, A, B> in,
      Handler<Who, X, A, ? super M> h) {
    return (Has<R, M, ? extends Who, X, B>) Has.put(in, h);
  }

  @SuppressWarnings("unchecked")
  static <R, P, M extends P, X, A, B> Has<R, M, ? extends Prices, X, B> putPrices(Has<R, P, M, A, B> in,
      Handler<Prices, X, A, ? super M> h) {
    return (Has<R, M, ? extends Prices, X, B>) Has.put(in, h);
  }
}
