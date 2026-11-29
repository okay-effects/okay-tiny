package okay.tiny;

import static okay.tiny.Fx.*;
import static okay.tiny.Async.*;
import static okay.tiny.Std.*;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ForkJoinPool;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

/** Asynchrony as an effect, on plain functions: one program, a handler that waits and one that does not. */
class AsyncTest {
  interface Count { State<Integer, Count> state = State.of(Count.class); }

  /** A service that answers later: each call keeps what to call, and the test calls it when it likes. */
  static final class Prices {
    final List<String> asked = new ArrayList<>();
    final List<Done<Integer>> pending = new ArrayList<>();
    final List<String> stopped = new ArrayList<>();

    Work<Integer> of(String item) {
      return done -> {
        asked.add(item);
        pending.add(done);
        done.whenCancelled(() -> stopped.add(item));           // a call that can be stopped says how
      };
    }
  }

  /** Where a program ended: what `start` is given to call. */
  static final class End<A> implements Done<A> {
    A value;
    Throwable failure;
    int calls;

    public void value(A given) { value = given; calls++; }
    public void failure(Throwable why) { failure = why; calls++; }
    boolean called() { return calls > 0; }
  }

  static Work<Integer> ready(int value) { return done -> done.value(value); }

  /** One price, then two at once. */
  static <R extends Async> Comp<Integer, R> total(Work<Integer> a, Work<Integer> b, Work<Integer> c) {
    return await(a).flatMap(first ->
        await(all(List.of(b, c))).map(two -> first + two.get(0) + two.get(1)));
  }

  @Test
  void theThreadThatRunsTheProgramWaits() {
    assertEquals(6, run(Fx.<Integer>top().handler(blocking()).handle(total(ready(1), ready(2), ready(3)))));
  }

  /** Under the handler that waits, a work may call back from another thread: the thread of the program waits for it. */
  @Test
  void theThreadWaitsForAWorkThatCallsFromAnother() {
    Work<Integer> elsewhere = done -> ForkJoinPool.commonPool().execute(() -> done.value(5));
    assertEquals(15, run(Fx.<Integer>top().handler(blocking()).handle(total(elsewhere, elsewhere, elsewhere))));
  }

  @Test
  void orNoThreadWaits() {
    Prices prices = new Prices();
    End<Integer> total = new End<>();
    start(total(prices.of("a"), prices.of("b"), prices.of("c")), total);
    assertFalse(total.called());
    assertEquals(List.of("a"), prices.asked);

    prices.pending.get(0).value(1);                           // the rest goes on, on the thread that called
    assertEquals(List.of("a", "b", "c"), prices.asked);       // many at once: both started before either has ended
    assertFalse(total.called());

    prices.pending.get(2).value(3);
    assertFalse(total.called());
    prices.pending.get(1).value(2);
    assertEquals(6, total.value);
    assertEquals(1, total.calls);
  }

  @Test
  void theRestGoesOnOnTheThreadThatEndedTheWork() throws Exception {
    Prices prices = new Prices();
    CompletableFuture<String> where = future(await(prices.of("a"))
        .map(price -> Thread.currentThread().getName()));
    Thread other = new Thread(() -> prices.pending.get(0).value(1), "the one that answered");
    other.start();
    assertEquals("the one that answered", where.get(5, TimeUnit.SECONDS));
  }

  /** The other handlers are in the program and go on with its rest: a state is the same state after a wait. */
  @Test
  void aStateGoesOnAcrossAWait() {
    Prices prices = new Prices();
    Comp<Integer, Async> counted = Fx.<Async, Final<Integer, Integer>>row().handler(Count.state.from(10))
        .handle(countedPrice(prices.of("a")))
        .map(Final::state);
    End<Integer> state = new End<>();
    start(counted, state);
    prices.pending.get(0).value(5);
    assertEquals(16, state.value);
  }

  static <R extends Async & Count> Comp<Integer, R> countedPrice(Work<Integer> price) {
    return Count.state.update(n -> n + 1).flatMap(x -> await(price))
        .flatMap(p -> Count.state.update(n -> n + p)).map(x -> 0);
  }

  static Work<Integer> failing(RuntimeException failure) { return done -> done.failure(failure); }

