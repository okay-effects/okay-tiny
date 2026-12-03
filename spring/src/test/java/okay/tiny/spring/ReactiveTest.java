package okay.tiny.spring;

import static okay.tiny.Async.await;
import static okay.tiny.Async.blocking;
import static okay.tiny.Fx.*;
import static okay.tiny.spring.Reactive.mono;
import static okay.tiny.spring.Reactive.work;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import okay.tiny.Async;
import okay.tiny.Fx;
import okay.tiny.Has;
import org.junit.jupiter.api.Test;
import reactor.core.Disposable;
import reactor.core.publisher.Mono;

/** Reactor at the edge: a Mono as a work, a program as a Mono. */
class ReactiveTest {
  static <R extends Async> Comp<Integer, R> twice(Mono<Integer> price) {
    return await(work(price)).map(p -> p * 2);
  }

  @Test
  void aMonoIsAWork() {
    // ended as it is subscribed to, and later on a thread of Reactor's: under both meanings of waiting
    assertEquals(8, run(Has.<Integer>top().then(Async::blocking).handle(twice(Mono.just(4)))));
    Mono<Integer> later = Mono.delay(Duration.ofMillis(20)).map(tick -> 5);
    assertEquals(10, run(Has.<Integer>top().then(Async::blocking).handle(twice(later))));
    assertEquals(10, mono(twice(later)).block(Duration.ofSeconds(5)));

    // subscribed when the work is started, each time it is: nothing when the program is made
    AtomicInteger subscribed = new AtomicInteger();
    Comp<Integer, Async> program = twice(Mono.fromSupplier(subscribed::incrementAndGet));
    assertEquals(0, subscribed.get());
    assertEquals(2, mono(program).block());
    assertEquals(4, mono(program).block());

    // an empty one gives null; an error is thrown in the program, as it was
    assertNull(run(Has.<Object>top().then(Async::blocking).handle(await(work(Mono.empty())))));
    IllegalStateException down = assertThrows(IllegalStateException.class, () -> run(Has.<Integer>top()
        .then(Async::blocking).handle(twice(Mono.error(new IllegalStateException("down"))))));
    assertEquals("down", down.getMessage());
  }

  @Test
  void aProgramIsAMono() {
    assertEquals(7, mono(Fx.<Integer, Async>pure(7)).block());
    assertNull(mono(Fx.<Integer, Async>pure(null)).block());                   // null is an empty Mono
    IllegalArgumentException thrown = assertThrows(IllegalArgumentException.class,
        () -> mono(twice(Mono.just(1)).map(two -> { throw new IllegalArgumentException("no"); })).block());
    assertEquals("no", thrown.getMessage());
  }

  /** Cancelling goes both ways: the subscription to the program's Mono cancels the program, and that the Mono it
   * waits for; what the program had open is closed. */
  @Test
  void cancellingGoesThrough() throws Exception {
    List<String> log = new ArrayList<>();
    CountDownLatch cancelled = new CountDownLatch(1);
    Mono<Integer> never = Mono.<Integer>never().doOnCancel(() -> {
      log.add("the mono cancelled");
      cancelled.countDown();
    });
    Disposable running = mono(ensuring(twice(never), () -> log.add("closed"))).subscribe();
    running.dispose();
    assertTrue(cancelled.await(5, TimeUnit.SECONDS));
    assertEquals(List.of("the mono cancelled", "closed"), log);
  }

  /**
   * The subscriber's context reaches every Mono a program waits for — also the second wait of a program run as a
   * work beside another, which goes on on another thread; and a program not run as a Mono is given none of it.
   */
  @Test
  void theContextGoesThroughAProgramAndItsPrograms() {
    Mono<String> who = Mono.deferContextual(context -> Mono.just(context.getOrDefault("who", "nobody")));
    Mono<String> later = Mono.delay(Duration.ofMillis(20)).then(who);
    Comp<String, Async> side = await(work(later)).flatMap(first -> await(work(later)).map(second -> first + second));
    Comp<String, Async> program = await(Async.all(List.of(Async.work(side), work(who))))
        .map(both -> both.get(0) + " " + both.get(1));
    assertEquals("tesstess tess", mono(program).contextWrite(context -> context.put("who", "tess"))
        .block(Duration.ofSeconds(5)));
    assertEquals("nobodynobody nobody", mono(program).block(Duration.ofSeconds(5)));
  }

  // ---- an application's boundary on the reactive stack: the handlers put once, the program a Mono

  sealed interface Prices {
    record Of(String sku) implements Prices, Op<Integer, Prices> {}
  }

  static <B, R> Handler<Prices, B, B, R> prices() {
    return handling(Prices.class, op -> switch (op) { case Prices.Of of -> answer(of, 40); });
  }

  static final class Shop<V extends Prices & Async> extends Has.Named<V> {
    Shop(Has.Fixed<? extends V> handlers) { super(handlers); }
  }

  @SuppressWarnings("unchecked")
  static <R, P, M extends P, X, A, B> Has<R, M, ? extends Prices, X, B> prices(Has<R, P, M, A, B> in,
                                                                         Handler<Prices, X, A, ? super M> h) {
    return (Has<R, M, ? extends Prices, X, B>) Has.put(in, h);
  }

  static <R extends Prices & Async> Comp<Integer, R> discounted(String sku, Mono<Integer> percent) {
    return perform(new Prices.Of(sku)).flatMap(price -> await(work(percent)).map(p -> price * p / 100));
  }

  @Test
  void aKeptProgramIsAMono() {
    Shop<?> shop = Has.top().then(Async::blocking).then(p -> prices(p, ReactiveTest.prices()))
        .then(p -> Has.as(p, Shop::new));
    Mono<Integer> half = Mono.delay(Duration.ofMillis(20)).map(tick -> 50);
    assertEquals(20, mono(shop.later(discounted("tea", half))).block(Duration.ofSeconds(5)));
    assertEquals(20, shop.run(discounted("tea", half)));                       // and the thread may wait instead
  }
}
