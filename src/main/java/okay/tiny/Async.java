package okay.tiny;

import static okay.tiny.Fx.*;

import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.Supplier;
import okay.tiny.Async.Done;
import okay.tiny.Async.Ended;

/**
 * Work that ends later, as an effect — and all of it: the effect, its two handlers and the functions of works.
 * Nothing here is of the kernel; it is written with what Fx gives, and an application that waits for nothing does
 * not need this file.
 *
 * <p>The effect is plain functions: a work is a function given what to call when it has ended, and the one
 * operation holds it. There is no future, no stage and no thread in the effect; a library's own way to wait — a
 * `CompletionStage`, a client's callback, a timer — becomes a work in a line (`stage`, at the end).
 *
 * <p>{@code import static okay.tiny.Async.*;} — a row says `R extends Async`.
 */
public sealed interface Async {
  record Await<X>(Work<X> work) implements Async, Op<Ended<X>, Async> {}

  /** Given what to call, it starts; nothing is started when it is made. It calls `done` once, from any thread. */
  @FunctionalInterface
  public interface Work<X> {
    void start(Done<X> done);
  }

  /** What a work calls when it has ended: with what it gave, or with why it failed. A second call is not heard. */
  public interface Done<X> {
    void value(X value);

    void failure(Throwable why);

    /**
     * A work that can be stopped says how, as it starts: `done.whenCancelled(call::cancel)`. `stop` is run when who
     * waits for the work is cancelled — at once, if that has happened already — and never once the work has ended.
     * A work that cannot be stopped says nothing: it runs on, and what it ends with is not heard.
     */
    default void whenCancelled(Runnable stop) {}

    /**
     * What who waits for the work has at hand, of this type — a context of a framework's, as Reactor's — or null.
     * It is the one who started the program that says it, and it goes through: a `done` made of another gives
     * what that one has, so a work inside `all`, `first`, `onto`, or a program run as a work, has it too.
     */
    default <T> T carried(Class<T> type) { return null; }

    static <X> Done<X> of(Consumer<? super X> value, Consumer<? super Throwable> failure) {
      return new Done<>() {
        public void value(X given) { value.accept(given); }
        public void failure(Throwable why) { failure.accept(why); }
      };
    }
  }

  /** What a work ended with: the answer of `Await`. `await` reads it; a program that wants a failure as a value asks
   * `Await` itself. A wait that was cancelled ended with a `CancellationException`. */
  public record Ended<X>(X value, Throwable failure) {
    /** What it gave; its failure thrown as it was, where it is not a checked one. */
    public X get() {
      if (failure == null) return value;
      if (failure instanceof RuntimeException unchecked) throw unchecked;
      if (failure instanceof Error error) throw error;
      throw new CompletionException(failure);
    }
  }

  /** The work is started when this is asked, not when the program is made. Its failure is thrown here, in the
   * program, where what was to be closed is. */
  public static <X, R extends Async> Comp<X, R> await(Work<X> work) {
    return Fx.<Ended<X>, Async, R>perform(new Async.Await<>(Objects.requireNonNull(work))).map(Ended::get);
  }

  /**
   * Many at once is one work, made of the others by a plain function: each is started before any is waited for,
   * and it ends when the last of them has. The kernel's rule for many at once — one operation that holds them all —
   * with nothing said to the handler: it waits for one work. Cancelled, it stops each that has not ended.
   */
  public static <X> Work<List<X>> all(List<Work<X>> works) {
    List<Work<X>> each = List.copyOf(works);
    return done -> {
      int count = each.size();
      if (count == 0) {
        done.value(List.of());
        return;
      }
      Object[] given = new Object[count];
      Throwable[] failed = new Throwable[count];
      AtomicInteger left = new AtomicInteger(count);
      List<Heard<X>> heard = new ArrayList<>();
      for (int i = 0; i < count; i++) {
        int at = i;
        heard.add(new Heard<>(done) {
          @Override void ended(X value, Throwable why) {
            given[at] = value;
            failed[at] = why;
            if (left.decrementAndGet() != 0) return;
            for (Throwable first : failed) {
              if (first != null) {
                done.failure(first);
                return;
              }
            }
            @SuppressWarnings("unchecked") // each slot holds what its work of X gave
            List<X> all = (List<X>) Collections.unmodifiableList(Arrays.asList(given));
            done.value(all);
          }
        });
      }
      done.whenCancelled(() -> heard.forEach(Heard::cancel));
      for (int i = 0; i < count; i++) begin(each.get(i), heard.get(i));
    };
  }