  /** What was to be closed is closed once, when the part has ended — not where the program first waited. */
  @Test
  void whatIsOpenStaysOpenAcrossAWait() {
    Prices prices = new Prices();
    List<String> log = new ArrayList<>();
    End<Integer> price = new End<>();
    start(ensuring(await(prices.of("a")), () -> log.add("closed")), price);
    assertEquals(List.of(), log);
    prices.pending.get(0).value(7);
    assertEquals(7, price.value);
    assertEquals(List.of("closed"), log);
  }

  @Test
  void aFailureOfTheWorkIsThrownInTheProgramWhereItWaited() {
    IllegalStateException down = new IllegalStateException("down");
    List<String> log = new ArrayList<>();

    Comp<Integer, Async> part = ensuring(await(failing(down)), () -> log.add("closed"));
    assertSame(down, assertThrows(IllegalStateException.class,
        () -> run(Fx.<Integer>top().handler(blocking()).handle(part))));
    assertEquals(List.of("closed"), log);

    Prices prices = new Prices();
    Comp<Integer, Async> later = ensuring(await(prices.of("a")), () -> log.add("closed later"));
    End<Integer> failed = new End<>();
    start(later, failed);
    prices.pending.get(0).failure(down);
    assertSame(down, failed.failure);                         // the program's end is told why, as it was
    assertNull(failed.value);
    assertEquals(List.of("closed", "closed later"), log);

    End<Integer> atOnce = new End<>();
    start(part, atOnce);
    assertSame(down, atOnce.failure);
  }

  /** A program can take the failure as a value: it asks the operation itself, and reads what the work ended with. */
  @Test
  void aFailureAsAValue() {
    IllegalStateException down = new IllegalStateException("down");
    Comp<String, Async> program = perform(new Async.Await<>(failing(down)))
        .map(ended -> ended.failure() == null ? "ok" : "failed: " + ended.failure().getMessage());
    assertEquals("failed: down", future(program).join());
  }

  /** Work that throws where it starts is work that failed. */
  @Test
  void aStartThatThrowsIsAFailureToo() {
    IllegalStateException down = new IllegalStateException("no connection");
    Work<Integer> broken = done -> { throw down; };
    End<Integer> end = new End<>();
    start(await(broken), end);
    assertSame(down, end.failure);
    assertSame(down, assertThrows(IllegalStateException.class,
        () -> run(Fx.<Integer>top().handler(blocking()).handle(await(broken)))));
  }

  /** A failure of the program itself, after a wait, is told to its end too: nothing is thrown at who called back. */
  @Test
  void aFailureOfTheProgramAfterAWaitIsItsEnds() {
    Prices prices = new Prices();
    IllegalStateException bug = new IllegalStateException("bug");
    End<Integer> end = new End<>();
    start(await(prices.of("a")).map(price -> { throw bug; }), end);
    prices.pending.get(0).value(1);                           // does not throw here
    assertSame(bug, end.failure);
  }

  /** A work calls `done` once: a second call, of either kind, is not heard. */
  @Test
  void aSecondCallIsNotHeard() {
    Prices prices = new Prices();
    End<Integer> end = new End<>();
    start(await(prices.of("a")).map(price -> price + 1), end);
    prices.pending.get(0).value(1);
    prices.pending.get(0).value(100);
    prices.pending.get(0).failure(new IllegalStateException("late"));
    assertEquals(2, end.value);
    assertEquals(1, end.calls);
    assertNull(end.failure);
  }

  /** Many at once is a plain function of works: it can be used with no program at all. */
  @Test
  void manyAtOnceIsOneWork() {
    Prices prices = new Prices();
    End<List<Integer>> end = new End<>();
    all(List.of(prices.of("a"), prices.of("b"), ready(3))).start(end);
    assertEquals(List.of("a", "b"), prices.asked);
    prices.pending.get(1).value(2);
    assertFalse(end.called());
    prices.pending.get(0).value(1);
    assertEquals(List.of(1, 2, 3), end.value);

    End<List<Integer>> none = new End<>();
    Async.<Integer>all(List.of()).start(none);
    assertEquals(List.of(), none.value);
  }

  /** All are waited for, and the failure told is the first in their order, whichever failed first. */
  @Test
  void theFirstFailureInTheirOrder() {
    Prices prices = new Prices();
    IllegalStateException first = new IllegalStateException("first"), second = new IllegalStateException("second");
    End<List<Integer>> end = new End<>();
    all(List.of(prices.of("a"), prices.of("b"), prices.of("c"))).start(end);
    prices.pending.get(1).failure(second);
    assertFalse(end.called());
    prices.pending.get(0).failure(first);
    assertFalse(end.called());
    prices.pending.get(2).value(3);
    assertSame(first, end.failure);
  }

