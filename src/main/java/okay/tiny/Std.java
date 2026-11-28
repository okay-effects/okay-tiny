package okay.tiny;

import static okay.tiny.Fx.*;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;

/**
 * The usual effects, each with the handlers that are its monads. Nothing here is of the kernel: every one is written
 * with what Fx gives, and is a pattern for an application's own.
 *
 * <p>A state, a failure, something told and something given are templates: an application says effects of its own of
 * them, each a type (see below). A choice and asynchrony have no type argument and are effects as they are.
 */
public final class Std {
  private Std() {}

  // ---- templates: an effect with a type argument, and what is made of it ------------------------------------------
  //
  // A state of S, a failure of E, a stream of T, something given of E: each is a template of effects, and an effect
  // is one of them said for a type of its own —
  //
  //   interface Count { State<Integer, Count> state = State.of(Count.class); }
  //
  // Count is an effect: it is in a row as any other, javac wants its handler, and two states of two types are two
  // types. It is asked and handled through what was made: Count.state.get(), Count.state.put(1),
  // Count.state.from(0). A template's operations are generic records, and each says what it is of (Op.of): the
  // template as it was said for Count, Count.state — the same object in the operation and in the handler made of
  // it. So the machine finds Count's handler for Count's operations, whatever other state is in force.

  // ---- a state: read and written. Its handler is the state monad ---------------------------------------------------

  /** A state of S, as the effect F. */
  public static final class State<S, F> implements Template<F> {
    private sealed interface Asked<S, F> {}
    public record Get<S, F>(State<S, F> of) implements Asked<S, F>, Op<S, F> {}
    public record Put<S, F>(State<S, F> of, S state) implements Asked<S, F>, Op<Void, F> {}

    private final Class<F> effect;

    private State(Class<F> effect) { this.effect = effect; }

    public static <S, F> State<S, F> of(Class<F> effect) { return new State<>(effect); }

    @Override public String toString() { return effect.getSimpleName(); }

    public <R extends F> Comp<S, R> get() { return perform(new Get<>(this)); }

    public <R extends F> Comp<Void, R> put(S state) { return perform(new Put<>(this, state)); }

    public <R extends F> Comp<Void, R> update(Function<S, S> f) {
      return this.<R>get().flatMap(s -> put(f.apply(s)));
    }

    /** Its handler: the part is run from this state, and gives its value with the state it ended in. */
    public <A, R> Handler<F, A, Final<S, A>, R> from(S initial) {
      return by(this, initial, Final::new, (Asked<S, F> op) -> switch (op) {
        case Get<S, F> get -> on(get, (s, k) -> k.apply(s, s));
        case Put<S, F> put -> on(put, (s, k) -> k.apply(null, put.state()));
      });
    }
  }

  /** What a part gives under a state: its value, and the state it ended with. */
  public record Final<S, A>(S state, A value) {}

  // ---- a failure: the part does not go on. Its handlers are the option and the either monads -----------------------

  /** A failure of E, as the effect F. */
  public static final class Fail<E, F> implements Template<F> {
    public record Raise<E, F>(Fail<E, F> of, E error) implements Op<Void, F> {}

    private final Class<F> effect;

    private Fail(Class<F> effect) { this.effect = effect; }

    public static <E, F> Fail<E, F> of(Class<F> effect) { return new Fail<>(effect); }

    @Override public String toString() { return effect.getSimpleName(); }

    /** Of any type: its answer never comes. */
    public <T, R extends F> Comp<T, R> with(E error) {
      return Fx.<Void, F, R>perform(new Raise<>(this, error)).map(never -> null);
    }

    public <A, R> Handler<F, A, Optional<A>, R> option() {
      return by(this, null, (s, a) -> Optional.of(a), (Raise<E, F> raise) -> leave(Optional.empty()));
    }

    public <A, R> Handler<F, A, Result<E, A>, R> result() {
      return by(this, null, (s, a) -> new Result.Ok<>(a),
          (Raise<E, F> raise) -> leave(new Result.Failed<>(raise.error())));
    }
  }

  public sealed interface Result<E, A> {
    record Ok<E, A>(A value) implements Result<E, A> {}
    record Failed<E, A>(E error) implements Result<E, A> {}
  }