  /**
   * The first of several is one work, made of the others by a plain function: each is started, in their order, and
   * it ends with what the FIRST of them to end ended with — what it gave, or why it failed. The others are then
   * stopped, those that said how, before `done` is called; what they end with is not heard. A work that has ended as
   * it is started is the first: those after it are not started. Cancelled, it stops them all.
   */
  public static <X> Work<X> first(List<Work<X>> works) {
    List<Work<X>> each = List.copyOf(works);
    if (each.isEmpty()) throw new IllegalArgumentException("the first of no work never ends");
    return done -> {
      AtomicBoolean ended = new AtomicBoolean();
      List<Heard<X>> heard = new ArrayList<>();
      for (int i = 0; i < each.size(); i++) {
        heard.add(new Heard<>(done) {
          @Override void ended(X value, Throwable why) {
            if (!ended.compareAndSet(false, true)) return;
            heard.forEach(Heard::cancel);                    // the one that ended is not stopped: it has ended
            if (why != null) done.failure(why); else done.value(value);
          }
        });
      }
      done.whenCancelled(() -> heard.forEach(Heard::cancel));
      for (int i = 0; i < each.size() && !ended.get(); i++) begin(each.get(i), heard.get(i));
    };
  }

  /**
   * The work, unless `limit` ends first: then the work is stopped and this one fails with `TimedOut`. A
   * function of two works — the first of the work and of a limit turned into a failure; the limit is any work, a
   * timer (`after`) or a signal of the application's own. The work ended first, the limit is stopped.
   */
  public static <X> Work<X> within(Work<X> work, Work<?> limit) {
    Objects.requireNonNull(work);
    Objects.requireNonNull(limit);
    return first(List.of(work, done -> late(limit, done)));
  }

  /** What a work within a limit failed with when the limit ended first. Unchecked, so that it is thrown in the
   * program as it is, as a cancelling is. */
  public static final class TimedOut extends RuntimeException {
    private static final long serialVersionUID = 1L;

    public TimedOut() { super("the limit ended first"); }
  }

  private static <X, T> void late(Work<T> limit, Done<X> done) {
    Heard<T> heard = new Heard<>(done) {
      @Override void ended(T value, Throwable why) { done.failure(why != null ? why : new TimedOut()); }
    };
    done.whenCancelled(heard::cancel);
    begin(limit, heard);
  }

  /** The work, unless it takes longer than `limit`: `await(within(sent, Duration.ofSeconds(2)))`. */
  public static <X> Work<X> within(Work<X> work, Duration limit) { return within(work, after(limit)); }

  /**
   * A timer as a work: it ends, with nothing, when the time has passed; stopped, it never does. At the edge — the
   * time is the JDK's (the delay of a `CompletableFuture`, one thread for every timer of the process), and a
   * program that must not wait for real in a test is given another limit: any work is one.
   */
  public static Work<Void> after(Duration time) {
    long nanos = time.toNanos();
    return done -> {
      CompletableFuture<Void> timer =
          new CompletableFuture<Void>().completeOnTimeout(null, nanos, TimeUnit.NANOSECONDS);
      done.whenCancelled(() -> timer.cancel(false));
      timer.thenRun(() -> done.value(null));
    };
  }

  /** The work started; one that throws where it starts is a work that failed. */
  private static <X> void begin(Work<X> work, Done<X> done) {
    try {
      work.start(done);
    } catch (Throwable thrown) {
      done.failure(thrown);
    }
  }

  /**
   * `blocking()` as a step of a `Has`: {@code Has.top().then(Async::blocking).then(..)}. Under a `Has.Named`'s `run`
   * the thread waits; under its `future` and `later` this one step is left out, and no thread does.
   */
  static <R, P, M extends P, A, B> Has<R, M, ? extends Async, A, B> blocking(Has<R, P, M, A, B> in) {
    return Has.<R, P, M, A, B>waiting(in, Async.<A, M>blocking());
  }

