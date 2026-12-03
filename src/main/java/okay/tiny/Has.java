package okay.tiny;

import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.function.Consumer;
import java.util.function.Function;
import okay.tiny.Fx.Comp;
import okay.tiny.Fx.Handler;
import okay.tiny.Fx.Op;

/**
 * Handlers put around a program, the outermost first, so that javac alone checks that every effect it asks is
 * answered — with no tool, and with no type argument that could say more than is put. The one way handlers are put.
 *
 * <p>{@code Has<R, P, Z, A, B>}: what stays outside the handlers is {@code R}; inside them a part gives {@code A},
 * and the whole gives {@code B}; {@code Z} is what they answer, with {@code R}. {@code Z} is never written: after a
 * handler is put it is the capture of a wildcard, a type of no name. For each effect, one function apart from it puts
 * any handler of it and
 * says the effect in its own signature: the capture of {@code Has<R, M, ? extends Count, X, B>} is below
 * {@code M & Count} — what was answered around, and the effect. The handler's clauses ask {@code M}, what is around
 * it: a handler generic in its row ({@code <B, R extends Clock>}) is put only where a clock is. A part, whose row is
 * an intersection as ever ({@code <R extends Count & Log>}), is handled only where its row is above {@code Z}.
 *
 * <pre>{@code
 * @SuppressWarnings("unchecked")
 * static <R, P, M extends P, X, A, B> Has<R, M, ? extends Count, X, B> count(Has<R, P, M, A, B> in,
 *                                                                        Handler<Count, X, A, ? super M> h) {
 *   return (Has<R, M, ? extends Count, X, B>) Has.put(in, h);
 * }
 * int n = run(Has.<Integer>top().then(p -> log(p, Log.emit.to(sink))).then(p -> count(p, Count.state.local(3)))
 *     .handle(counted()));                                             // at the top: R is Object, run takes it
 * Comp<Integer, R> part = Has.<R, Integer>row().then(p -> count(p, Count.state.local(3))).handle(inner());
 * }</pre>
 *
 * <p>An application keeps its handlers named — {@code Has.as(p, Shop::new)}, a class of its own whose type parameter
 * is bounded by its effects — and each run makes them anew (Named): see {@code as}.
 *
 * <p>Why so: a set of effects as a type variable is exact only where javac infers it, from the handlers alone; a type
 * argument written may say more ({@code DESIGN.md} section 4). A capture cannot be written. What Java does not allow:
 * one {@code put} for any effect — {@code ? extends F} beside what was answered would be {@code F & M}, of two type
 * variables — so it is a function an effect, of three lines, written by hand or by {@code okay-tiny-sugar}. A null in
 * place of a {@code Has} said of a type compiles, and fails where the handlers are put, before the program is run;
 * a null handler does not compile, its clauses' row being a capture.
 */
@SuppressWarnings({"unchecked", "rawtypes"})
public final class Has<R, P, Z extends P, A, B> {
  private final Fx.Handlers handlers;
  private Has from;                                 // what this was put on, and the step that put it: done again
  private Function by;                              // for each run of what an application keeps (as)
  private boolean waits;                            // put by Async.blocking: left out where no thread is to wait

  private Has(Fx.Handlers handlers) { this.handlers = handlers; }

  /**
   * The same handlers made anew, of whatever type of result: each step done again on what is made anew before it.
   * {@code later}: the step that waits (Async.blocking) left out. Only of what is kept: at the top.
   */
  private Has again(boolean later) {
    if (from == null) return new Has<>(Fx.top());
    Has before = from.again(later);
    if (later && waits) return before;
    Has made = (Has) by.apply(before);
    made.from = from;
    made.by = by;
    made.waits = waits;
    return made;
  }

  /**
   * No handler yet, at the top: nothing stays outside, and the whole gives what the part does, {@code B}. What is
   * answered is said as Object, not as a capture: javac (21 and 26) refuses a step after a handler is put of an
   * effect already among those of a capture's bound, though the type is right.
   */
  public static <B> Has<Object, Object, Object, B, B> top() { return new Has<>(Fx.<B>top()); }

  /**
   * No handler yet, around a part of a program: {@code R} stays outside — the program the part is in asks it of the
   * handlers around that — and what is answered begins with it: R itself, as at the top.
   */
  public static <R, B> Has<R, R, R, B, B> row() { return new Has<>(Fx.<R, B>row()); }

  /** The next step of the chain: {@code then(p -> count(p, Count.state.local(3)))}. */
  public <S> S then(Function<? super Has<R, P, Z, A, B>, S> step) {
    S made = step.apply(this);
    if (made instanceof Has has && has != this) {   // kept: what an application keeps does it again, each run
      has.from = this;
      has.by = step;
    }
    return made;
  }