  /** A program is a work — its end is a call of `done` — so programs side by side are works side by side. */
  @Test
  void twoProgramsSideBySide() {
    Prices prices = new Prices();
    Comp<Integer, Async> one = await(prices.of("a")).flatMap(a ->
        await(prices.of("a2")).map(b -> a + b));
    Comp<Integer, Async> other = await(prices.of("b")).map(b -> b * 10);
    End<List<Integer>> end = new End<>();
    start(await(all(List.of(work(one), work(other)))), end);
    assertEquals(List.of("a", "b"), prices.asked);            // both have begun
    prices.pending.get(1).value(4);                           // the other ends first
    prices.pending.get(0).value(1);
    assertEquals(List.of("a", "b", "a2"), prices.asked);
    prices.pending.get(2).value(2);
    assertEquals(List.of(3, 40), end.value);
  }

  /** Work that has ended as it is started is not waited for: a long program of it takes no stack. */
  @Test
  void workThatIsDoneTakesNoStack() {
    End<Integer> end = new End<>();
    start(AsyncTest.<Async>counting(0, 200_000), end);
    assertEquals(200_000, end.value);
  }

  static <R extends Async> Comp<Integer, R> counting(int from, int to) {
    return from == to ? pure(from) : await(ready(from + 1)).flatMap(next -> counting(next, to));
  }

  @Test
  void theObserverSeesTheOperationsAfterAWaitToo() {
    Prices prices = new Prices();
    List<String> seen = new ArrayList<>();
    Comp<Integer, Async> program = Fx.<Async, Final<Integer, Integer>>row().handler(Count.state.from(0))
        .handle(countedPrice(prices.of("a")))
        .map(Final::state);
    End<Integer> state = new End<>();
    start(program, state, op -> seen.add(op.getClass().getSimpleName()));
    assertEquals(List.of("Update", "Await"), seen);
    prices.pending.get(0).value(5);
    assertEquals(6, state.value);
    assertEquals(List.of("Update", "Await", "Update"), seen);
  }

  static <R extends Async> Comp<Long, R> sum(int left, long sum, Work<Long> work) {
    return left == 0 ? pure(sum) : await(work).flatMap(one -> sum(left - 1, sum + one, work));
  }

  /**
   * Work that another thread ends as soon as it sees it, twenty thousand times over: now it has ended before the
   * one that started it has left, and now just after. Either way the rest is gone on with by one of the two, once,
   * and never inside the clause that keeps it: the stack is no deeper at the last wait than at the first.
   */
  @Test
  void workThatEndsAsItIsStartedLeavesNoCallInACall() throws Exception {
    var given = new java.util.concurrent.atomic.AtomicReference<Done<Long>>();
    var going = new java.util.concurrent.atomic.AtomicBoolean(true);
    var first = new java.util.concurrent.atomic.AtomicInteger();
    var deepest = new java.util.concurrent.atomic.AtomicInteger();
    Thread ends = new Thread(() -> {
      while (going.get()) {
        Done<Long> done = given.getAndSet(null);
        if (done != null) done.value(1L); else Thread.onSpinWait();
      }
    });
    ends.setDaemon(true);
    ends.start();
    try {
      CompletableFuture<Long> sum = future(sum(20_000, 0, done -> {
        int depth = StackWalker.getInstance().walk(frames -> (int) frames.count());
        first.compareAndSet(0, depth);
        deepest.accumulateAndGet(depth, Math::max);
        given.set(done);
      }));
      assertEquals(20_000L, sum.get(60, TimeUnit.SECONDS));
      assertTrue(deepest.get() <= first.get() + 20, "the stack grew from " + first + " frames to " + deepest);
    } finally {
      going.set(false);
    }
  }

  /** And on a pool, where the work is also waited for. */
  @Test
  void workThatEndsOnAnotherThreadAtAnyMoment() throws Exception {
    CompletableFuture<Long> sum =
        future(sum(20_000, 0, done -> ForkJoinPool.commonPool().execute(() -> done.value(1L))));
    assertEquals(20_000L, sum.get(60, TimeUnit.SECONDS));
  }

  // ---- at the edge: a library's stage as a work, a program as a future