  // ---- something told on the way. Its handler is the writer monad --------------------------------------------------

  /** A stream of T, as the effect F. */
  public static final class Emit<T, F> implements Template<F> {
    public record Tell<T, F>(Emit<T, F> of, T item) implements Op<Void, F> {}

    private final Class<F> effect;

    private Emit(Class<F> effect) { this.effect = effect; }

    public static <T, F> Emit<T, F> of(Class<F> effect) { return new Emit<>(effect); }

    @Override public String toString() { return effect.getSimpleName(); }

    public <R extends F> Comp<Void, R> tell(T item) { return perform(new Tell<>(this, item)); }

    /** Its handler: the part's value, with what it told. */
    public <A, R> Handler<F, A, Told<T, A>, R> told() {
      return by(this, (Link<T>) null, (told, a) -> new Told<>(listed(told), a),
          (Tell<T, F> tell) -> on(tell, (told, k) -> k.apply(null, new Link<>(tell.item(), told))));
    }
  }

  /** What a part gives with what it told. */
  public record Told<T, A>(List<T> items, A value) {}

  // ---- something given from outside. Its handler is the reader monad -----------------------------------------------

  /** Something given, an E, as the effect F. */
  public static final class Env<E, F> implements Template<F> {
    public record Ask<E, F>(Env<E, F> of) implements Op<E, F> {}

    private final Class<F> effect;

    private Env(Class<F> effect) { this.effect = effect; }

    public static <E, F> Env<E, F> of(Class<F> effect) { return new Env<>(effect); }

    @Override public String toString() { return effect.getSimpleName(); }

    public <R extends F> Comp<E, R> ask() { return perform(new Ask<>(this)); }

    /** Its handler: every ask is answered with this. */
    public <A, R> Handler<F, A, A, R> given(E value) {
      return by(this, null, (none, a) -> a, (Ask<E, F> ask) -> answer(ask, value));
    }
  }

  // ---- a choice: the rest is gone on with for each. Its handler is the list monad ----------------------------------

  public sealed interface Choice {
    record Of<X>(List<X> options) implements Choice, Op<X, Choice> {}
  }

  public static <X, R extends Choice> Comp<X, R> choose(List<X> options) { return perform(new Choice.Of<>(options)); }

  /** Every way: what the part gives for each option, in their order. */
  public static <A, R> Handler<Choice, A, List<A>, R> all() {
    return folding(Choice.class, null, (s, a) -> plus(List.of(), a), op -> switch (op) {
      case Choice.Of<?> of -> each(of);
    });
  }

  private static <X, S, A, R> Case<Choice, S, List<A>, R> each(Choice.Of<X> of) {
    return on(of, (s, k) -> {
      Comp<List<A>, R> ways = pure(List.of());
      for (X option : of.options()) {
        Comp<List<A>, R> before = ways;
        ways = before.flatMap(found -> k.apply(option, s).map(more -> both(found, more)));
      }
      return ways;
    });
  }

  /**
   * Work that ends later. The effect is plain functions: a work is a function given what to call when it has ended,
   * and the one operation holds it. There is no future, no stage and no thread in the effect; a library's own way to
   * wait — a `CompletionStage`, a client's callback, a timer — becomes a work in a line (`stage`, at the end).
   */
  public sealed interface Async {
    record Await<X>(Work<X> work) implements Async, Op<Ended<X>, Async> {}
  }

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