  /**
   * The part with these handlers around it: a program that asks what stays, R. Only a part whose row is above Z —
   * each of its effects answered here, or by what stays. At the top R is Object, and {@code run} takes it.
   */
  public Comp<B, R> handle(Comp<A, ? super Z> part) {
    return (Comp<B, R>) handlers.handle((Comp) Objects.requireNonNull(part, "the part"));
  }

  /**
   * For the function of an effect: the handler, put inside those of {@code in}. What it answers is said there:
   * {@code (Has<R, M, ? extends TheEffect, X, B>) Has.put(in, handler)}, with the handler of
   * {@code Handler<TheEffect, X, A, ? super M>} — the one cast, unchecked ({@code @SuppressWarnings("unchecked")}).
   * Unsaid, it answers nothing more than {@code in} does.
   */
  public static <R, P, M extends P, X, A, B> Has<R, M, ?, X, B> put(Has<R, P, M, A, B> in,
                                                                    Handler<?, X, A, ?> handler) {
    Objects.requireNonNull(in, "the handlers put so far");
    return new Has<>(in.handlers.handler((Handler) Objects.requireNonNull(handler, "a handler")));
  }

  /** The handler of Async that waits on this thread, put as a step that later and future leave out. */
  static <R, P, M extends P, A, B> Has<R, M, ? extends Async, A, B> waiting(Has<R, P, M, A, B> in,
                                                                           Handler<Async, A, A, M> h) {
    Has<R, M, ? extends Async, A, B> made = (Has<R, M, ? extends Async, A, B>) put(in, h);
    made.waits = true;
    return made;
  }

  /**
   * What an application keeps, named: {@code Has.top().then(..).then(p -> Has.as(p, Shop::new))}, where
   * {@code final class Shop<V extends Stock & Clock> extends Has.Named<V>} — its type parameter bounded by the
   * effects its use cases ask. javac makes V what these handlers answer, and refuses a bound that names an effect none
   * of them answers. At the top (R is Object), and of handlers that keep the type of what they are around (A, A):
   * each run makes them anew, of its program's type.
   */
  public static <P, Z extends P, A, S> S as(Has<Object, P, Z, A, A> handlers, Function<? super Fixed<Z>, S> named) {
    return named.apply(new Fixed<>(Objects.requireNonNull(handlers, "the handlers")));
  }

  /** The handlers of {@code as}, settled: what it gives, and nothing else makes. */
  public static final class Fixed<V> {
    private final Has<?, ?, ?, ?, ?> has;

    private Fixed(Has<?, ?, ?, ?, ?> has) { this.has = has; }
  }

  /**
   * An application's handlers, kept: a class of the application extends this with the effects of its use cases as
   * the bound of V, and is held as {@code Shop<?>}. Each run makes the handlers anew, of its program's type.
   */
  public abstract static class Named<V> {
    private final Has<?, ?, ?, ?, ?> has;

    protected Named(Fixed<? extends V> handlers) { this.has = Objects.requireNonNull(handlers, "the handlers").has; }

    /** Runs a program whose row is above V — of these effects, or of fewer. */
    public <X> X run(Comp<X, ? super V> program) { return run(program, null); }

    /** With an observer, as {@code Fx.run(program, see)}. */
    public <X> X run(Comp<X, ? super V> program, Consumer<? super Op<?, ?>> see) {
      return (X) Fx.run(has.again(false).handlers.handle((Comp) Objects.requireNonNull(program, "the program")), see);
    }

    /**
     * The same program with no thread waiting: started here, gone on with where its works end, its end the
     * future's. The handlers are these but the step of {@code Async.blocking}: what it would wait for on this thread
     * is waited for by none. With no handler of Async, the program never waits, and the future has ended.
     */
    public <X> CompletableFuture<X> future(Comp<X, ? super V> program) { return future(program, null, null); }

    /** Gone on with on {@code executor} after each wait ({@code Async.goingOn}). */
    public <X> CompletableFuture<X> future(Comp<X, ? super V> program, Executor executor) {
      return future(program, Objects.requireNonNull(executor, "the executor"), null);
    }

    /** With an observer too; {@code executor} may be null: then it goes on where its works end. */
    public <X> CompletableFuture<X> future(Comp<X, ? super V> program, Executor executor,
                                           Consumer<? super Op<?, ?>> see) {
      Comp<X, Async> waiting = later(program);
      if (executor != null) waiting = Fx.<Async, X>row().handler(Async.<X, Async>goingOn(executor)).handle(waiting);
      return Async.future(waiting, see);
    }

    /**
     * The program under the handlers with only waiting left to say: a program of Async, for whoever says what
     * waiting is — {@code Async.start(shop.later(program), done)}, {@code Reactive.mono(..)} of okay-tiny-spring.
     */
    public <X> Comp<X, Async> later(Comp<X, ? super V> program) {
      return (Comp<X, Async>) has.again(true).handlers.handle((Comp) Objects.requireNonNull(program, "the program"));
    }
  }
}