  /**
   * Any handler of Async put among those of a Has — {@code Async.put(p, goingOn(executor))} — so that javac knows it
   * is answered. (The one that waits on the thread is {@code Async::blocking}, a step future and later leave out.)
   */
  @SuppressWarnings("unchecked")
  static <R, P, M extends P, X, A, B> Has<R, M, ? extends Async, X, B> put(Has<R, P, M, A, B> in,
                                                                           Handler<Async, X, A, ? super M> handler) {
    return (Has<R, M, ? extends Async, X, B>) Has.put(in, handler);
  }

  /**
   * One meaning: the thread that runs the program waits. A handler like any other, anywhere among the others.
   * The thread interrupted, the work is stopped and the wait ends with the interruption.
   */
  public static <B, R> Handler<Async, B, B, R> blocking() {
    return handling(Async.class, op -> switch (op) {
      case Async.Await<?> await -> waited(await);
    });
  }

  private static <X, B, R> Case<Async, Void, B, R> waited(Async.Await<X> await) {
    AtomicReference<Ended<X>> ended = new AtomicReference<>();
    CountDownLatch called = new CountDownLatch(1);
    Heard<X> heard = new Heard<>(null) {
      @Override void ended(X value, Throwable why) {
        ended.set(new Ended<>(value, why));
        called.countDown();
      }
    };
    begin(await.work(), heard);
    try {
      called.await();
    } catch (InterruptedException interrupted) {
      heard.cancel();
      Thread.currentThread().interrupt();
      return answer(await, new Ended<>(null, interrupted));
    }
    return answer(await, ended.get());
  }

  /**
   * The other: no thread waits. The program is run to where it first has to wait; its rest goes on, each time, on
   * the thread that calls the work's `done`. The program's own end is a call of `done` — what it gave, or why it
   * failed, the work's failure or its own — so `start` throws nothing. Only `Async` may be left in the row: the
   * other handlers are in the program, and go on with it.
   *
   * <p>What it gives back CANCELS the program: the work it waits for is stopped, if it said how; that wait ends
   * with a `CancellationException`, thrown in the program where it waited, so what was to be closed is closed; and
   * `done` is told that failure. A program that is not waiting is cancelled at its next wait, which is not
   * started. After the program has ended it does nothing.
   */
  public static <A> Runnable start(Comp<A, Async> program, Done<? super A> done) { return start(program, done, null); }

  /** With an observer, as `run(program, see)`. */
  public static <A> Runnable start(Comp<A, Async> program, Done<? super A> done, Consumer<? super Op<?, ?>> see) {
    Objects.requireNonNull(done);
    Going going = new Going();
    Handler<Async, A, Void, Object> later = folding(Async.class, null, (s, a) -> {
      going.told = true;                  // whatever `done` then throws is its own: the program is not told twice
      done.value(a);
      return null;
    }, op -> switch (op) {
      case Async.Await<?> await -> later(await, done, see, going);
    });
    Wait.go(Fx.<Void>top().handler(later).handle(program), done, see, going);
    return going::cancel;
  }

  /** A program is a work: so programs side by side are works side by side — `await(all(List.of(work(p), work(q))))`.
   * Cancelled as a work, the program is cancelled. */
  public static <A> Work<A> work(Comp<A, Async> program) { return done -> done.whenCancelled(start(program, done)); }

  /**
   * The clause keeps the rest and starts the work. Who goes on with the rest is settled once, between the one that
   * starts the work, the one that ends it and the one that cancels, whatever threads they are. A wait that has ended
   * by the time its work is started leaves the rest to the one that started it, who goes on here, in this run; any
   * later, the starter has left, and the rest goes on where `done` or the cancelling is called, in a run of its
   * own. So the rest is never run inside this clause, and never by two.
   */
  private static <X> Case<Async, Void, Void, Object> later(Async.Await<X> await, Done<?> done,
                                                           Consumer<? super Op<?, ?>> see, Going going) {
    return keep(await, (s, k) -> {
      // cancelled between its waits: this one is not started
      if (going.cancelled) return k.apply(new Ended<>(null, new CancellationException()), null);
      Wait<X> wait = new Wait<>(k, done, see, going);
      going.waiting.set(wait);
      if (going.cancelled) wait.cancel();                                    // cancelled as this wait began
      if (!wait.isCancelled()) begin(await.work(), wait);
      if (wait.at.compareAndSet(Wait.STARTING, Wait.WAITING)) return pure(null);     // the run ends here
      // ended on this thread as it was started: go on here. Ended by another thread meanwhile: that one goes on
      return wait.at.get() == Wait.ENDED_AS_IT_STARTED ? k.apply(wait.with, null) : pure(null);
    });
  }

