package okay.tiny;

import static okay.tiny.Fx.*;
import static okay.tiny.Shop.*;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

/** The handlers of an application put once, and its row named: an entry point runs a program in a line. */
class BoundaryTest {
  /** What makes the handlers — in a service, a bean that holds the repositories and the clients. */
  static final class Desk {
    final Map<String, Integer> left = Map.of("tea", 5, "cup", 1);
    int counters;

    <B, R> Handler<Stock, B, B, R> stock() { return Shop.stock(left); }

    <B, R> Handler<Clock, B, B, R> clock() { return clockAt(1700); }

    /** A handler with a state: made anew for each program that is run. */
    <B, R> Handler<Counter, B, B, R> counter() {
      counters++;
      return counting();
    }
  }

  /** The row, named once: what a use case of this application may ask. */
  static final class Orders<V extends Stock & Refusal & Clock> extends Boundary.Named<V> {
    Orders(Boundary.Fixed<? extends V> handlers) { super(handlers); }
  }

  static final Cart GOOD = new Cart("ann@mail", List.of(new Line("tea", 2), new Line("cup", 1)));
  static final Cart TOO_MANY = new Cart("ann@mail", List.of(new Line("cup", 3)));

  final Desk desk = new Desk();
  final Orders<?> orders =
      Boundary.top().handler(Shop::first).handler(desk::clock).handler(desk::stock).as(Orders::new);

  @Test
  void anEntryPointRunsAProgramInALine() {
    assertEquals(new Order("ann@mail", 2, 1700), orders.run(place(GOOD)));
    // what a handler throws is thrown as it is
    BadRequest refused = assertThrows(BadRequest.class, () -> orders.run(place(TOO_MANY)));
    assertEquals("cup: out of stock", refused.getMessage());
    // a program of fewer effects is a program of the row too; and of another type of result
    assertEquals(1700L, orders.run(perform(new Clock.Now())));
  }

  @Test
  void anObserverSeesEveryOperation() {
    List<String> seen = new ArrayList<>();
    orders.run(place(GOOD), op -> seen.add(op.getClass().getSimpleName()));
    assertEquals(List.of("Reserve", "Reserve", "Now"), seen);
  }

  /** Without a name, where the handlers and the program meet in one expression: a test, a main. */
  @Test
  void aBoundaryRunsAProgramItself() {
    assertEquals(new Order("ann@mail", 2, 1700),
        Boundary.top().handler(Shop::first).handler(desk::clock).handler(desk::stock).run(place(GOOD)));
  }

  /** A handler is made for each run: one with a state begins anew, and two runs do not share it. */
  @Test
  void aHandlerIsMadeAnewForEachRun() {
    Boundary<Counter> counted = Boundary.top().handler(desk::counter);
    assertEquals(3, counted.run(count(3)));
    assertEquals(3, counted.run(count(3)));
    assertEquals(2, desk.counters);
  }

  // ---- a program that waits, under one boundary: the thread waits (run), or none does (future)

  static final class Later<V extends Clock & Async> extends Boundary.Named<V> {
    Later(Boundary.Fixed<? extends V> handlers) { super(handlers); }
  }

  static <R extends Clock & Async> Comp<String, R> stamped(Async.Work<String> said) {
    return Async.await(said).flatMap(word -> perform(new Clock.Now())
        .map(at -> word + " at " + at + " on " + Thread.currentThread().getName()));
  }

  @Test
  void oneBoundaryBothMeaningsOfWaiting() throws Exception {
    Later<?> later = Boundary.top().handler(Async.waits).handler(desk::clock).as(Later::new);
    Async.Work<String> elsewhere = done -> new Thread(() -> done.value("tea"), "elsewhere").start();

    // run: this thread waits, and goes on itself
    assertEquals("tea at 1700 on " + Thread.currentThread().getName(), later.run(stamped(elsewhere)));
    // future: no thread waits; the program goes on where the work ended, or on the executor said. The work ends
    // here only when the program has begun to wait for it: one that ends as it is started is gone on with by its
    // starter, where it was started — and a thread just made may well have ended by then
    var waiting = new java.util.concurrent.CountDownLatch(1);
    Async.Work<String> afterTheWaitBegan = done -> new Thread(() -> {
      try { waiting.await(); } catch (InterruptedException stopped) { return; }
      done.value("tea");
    }, "elsewhere").start();
    var whereItEnded = later.future(stamped(afterTheWaitBegan));
    waiting.countDown();
    assertEquals("tea at 1700 on elsewhere", whereItEnded.get(5, TimeUnit.SECONDS));
    ExecutorService mine = Executors.newSingleThreadExecutor(task -> new Thread(task, "mine"));
    try {
      List<String> seen = new ArrayList<>();
      assertEquals("tea at 1700 on mine", later.future(stamped(elsewhere), mine,
          op -> seen.add(op.getClass().getSimpleName())).get(5, TimeUnit.SECONDS));
      assertEquals(List.of("Await", "Await", "Now"), seen);      // asked, asked again onto the executor, the clock
    } finally {
      mine.shutdown();
    }
    // with only waiting left to say: a program of Async, for start — or for another library's way to wait
    CompletableFuture<String> told = new CompletableFuture<>();
    Async.start(later.later(stamped(elsewhere)), Async.Done.of(told::complete, told::completeExceptionally));
    assertEquals("tea at 1700 on elsewhere", told.get(5, TimeUnit.SECONDS));
    // a boundary with no handler of Async: its programs never wait, and the future has ended
    assertEquals(1700L, Boundary.top().handler(desk::clock).future(perform(new Clock.Now())).getNow(null));
  }
}