  @Test
  void aStageIsAWorkAndAProgramAFuture() {
    CompletableFuture<Integer> price = new CompletableFuture<>();
    CompletableFuture<Integer> twice = future(await(stage(() -> price)).map(p -> p * 2));
    assertFalse(twice.isDone());
    price.complete(21);
    assertEquals(42, twice.join());

    IllegalStateException down = new IllegalStateException("down");
    CompletableFuture<Integer> failed = future(await(stage(() -> CompletableFuture.supplyAsync(
        () -> { throw down; }))));
    assertSame(down, assertThrows(CompletionException.class, failed::join).getCause());
  }

  // ---- cancelling

  /** The work waited for is stopped, the wait ends with a cancelling thrown where the program waited — so what
   * was open is closed — and the program's end is told. What the work says after that is not heard. */
  @Test
  void aProgramCancelledWhileItWaits() {
    Prices prices = new Prices();
    List<String> log = new ArrayList<>();
    End<Integer> end = new End<>();
    Runnable cancel = start(ensuring(await(prices.of("a")), () -> log.add("closed"))
        .flatMap(a -> await(prices.of("b"))), end);
    assertEquals(List.of(), prices.stopped);

    cancel.run();
    assertEquals(List.of("a"), prices.stopped);
    assertEquals(List.of("closed"), log);
    assertTrue(end.failure instanceof CancellationException);
    assertEquals(List.of("a"), prices.asked);                 // the next work was never started

    prices.pending.get(0).value(1);                           // too late: not heard
    cancel.run();                                             // and a second cancelling does nothing
    assertEquals(1, end.calls);
    assertEquals(List.of("a"), prices.stopped);
  }

  /** A program that is not waiting is cancelled at its next wait, which is not started. */
  @Test
  void cancelledBetweenTwoWaitsTheNextIsNotStarted() {
    Prices prices = new Prices();
    End<Integer> end = new End<>();
    Runnable[] cancel = new Runnable[1];
    Comp<Integer, Async> program = await(prices.of("a")).flatMap(a -> {
      cancel[0].run();                                        // while the program runs, between its waits
      return await(prices.of("b"));
    });
    cancel[0] = start(program, end);
    prices.pending.get(0).value(1);
    assertEquals(List.of("a"), prices.asked);
    assertEquals(List.of(), prices.stopped);                  // a had ended: nothing to stop
    assertTrue(end.failure instanceof CancellationException);
  }

  @Test
  void aProgramThatHasEndedIsNotCancelled() {
    Prices prices = new Prices();
    End<Integer> end = new End<>();
    Runnable cancel = start(await(prices.of("a")), end);
    prices.pending.get(0).value(1);
    cancel.run();
    assertEquals(1, end.value);
    assertNull(end.failure);
    assertEquals(List.of(), prices.stopped);
  }

  /** A work says how it is stopped as it starts; one that says so after it was cancelled is stopped at once. */
  @Test
  void aWorkCancelledAsItStartsIsStoppedWhenItSaysHow() {
    List<String> log = new ArrayList<>();
    End<Integer> end = new End<>();
    Runnable[] cancel = new Runnable[1];
    Prices prices = new Prices();
    Work<Integer> slowToSay = done -> {
      cancel[0].run();                                        // cancelled while this work is being started
      done.whenCancelled(() -> log.add("stopped"));
    };
    cancel[0] = start(await(prices.of("a")).flatMap(a -> await(slowToSay)),
        end);
    prices.pending.get(0).value(1);
    assertEquals(List.of("stopped"), log);
    assertTrue(end.failure instanceof CancellationException);
  }

  /** Many at once, cancelled: each that has not ended is stopped. */
  @Test
  void manyAtOnceCancelledStopsEachThatHasNotEnded() {
    Prices prices = new Prices();
    End<List<Integer>> end = new End<>();
    Runnable cancel = start(await(
        all(List.of(prices.of("a"), prices.of("b"), prices.of("c")))),
        end);
    prices.pending.get(1).value(2);                           // b has ended
    cancel.run();
    assertEquals(List.of("a", "c"), prices.stopped);
    assertTrue(end.failure instanceof CancellationException);
    assertEquals(1, end.calls);
  }

