package okay.tiny;

import static okay.tiny.Fx.*;
import static okay.tiny.Shop.*;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

/**
 * An application's handlers kept, by Has: put once, named by a class of the application whose type parameter is
 * bounded by its effects, run from any entry point — javac alone checking that every effect is answered — and made
 * anew for each run.
 */
class HasNamedTest {
  // ---- one function an effect, apart from it
  @SuppressWarnings("unchecked")
  static final class Puts {
    static <R, P, M extends P, X, A, B> Has<R, M, ? extends Stock, X, B> stock(Has<R, P, M, A, B> in,
                                                                         Handler<Stock, X, A, ? super M> h) {
      return (Has<R, M, ? extends Stock, X, B>) Has.put(in, h);
    }

    static <R, P, M extends P, X, A, B> Has<R, M, ? extends Clock, X, B> clock(Has<R, P, M, A, B> in,
                                                                         Handler<Clock, X, A, ? super M> h) {
      return (Has<R, M, ? extends Clock, X, B>) Has.put(in, h);
    }

    static <R, P, M extends P, X, A, B> Has<R, M, ? extends Refusal, X, B> refusal(Has<R, P, M, A, B> in,
                                                                             Handler<Refusal, X, A, ? super M> h) {
      return (Has<R, M, ? extends Refusal, X, B>) Has.put(in, h);
    }

    static <R, P, M extends P, X, A, B> Has<R, M, ? extends Counter, X, B> counter(Has<R, P, M, A, B> in,
                                                                             Handler<Counter, X, A, ? super M> h) {
      return (Has<R, M, ? extends Counter, X, B>) Has.put(in, h);
    }
  }

  /** What makes the handlers — in a service, a bean that holds the repositories and the clients. */
  static final class Desk {
    final Map<String, Integer> left = Map.of("tea", 5, "cup", 1);
    int counters;

    <B, R> Handler<Counter, B, B, R> counter() {
      counters++;
      return counting();
    }
  }

  /** The application's effects, named once: what its use cases may ask. */
  static final class Orders<V extends Stock & Refusal & Clock> extends Has.Named<V> {
    Orders(Has.Fixed<? extends V> handlers) { super(handlers); }
  }

  static final Cart GOOD = new Cart("ann@mail", List.of(new Line("tea", 2), new Line("cup", 1)));
  static final Cart TOO_MANY = new Cart("ann@mail", List.of(new Line("cup", 3)));

  final Desk desk = new Desk();
  final Orders<?> orders = Has.top().then(p -> Puts.refusal(p, first())).then(p -> Puts.clock(p, clockAt(1700)))
      .then(p -> Puts.stock(p, stock(desk.left))).then(p -> Has.as(p, Orders::new));

  @Test
  void anEntryPointRunsAProgramInALine() {
    assertEquals(new Order("ann@mail", 2, 1700), orders.run(place(GOOD)));
    BadRequest refused = assertThrows(BadRequest.class, () -> orders.run(place(TOO_MANY)));
    assertEquals("cup: out of stock", refused.getMessage());
    // a program of fewer effects, and of another type of result
    assertEquals(1700L, (long) orders.run(Fx.<Long, Clock, Clock>perform(new Clock.Now())));
  }

  @Test
  void anObserverSeesEveryOperation() {
    List<String> seen = new ArrayList<>();
    orders.run(place(GOOD), op -> seen.add(op.getClass().getSimpleName()));
    assertEquals(List.of("Reserve", "Reserve", "Now"), seen);
  }

  /** A handler is made for each run: the steps are done again, so one with a state begins anew. */
  static final class Counted<V extends Counter> extends Has.Named<V> {
    Counted(Has.Fixed<? extends V> handlers) { super(handlers); }
  }

  @Test
  void aHandlerIsMadeAnewForEachRun() {
    Counted<?> counted = Has.top().then(p -> Puts.counter(p, desk.counter())).then(p -> Has.as(p, Counted::new));
    assertEquals(1, desk.counters);                 // made where it was put
    assertEquals(3, (int) counted.run(count(3)));
    assertEquals(3, (int) counted.run(count(3)));
    assertEquals(3, desk.counters);                 // and once a run
  }

  // ---- a program that waits, under one set of handlers: the thread waits (run), or none does (future, later)

  static final class Later<V extends Clock & Async> extends Has.Named<V> {
    Later(Has.Fixed<? extends V> handlers) { super(handlers); }
  }

  static <R extends Clock & Async> Comp<String, R> stamped(Async.Work<String> said) {
    return Async.<String, R>await(said).flatMap(word -> Fx.<Long, Clock, R>perform(new Clock.Now())
        .map(at -> word + " at " + at + " on " + Thread.currentThread().getName()));
  }

  @Test
  void bothMeaningsOfWaiting() throws Exception {
    Later<?> later = Has.top().then(Async::blocking).then(p -> Puts.clock(p, clockAt(1700)))
        .then(p -> Has.as(p, Later::new));
    Async.Work<String> elsewhere = done -> new Thread(() -> done.value("tea"), "elsewhere").start();

    assertEquals("tea at 1700 on " + Thread.currentThread().getName(), later.run(stamped(elsewhere)));
    CountDownLatch waiting = new CountDownLatch(1);
    Async.Work<String> afterTheWaitBegan = done -> new Thread(() -> {
      try {
        waiting.await();
      } catch (InterruptedException stopped) {
        return;
      }
      done.value("tea");
    }, "elsewhere").start();
    CompletableFuture<String> whereItEnded = later.future(stamped(afterTheWaitBegan));
    waiting.countDown();
    assertEquals("tea at 1700 on elsewhere", whereItEnded.get(5, TimeUnit.SECONDS));
    ExecutorService mine = Executors.newSingleThreadExecutor(task -> new Thread(task, "mine"));
    try {
      List<String> seen = new ArrayList<>();
      assertEquals("tea at 1700 on mine", later.future(stamped(elsewhere), mine,
          op -> seen.add(op.getClass().getSimpleName())).get(5, TimeUnit.SECONDS));
      assertEquals(List.of("Await", "Await", "Now"), seen);
    } finally {
      mine.shutdown();
    }
    CompletableFuture<String> told = new CompletableFuture<>();
    Async.start(later.later(stamped(elsewhere)), Async.Done.of(told::complete, told::completeExceptionally));
    assertEquals("tea at 1700 on elsewhere", told.get(5, TimeUnit.SECONDS));
  }

  /** With no handler of Async, a program never waits: its future has ended when it is given. */
  static final class Clocked<V extends Clock> extends Has.Named<V> {
    Clocked(Has.Fixed<? extends V> handlers) { super(handlers); }
  }

  @Test
  void noHandlerOfAsyncAFutureThatHasEnded() {
    Clocked<?> clocked = Has.top().then(p -> Puts.clock(p, clockAt(1700))).then(p -> Has.as(p, Clocked::new));
    assertEquals(1700L, clocked.future(Fx.<Long, Clock, Clock>perform(new Clock.Now())).getNow(null));
  }

  /** A null in place of the handlers compiles where Java lets it, and fails where the class is made. */
  @Test
  void aNullFailsWhereTheClassIsMade() {
    NullPointerException thrown = assertThrows(NullPointerException.class, () -> new Clocked<Clock>(null));
    assertEquals("the handlers", thrown.getMessage());
  }
}