  // -- where the program goes on. Under `start` it is the thread that ends the work — a client's, often one that
  // must not be kept. These say another.

  /**
   * The work, with its end told on `executor`: who waits for it goes on there, not on the thread that ended it.
   * A function of a work. An executor that refuses is a failure of the work, told where it was refused.
   */
  public static <X> Work<X> onto(Executor executor, Work<X> work) {
    Objects.requireNonNull(executor);
    Objects.requireNonNull(work);
    return done -> begin(work, new Done<X>() {
      @Override public void value(X value) { hand(() -> done.value(value)); }

      @Override public void failure(Throwable why) { hand(() -> done.failure(why)); }

      @Override public void whenCancelled(Runnable stop) { done.whenCancelled(stop); }

      @Override public <T> T carried(Class<T> type) { return done.carried(type); }

      private void hand(Runnable told) {
        try {
          executor.execute(told);
        } catch (RuntimeException refused) {
          done.failure(refused);
        }
      }
    });
  }

  /**
   * Every wait of the part goes on on `executor`: a handler of `Async` that asks each work again, outside, as
   * `onto(executor, work)` — so `Async` stays in the row, for `start` or `future`. Said once, where the
   * handlers are put; under `blocking()` it changes nothing a program can see.
   */
  public static <B, R extends Async> Handler<Async, B, B, R> goingOn(Executor executor) {
    Objects.requireNonNull(executor);
    return handling(Async.class, op -> switch (op) {
      case Async.Await<?> await -> again(executor, await);
    });
  }

  private static <X, B, R extends Async> Case<Async, Void, B, R> again(Executor executor, Async.Await<X> await) {
    return on(await, (s, k) -> Fx.<Ended<X>, Async, R>perform(new Async.Await<>(onto(executor, await.work())))
        .flatMap(ended -> k.apply(ended, s)));
  }

  // -- at the edge: a library's way to wait as a work, and a program as what a library waits for

  /** A stage as a work: started when the work is, its failure the work's (out of the `CompletionException` a stage
   * wraps it in); cancelled, the stage is. */
  public static <X> Work<X> stage(Supplier<? extends CompletionStage<X>> start) {
    return done -> {
      CompletionStage<X> stage = start.get();
      done.whenCancelled(() -> stage.toCompletableFuture().cancel(true));
      stage.whenComplete((value, why) -> {
        if (why == null) done.value(value);
        else done.failure(why instanceof CompletionException wrapped && wrapped.getCause() != null
            ? wrapped.getCause() : why);
      });
    };
  }

  /** A program started, as a future of what it gives. The future cancelled, the program is. */
  public static <A> CompletableFuture<A> future(Comp<A, Async> program) { return future(program, null); }

  public static <A> CompletableFuture<A> future(Comp<A, Async> program, Consumer<? super Op<?, ?>> see) {
    CompletableFuture<A> given = new CompletableFuture<>();
    Runnable cancel = start(program, Done.of(given::complete, given::completeExceptionally), see);
    given.whenComplete((value, why) -> { if (given.isCancelled()) cancel.run(); });
    return given;
  }
}

/**
 * One started work, as who waits for it hears it. It ends once, with the first of three — what the work gave, why
 * it failed, a cancelling — settled by one atomic step, whatever the threads; the others are not heard. And it is
 * how the work is stopped: what the work said (`whenCancelled`) is run once if the waiter is cancelled — at once
 * where it says so only after that — and not at all once it has ended. What a stop throws is not heard: a
 * cancelling goes on to the others. It has one field: what stops the work, or how it ended.
 */
abstract class Heard<X> implements Done<X> {
  private static final Runnable CANCELLED = () -> { }, ENDED = () -> { };
  private static final VarHandle HOW;

  static {
    try {
      HOW = MethodHandles.lookup().findVarHandle(Heard.class, "how", Runnable.class);
    } catch (ReflectiveOperationException impossible) {
      throw new ExceptionInInitializerError(impossible);
    }
  }

  private volatile Runnable how;
  private final Done<?> to;                   // who this is heard for, where there is one: what it has at hand goes on

  Heard(Done<?> to) { this.to = to; }

  @Override public final <T> T carried(Class<T> type) { return to == null ? null : to.carried(type); }