  /** A program run as a work is cancelled with who waits for it: its own work is stopped, what it had open closed. */
  @Test
  void programsSideBySideAreCancelledTogether() {
    Prices prices = new Prices();
    List<String> log = new ArrayList<>();
    Comp<Integer, Async> one = ensuring(await(prices.of("a")), () -> log.add("one closed"));
    Comp<Integer, Async> other = ensuring(await(prices.of("b")), () -> log.add("other closed"));
    End<List<Integer>> end = new End<>();
    Runnable cancel = start(await(all(List.of(work(one), work(other)))), end);
    cancel.run();
    assertEquals(List.of("a", "b"), prices.stopped);
    assertEquals(List.of("one closed", "other closed"), log);
    assertTrue(end.failure instanceof CancellationException);
  }

  /** A program may take the cancelling as a value and go on to clean up; its later waits are not started. */
  @Test
  void aCancellingTakenAsAValue() {
    Prices prices = new Prices();
    End<String> end = new End<>();
    Comp<String, Async> program = perform(new Async.Await<>(prices.of("a")))
        .flatMap(first -> perform(new Async.Await<>(prices.of("b")))
            .map(second -> (first.failure() instanceof CancellationException ? "cancelled" : "ok") + ", then "
                + (second.failure() instanceof CancellationException ? "cancelled" : "ok")));
    Runnable cancel = start(program, end);
    cancel.run();
    assertEquals("cancelled, then cancelled", end.value);
    assertEquals(List.of("a"), prices.asked);
  }

  /** Under the handler that waits, the thread interrupted stops the work, and the wait ends with the interruption. */
  @Test
  void theThreadInterruptedStopsTheWork() throws Exception {
    Prices prices = new Prices();
    var thrown = new java.util.concurrent.atomic.AtomicReference<Throwable>();
    var started = new java.util.concurrent.CountDownLatch(1);
    Work<Integer> price = done -> { prices.of("a").start(done); started.countDown(); };
    Thread waits = new Thread(() -> {
      try {
        run(Fx.<Integer>top().handler(blocking()).handle(await(price)));
      } catch (Throwable failure) {
        thrown.set(failure);
      }
    });
    waits.start();
    assertTrue(started.await(5, TimeUnit.SECONDS));
    waits.interrupt();
    waits.join(5_000);
    assertEquals(List.of("a"), prices.stopped);
    assertTrue(thrown.get() instanceof CompletionException && thrown.get().getCause() instanceof InterruptedException,
        String.valueOf(thrown.get()));
  }

  /** At the edge: a future cancelled cancels its program; a work that is a stage, cancelled, cancels the stage. */
  @Test
  void aFutureCancelledCancelsItsProgramAndAStage() {
    Prices prices = new Prices();
    CompletableFuture<Integer> price = future(await(prices.of("a")));
    assertTrue(price.cancel(true));
    assertEquals(List.of("a"), prices.stopped);

    CompletableFuture<Integer> stage = new CompletableFuture<>();
    End<Integer> end = new End<>();
    Runnable cancel = start(await(stage(() -> stage)), end);
    cancel.run();
    assertTrue(stage.isCancelled());
    assertTrue(end.failure instanceof CancellationException);
    assertEquals(1, end.calls);
  }

  /**
   * A cancelling and the end of the work at the same moment, from two threads, twenty thousand times: the wait ends
   * with one of the two, the program's end is told once, and nothing waits for ever.
   */
  @Test
  void aCancellingAndAnEndAtTheSameMoment() throws Exception {
    java.util.concurrent.ExecutorService other = java.util.concurrent.Executors.newSingleThreadExecutor();
    try {
      int cancelled = 0;
      for (int i = 0; i < 20_000; i++) {
        var pending = new java.util.concurrent.atomic.AtomicReference<Done<Integer>>();
        var calls = new java.util.concurrent.atomic.AtomicInteger();
        CompletableFuture<Object> end = new CompletableFuture<>();
        Runnable cancel = start(await(pending::set), Done.of(
            value -> { calls.incrementAndGet(); end.complete(value); },
            why -> { calls.incrementAndGet(); end.complete(why); }));
        var ends = other.submit(() -> pending.get().value(7));
        cancel.run();
        Object how = end.get(10, TimeUnit.SECONDS);
        ends.get(10, TimeUnit.SECONDS);
        assertTrue(how.equals(7) || how instanceof CancellationException, String.valueOf(how));
        assertEquals(1, calls.get());
        if (how instanceof CancellationException) cancelled++;
      }
      assertTrue(cancelled > 0, "the cancelling never came first in twenty thousand");
    } finally {
      other.shutdownNow();
    }
  }