  /** All are started, then all waited for: what they gave, in their order; or the first failure, in that order. */
  public static <X, R extends Async> Comp<List<X>, R> awaitAll(List<Work<X>> works) { return await(all(works)); }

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
        heard.add(new Heard<>() {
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

  /** What the first of them to end ended with; the others are stopped. */
  public static <X, R extends Async> Comp<X, R> awaitFirst(List<Work<X>> works) { return await(first(works)); }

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
        heard.add(new Heard<>() {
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
    Heard<T> heard = new Heard<>() {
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
   * One started work, as who waits for it hears it. It ends once, with the first of three — what the work gave, why
   * it failed, a cancelling — settled by one atomic step, whatever the threads; the others are not heard. And it is
   * how the work is stopped: what the work said (`whenCancelled`) is run once if the waiter is cancelled — at once
   * where it says so only after that — and not at all once it has ended. What a stop throws is not heard: a
   * cancelling goes on to the others. The one field is the reference itself: what stops the work, or how it ended.
   */
  private abstract static class Heard<X> extends AtomicReference<Runnable> implements Done<X> {
    private static final Runnable CANCELLED = () -> { }, ENDED = () -> { };

    /** The work has ended, and that was the first. */
    abstract void ended(X value, Throwable why);

    /** It was cancelled, and that was the first. */
    void cancelled() {}

    @Override public final void value(X value) { if (settled(ENDED)) ended(value, null); }

    @Override public final void failure(Throwable why) { if (settled(ENDED)) ended(null, why); }

    @Override public final void whenCancelled(Runnable stop) {
      Objects.requireNonNull(stop);
      if (!compareAndSet(null, stop) && get() == CANCELLED) quietly(stop);
    }

    final void cancel() { if (settled(CANCELLED)) cancelled(); }

    final boolean isCancelled() { return get() == CANCELLED; }

    private boolean settled(Runnable as) {
      for (;;) {
        Runnable was = get();
        if (was == CANCELLED || was == ENDED) return false;
        if (!compareAndSet(was, as)) continue;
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

  /** One meaning: the thread that runs the program waits. A handler like any other, anywhere among the others.
   * The thread interrupted, the work is stopped and the wait ends with the interruption. */
  public static <B, R> Handler<Async, B, B, R> blocking() {
    return handling(Async.class, op -> switch (op) {
      case Async.Await<?> await -> waited(await);
    });
  }

  private static <X, B, R> Case<Async, Void, B, R> waited(Async.Await<X> await) {
    AtomicReference<Ended<X>> ended = new AtomicReference<>();
    CountDownLatch called = new CountDownLatch(1);
    Heard<X> heard = new Heard<>() {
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
      done.value(a);
      return null;
    }, op -> switch (op) {
      case Async.Await<?> await -> later(await, done, see, going);
    });
    go(Fx.<Void>top().handler(later).handle(program), done, see);
    return going::cancel;
  }

  /** A program is a work: so programs side by side are works side by side — `awaitAll(List.of(work(p), work(q)))`.
   * Cancelled as a work, the program is cancelled. */
  public static <A> Work<A> work(Comp<A, Async> program) { return done -> done.whenCancelled(start(program, done)); }

  /** A part of the program run to its next wait or to its end; what it throws is the program's failure. */
  private static void go(Comp<Void, Object> part, Done<?> done, Consumer<? super Op<?, ?>> see) {
    try {
      run(part, see);
    } catch (Throwable thrown) {
      done.failure(thrown);
    }
  }

  /** A program that was started: whether it has been cancelled, and what cancels the wait it is in now. */
  private static final class Going {
    private volatile boolean cancelled;
    private final AtomicReference<Heard<?>> waiting = new AtomicReference<>();

    void cancel() {
      cancelled = true;
      Heard<?> wait = waiting.getAndSet(null);
      if (wait != null) wait.cancel();
    }
  }

  private static final int STARTING = 0, ENDED_AS_IT_STARTED = 1, WAITING = 2, ENDED = 3;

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
      if (wait.at.compareAndSet(STARTING, WAITING)) return pure(null);       // this run ends here: the work will call
      return k.apply(wait.with, null);
    });
  }

  /** One wait of a program that was started: the rest it keeps, what it ended with, and who goes on with it. */
  private static final class Wait<X> extends Heard<X> {
    private final BiFunction<Ended<X>, Void, Comp<Void, Object>> k;
    private final Done<?> done;
    private final Consumer<? super Op<?, ?>> see;
    private final Going going;
    private final AtomicInteger at = new AtomicInteger(STARTING);
    private Ended<X> with;                    // written before `at` moves, read after

    private Wait(BiFunction<Ended<X>, Void, Comp<Void, Object>> k, Done<?> done, Consumer<? super Op<?, ?>> see,
                 Going going) {
      this.k = k; this.done = done; this.see = see; this.going = going;
    }

    @Override void ended(X value, Throwable why) {
      going.waiting.compareAndSet(this, null);
      goOn(new Ended<>(value, why));
    }

    @Override void cancelled() { goOn(new Ended<>(null, new CancellationException())); }

    private void goOn(Ended<X> how) {
      with = how;
      if (at.compareAndSet(STARTING, ENDED_AS_IT_STARTED)) return;           // the starter goes on with it
      if (at.compareAndSet(WAITING, ENDED)) go(k.apply(how, null), done, see);
    }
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

  // ---- the usual shapes of a program: what a loop and an `if` are in a chain. Each is a program, and nothing of
  // its body is run when it is made. The row of a body may be less than the whole's: `? super R`.

  /** The body for each item, in their order. */
  public static <X, R> Comp<Void, R> forEach(Iterable<X> items,
                                             Function<? super X, ? extends Comp<?, ? super R>> body) {
    return Std.<X, Void, R>fold(items, null, (none, item) -> Std.<Object, R>of(body.apply(item)).map(done -> null));
  }

  /** What the body gives for each item, in their order. */
  public static <X, Y, R> Comp<List<Y>, R> collect(Iterable<X> items,
                                                   Function<? super X, ? extends Comp<Y, ? super R>> body) {
    return Std.<X, Link<Y>, R>fold(items, null,
        (given, item) -> Std.<Y, R>of(body.apply(item)).map(y -> new Link<>(y, given))).map(Std::listed);
  }

  /** A state carried through the items: each step gives the next one. */
  public static <X, S, R> Comp<S, R> fold(Iterable<X> items, S initial,
                                          BiFunction<? super S, ? super X, ? extends Comp<S, ? super R>> step) {
    List<X> all = new ArrayList<>();                    // a list by index, not an iterator: a rest gone on with
    items.forEach(all::add);                            // twice goes on from the same item twice
    return Fx.<S, R>pure(initial).flatMap(state -> from(all, 0, state, step));
  }

  private static <X, S, R> Comp<S, R> from(List<X> items, int at, S state,
                                           BiFunction<? super S, ? super X, ? extends Comp<S, ? super R>> step) {
    return at == items.size() ? pure(state)
        : Std.<S, R>of(step.apply(state, items.get(at))).flatMap(next -> from(items, at + 1, next, step));
  }

  /** A loop with no list: the step again while the state says so. */
  public static <S, R> Comp<S, R> iterate(S initial, Predicate<? super S> goesOn,
                                          Function<? super S, ? extends Comp<S, ? super R>> step) {
    return Fx.<S, R>pure(initial).flatMap(state -> !goesOn.test(state) ? pure(state)
        : Std.<S, R>of(step.apply(state)).flatMap(next -> iterate(next, goesOn, step)));
  }

  /** The program, where the condition holds; its value is not needed. */
  public static <R> Comp<Void, R> when(boolean condition, Comp<?, ? super R> then) {
    return condition ? Std.<Object, R>of(then).map(done -> null) : pure(null);
  }

  /** One, then the other, and a value of both. */
  public static <A, B, C, R> Comp<C, R> zip(Comp<A, ? super R> one, Comp<B, ? super R> other,
                                            BiFunction<? super A, ? super B, ? extends C> both) {
    return Std.<A, R>of(one).flatMap(a -> Std.<B, R>of(other).map(b -> both.apply(a, b)));
  }

  /**
   * What was given so far, the last first: a value, so each way of a rest gone on with twice has its own — and one
   * more is one object, not a copy of them all.
   */
  private record Link<Y>(Y last, Link<Y> before) {}

  /** In the order they were given. */
  private static <Y> List<Y> listed(Link<Y> last) {
    List<Y> all = new ArrayList<>();
    for (Link<Y> link = last; link != null; link = link.before()) all.add(link.last());
    Collections.reverse(all);
    return Collections.unmodifiableList(all);
  }

  /** A program of fewer effects is one of more as it is: the row is a phantom. */
  @SuppressWarnings("unchecked")
  private static <A, R> Comp<A, R> of(Comp<? extends A, ? super R> program) { return (Comp<A, R>) program; }

  // ----

  private static <X> List<X> plus(List<X> items, X item) {
    List<X> more = new ArrayList<>(items);
    more.add(item);
    return Collections.unmodifiableList(more);
  }

  private static <X> List<X> both(List<X> items, List<X> others) {
    List<X> more = new ArrayList<>(items);
    more.addAll(others);
    return Collections.unmodifiableList(more);
  }
}