  /** The work has ended, and that was the first. */
  abstract void ended(X value, Throwable why);

  /** It was cancelled, and that was the first. */
  void cancelled() {}

  @Override public final void value(X value) { if (settled(ENDED)) ended(value, null); }

  @Override public final void failure(Throwable why) { if (settled(ENDED)) ended(null, why); }

  /** A work may say more than one thing that stops it — a request and its timer: each is run. */
  @Override public final void whenCancelled(Runnable stop) {
    Objects.requireNonNull(stop);
    for (;;) {
      Runnable was = how;
      if (was == ENDED) return;
      if (was == CANCELLED) {
        quietly(stop);
        return;
      }
      Runnable both = was == null ? stop : () -> {
        quietly(was);
        quietly(stop);
      };
      if (HOW.compareAndSet(this, was, both)) return;
    }
  }

  final void cancel() { if (settled(CANCELLED)) cancelled(); }

  final boolean isCancelled() { return how == CANCELLED; }

  private boolean settled(Runnable as) {
    for (;;) {
      Runnable was = how;
      if (was == CANCELLED || was == ENDED) return false;
      if (!HOW.compareAndSet(this, was, as)) continue;
      if (was != null && as == CANCELLED) quietly(was);
      return true;
    }
  }

  private static void quietly(Runnable stop) {
    try {
      stop.run();
    } catch (RuntimeException notHeard) {
      // a stop that fails stops nothing else from being stopped
    }
  }
}

/** A program that was started: whether it has been cancelled, and what cancels the wait it is in now. */
final class Going {
  volatile boolean cancelled;
  volatile boolean told;                      // the program's own `done` has been called
  final AtomicReference<Heard<?>> waiting = new AtomicReference<>();

  void cancel() {
    cancelled = true;
    Heard<?> wait = waiting.getAndSet(null);
    if (wait != null) wait.cancel();
  }
}

/** One wait of a program that was started: the rest it keeps, what it ended with, and who goes on with it. */
final class Wait<X> extends Heard<X> {
  private final BiFunction<Ended<X>, Void, Comp<Void, Object>> k;
  private final Done<?> done;
  private final Consumer<? super Op<?, ?>> see;
  private final Going going;
  static final int STARTING = 0, ENDED_AS_IT_STARTED = 1, WAITING = 2, ENDED = 3;

  final AtomicInteger at = new AtomicInteger(STARTING);
  Ended<X> with;                            // written before `at` moves, read after
  private final Thread starter = Thread.currentThread();      // a wait is made by the thread that starts its work

  Wait(BiFunction<Ended<X>, Void, Comp<Void, Object>> k, Done<?> done, Consumer<? super Op<?, ?>> see,
               Going going) {
    super(done);
    this.k = k; this.done = done; this.see = see; this.going = going;
  }

  @Override void ended(X value, Throwable why) {
    going.waiting.compareAndSet(this, null);
    goOn(new Ended<>(value, why));
  }

  @Override void cancelled() { goOn(new Ended<>(null, new CancellationException())); }

  /**
   * The wait has ended. Called by the thread that started the work, while it starts it — the work ended as it
   * was started — the rest is left to that thread's run, which goes on with it: no call in a call. Called by any
   * other thread, or later, the rest goes on HERE, on the thread that ended the wait, in a run of its own — also
   * where the starter has not yet left: a program goes on on the thread its work ended on, which is what `onto`
   * and `goingOn` promise, and never by chance on the one that happened to start it.
   */
  private void goOn(Ended<X> how) {
    with = how;
    if (Thread.currentThread() == starter && at.compareAndSet(STARTING, ENDED_AS_IT_STARTED)) return;
    for (;;) {
      int was = at.get();
      if (was != STARTING && was != WAITING) return;
      if (at.compareAndSet(was, ENDED)) break;
    }
    go(k.apply(how, null), done, see, going);
  }

  /**
   * A part of the program run to its next wait or to its end; what it throws is the program's failure. What the
   * program's `done` throws when it is told the end is not: the program has ended, and is told once.
   */
  static void go(Comp<Void, Object> part, Done<?> done, Consumer<? super Op<?, ?>> see, Going going) {
    try {
      run(part, see);
    } catch (RuntimeException | Error thrown) {
      if (going.told) throw thrown;
      going.told = true;
      done.failure(thrown);
    }
  }
}