  // ---- the first of several, and a limit: functions of works

  /** The first to end is what the wait ends with; the others are stopped, and what they say later is not heard. */
  @Test
  void theFirstOfSeveral() {
    Prices prices = new Prices();
    End<Integer> end = new End<>();
    start(await(first(List.of(prices.of("a"), prices.of("b"), prices.of("c")))), end);
    assertEquals(List.of("a", "b", "c"), prices.asked);       // all started
    prices.pending.get(1).value(2);
    assertEquals(2, end.value);
    assertEquals(List.of("a", "c"), prices.stopped);          // the others stopped; the one that ended is not
    prices.pending.get(0).value(1);
    prices.pending.get(2).failure(new IllegalStateException("late"));
    assertEquals(1, end.calls);
  }

  /** The first to end may have failed: that is what the wait ends with. */
  @Test
  void theFirstToEndMayHaveFailed() {
    Prices prices = new Prices();
    IllegalStateException down = new IllegalStateException("down");
    End<Integer> end = new End<>();
    start(await(first(List.of(prices.of("a"), prices.of("b")))), end);
    prices.pending.get(0).failure(down);
    assertSame(down, end.failure);
    assertEquals(List.of("b"), prices.stopped);
  }

  /** A work that has ended as it is started is the first: those after it are not started. */
  @Test
  void aWorkThatEndsAsItStartsIsTheFirst() {
    Prices prices = new Prices();
    End<Integer> end = new End<>();
    first(List.of(prices.of("a"), ready(7), prices.of("c"))).start(end);
    assertEquals(7, end.value);
    assertEquals(List.of("a"), prices.asked);
    assertEquals(List.of("a"), prices.stopped);
    assertThrows(IllegalArgumentException.class, () -> first(List.of()));
  }

  @Test
  void theFirstOfSeveralCancelledStopsThemAll() {
    Prices prices = new Prices();
    End<Integer> end = new End<>();
    Runnable cancel = start(await(first(List.of(prices.of("a"), prices.of("b")))), end);
    cancel.run();
    assertEquals(List.of("a", "b"), prices.stopped);
    assertTrue(end.failure instanceof CancellationException);
  }

  /** Programs are works: of two programs the one that ends first wins, and the other is cancelled — closed. */
  @Test
  void theFirstOfTwoPrograms() {
    Prices prices = new Prices();
    List<String> log = new ArrayList<>();
    Comp<String, Async> slow = ensuring(await(prices.of("slow")).map(p -> "slow " + p),
        () -> log.add("slow closed"));
    Comp<String, Async> quick = await(prices.of("quick")).map(p -> "quick " + p);
    End<String> end = new End<>();
    start(await(first(List.of(work(slow), work(quick)))), end);
    prices.pending.get(1).value(3);
    assertEquals("quick 3", end.value);
    assertEquals(List.of("slow"), prices.stopped);
    assertEquals(List.of("slow closed"), log);
  }

  /** A limit is any work: the work ended first, the limit is stopped; the limit first, the work is, and the wait
   * fails with TimedOut, thrown where the program waited. */
  @Test
  void aWorkWithinALimit() {
    Prices prices = new Prices();
    Prices limits = new Prices();
    End<Integer> inTime = new End<>();
    start(await(within(prices.of("a"), limits.of("limit"))), inTime);
    prices.pending.get(0).value(5);
    assertEquals(5, inTime.value);
    assertEquals(List.of("limit"), limits.stopped);
    assertEquals(List.of(), prices.stopped);

    List<String> log = new ArrayList<>();
    End<Integer> late = new End<>();
    start(ensuring(await(within(prices.of("b"), limits.of("limit 2"))), () -> log.add("closed")),
        late);
    limits.pending.get(1).value(0);                           // the limit ends first
    assertTrue(late.failure instanceof TimedOut, String.valueOf(late.failure));
    assertEquals(List.of("b"), prices.stopped);
    assertEquals(List.of("closed"), log);
    prices.pending.get(1).value(9);                           // too late: not heard
    assertEquals(1, late.calls);
  }

  /** With a real timer: a work that never ends fails when its time has passed; one that ends in time does not. */
  @Test
  void aWorkWithinATime() throws Exception {
    Prices prices = new Prices();
    CompletableFuture<Integer> late = future(await(
        within(prices.of("never"), java.time.Duration.ofMillis(30))));
    Throwable why = assertThrows(java.util.concurrent.ExecutionException.class,
        () -> late.get(10, TimeUnit.SECONDS)).getCause();
    assertTrue(why instanceof TimedOut, String.valueOf(why));
    assertEquals(List.of("never"), prices.stopped);

    assertEquals(4, future(await(within(ready(4), java.time.Duration.ofSeconds(30))))
        .get(10, TimeUnit.SECONDS));
    assertEquals("after", future(await(after(java.time.Duration.ofMillis(10))).map(none -> "after"))
        .get(10, TimeUnit.SECONDS));
  }

  /** A timer that is stopped never ends: a program cancelled while it sleeps ends at once, with the cancelling. */
  @Test
  void aTimerCancelled() throws Exception {
    End<Void> end = new End<>();
    Runnable cancel = start(await(after(java.time.Duration.ofSeconds(60))), end);
    assertFalse(end.called());
    cancel.run();
    assertTrue(end.failure instanceof CancellationException);
    assertEquals(1, end.calls);
  }

  /** Under the handler that waits, too: the thread waits no longer than the limit. */
  @Test
  void aLimitUnderTheHandlerThatWaits() {
    Prices prices = new Prices();
    Comp<Integer, Async> program = await(within(prices.of("never"),
        java.time.Duration.ofMillis(30)));
    assertThrows(TimedOut.class, () -> run(Fx.<Integer>top().handler(blocking()).handle(program)));
    assertEquals(List.of("never"), prices.stopped);
  }

  // ---- where the program goes on: on an executor said for a work, or once for every wait of a part

  @Test
  void theProgramGoesOnOnTheExecutorSaid() throws Exception {
    java.util.concurrent.ExecutorService mine = java.util.concurrent.Executors.newSingleThreadExecutor(
        task -> new Thread(task, "mine"));
    try {
      Work<Integer> elsewhere = done -> new Thread(() -> done.value(4), "elsewhere").start();
      // as the work ends: on its thread. This work ends only when the program has begun to wait for it: one that
      // ends as it is started is gone on with by its starter, where it was started — and a thread just made may
      // well have ended by then
      var waiting = new java.util.concurrent.CountDownLatch(1);
      Work<Integer> later = done -> new Thread(() -> {
        try { waiting.await(); } catch (InterruptedException stopped) { return; }
        done.value(4);
      }, "elsewhere").start();
      var onItsThread = future(await(later).map(four -> Thread.currentThread().getName()));
      waiting.countDown();
      assertEquals("elsewhere", onItsThread.get(5, TimeUnit.SECONDS));
      // one work, onto an executor
      assertEquals("mine", future(await(onto(mine, elsewhere)).map(four -> Thread.currentThread().getName()))
          .get(5, TimeUnit.SECONDS));
      // every wait of a part, said once among the handlers; a failure goes on there too
      Comp<String, Async> part = Fx.<Async, String>row().handler(goingOn(mine)).handle(
          await(elsewhere).flatMap(four -> await(elsewhere)).map(four -> Thread.currentThread().getName()));
      assertEquals("mine", future(part).get(5, TimeUnit.SECONDS));
      Work<Integer> failing = done -> new Thread(() -> done.failure(new IllegalStateException("down"))).start();
      List<String> closedOn = new ArrayList<>();
      Comp<Integer, Async> failed = Fx.<Async, Integer>row().handler(goingOn(mine)).handle(
          ensuring(await(failing), () -> closedOn.add(Thread.currentThread().getName())));
      assertThrows(java.util.concurrent.ExecutionException.class, () -> future(failed).get(5, TimeUnit.SECONDS));
      assertEquals(List.of("mine"), closedOn);
    } finally {
      mine.shutdown();
    }
    // an executor that refuses: the wait fails with the refusal, and does not hang
    java.util.concurrent.ExecutionException refused = assertThrows(java.util.concurrent.ExecutionException.class,
        () -> future(await(onto(mine, done -> done.value(1)))).get(5, TimeUnit.SECONDS));
    assertEquals(java.util.concurrent.RejectedExecutionException.class, refused.getCause().getClass());
  }

  // ---- found by a review: a work that says two things that stop it; an end told once; what is at hand goes on

  @Test
  void aWorkMaySayMoreThanOneThingThatStopsIt() {
    List<String> stopped = new ArrayList<>();
    Work<Integer> request = done -> {
      done.whenCancelled(() -> stopped.add("the request"));
      done.whenCancelled(() -> stopped.add("its timer"));
    };
    start(await(request), Done.of(value -> { }, why -> { })).run();
    assertEquals(List.of("the request", "its timer"), stopped);
  }

  /** What the program's own `done` throws when it is told the end is its own: the program is not told again. */
  @Test
  void theEndIsToldOnceEvenWhereBeingToldThrows() {
    List<String> told = new ArrayList<>();
    IllegalStateException thrown = assertThrows(IllegalStateException.class, () -> start(await(ready(4)),
        Done.of(value -> {
          told.add("value " + value);
          throw new IllegalStateException("the done's own");
        }, why -> told.add("failure " + why))));
    assertEquals("the done's own", thrown.getMessage());
    assertEquals(List.of("value 4"), told);
  }

  /** What who started a program has at hand reaches every work — through all, first, onto, a program as a work. */
  @Test
  void whatIsAtHandGoesOnToEveryWork() throws Exception {
    List<String> had = new java.util.concurrent.CopyOnWriteArrayList<>();
    java.util.function.Function<String, Work<Integer>> asking = name -> done -> {
      had.add(name + " " + done.carried(String.class));
      new Thread(() -> done.value(1)).start();
    };
    // a program as a work: its SECOND wait — after it went on on another thread — has it too
    Comp<Integer, Async> inner = await(asking.apply("inner first"))
        .flatMap(one -> await(asking.apply("inner second")));
    Comp<Integer, Async> program = await(all(List.of(asking.apply("in all"), work(inner))))
        .flatMap(both -> await(first(List.of(asking.apply("in first")))))
        .flatMap(one -> await(onto(Runnable::run, asking.apply("onto"))))
        .flatMap(one -> await(within(asking.apply("within"), java.time.Duration.ofSeconds(30))));
    CompletableFuture<Integer> ended = new CompletableFuture<>();
    start(program, new Done<Integer>() {
      @Override public void value(Integer value) { ended.complete(value); }

      @Override public void failure(Throwable why) { ended.completeExceptionally(why); }

      @Override public <T> T carried(Class<T> type) { return type == String.class ? type.cast("mine") : null; }
    });
    assertEquals(1, ended.get(5, TimeUnit.SECONDS));
    assertEquals(List.of("in all mine", "inner first mine", "inner second mine", "in first mine", "onto mine",
        "within mine"), had);
  }

  /**
   * A work ended by another thread before the one that started it has left: the program goes on on the thread
   * that ended it — not, by chance, on the starter. Here the starter is held until the other thread has ended the
   * work, so it is so every time; and `onto` hands the rest to its executor in the same case.
   */
  @Test
  void aWorkEndedByAnotherThreadWhileItIsStartedGoesOnThere() throws Exception {
    Work<Integer> endedBeforeTheStarterLeaves = done -> {
      Thread other = new Thread(() -> done.value(4), "other");
      other.start();
      try {
        other.join();
      } catch (InterruptedException interrupted) {
        Thread.currentThread().interrupt();
      }
    };
    assertEquals("other", future(await(endedBeforeTheStarterLeaves).map(four -> Thread.currentThread().getName()))
        .get(5, TimeUnit.SECONDS));

    java.util.concurrent.ExecutorService mine = java.util.concurrent.Executors.newSingleThreadExecutor(
        task -> new Thread(task, "mine"));
    try {
      Work<Integer> handedBeforeTheStarterLeaves = done -> {
        java.util.concurrent.CountDownLatch told = new java.util.concurrent.CountDownLatch(1);
        mine.execute(() -> {
          done.value(4);
          told.countDown();
        });
        try {
          told.await();
        } catch (InterruptedException interrupted) {
          Thread.currentThread().interrupt();
        }
      };
      assertEquals("mine", future(await(handedBeforeTheStarterLeaves).map(four -> Thread.currentThread().getName()))
          .get(5, TimeUnit.SECONDS));
    } finally {
      mine.shutdown();
    }
    // ended on the starting thread itself, as it is started: the program goes on there, and takes no stack
    assertEquals(Thread.currentThread().getName(),
        future(await(ready(4)).map(four -> Thread.currentThread().getName())).get(5, TimeUnit.SECONDS));
  }
}
