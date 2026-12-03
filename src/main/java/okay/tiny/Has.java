package okay.tiny;

import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.Function;
import okay.tiny.Fx.Comp;
import okay.tiny.Fx.Handler;
import okay.tiny.Fx.Op;

/**
 * Handlers put around a program, the outermost first, so that javac alone checks that every effect it asks is
 * answered — with no tool, and with no type argument that could say more than is put.
 *
 * <p>{@code Has<P, Z, A, B>}: inside the handlers a part gives {@code A}, and the whole gives {@code B}; {@code Z} is
 * what they answer. It is never written: it is the capture of a wildcard, a type of no name. For each effect, one
 * function apart from it puts any handler of it, and says the effect in its own signature: the capture of
 * {@code Has<M, ? extends Count, X, B>} is below {@code M & Count} — what was answered around, and the effect. The
 * handler's clauses ask {@code M}, what is around it: a handler generic in its row ({@code <B, R extends Clock>}) is
 * put only where a clock is. A program, whose row is an intersection as ever ({@code <R extends Count & Log>}), is
 * run only where its row is above {@code Z}: where each of its effects is answered.
 *
 * <pre>{@code
 * @SuppressWarnings("unchecked")
 * static <P, M extends P, X, A, B> Has<M, ? extends Count, X, B> count(Has<P, M, A, B> in, Handler<Count, X, A, M> h) {
 *   return (Has<M, ? extends Count, X, B>) Has.put(in, h);
 * }
 * int n = Has.<Integer>top().then(p -> log(p, Log.emit.to(sink))).then(p -> count(p, Count.state.local(3)))
 *     .run(counted());
 * }</pre>
 *
 * <p>Why so: a set of effects as a type variable is exact only where javac infers it, from the handlers alone; a type
 * argument written may say more ({@code DESIGN.md} section 4). A capture cannot be written. What Java does not allow:
 * one {@code put} for any effect — {@code ? extends F} beside what was answered would be {@code F & M}, of two type
 * variables — so it is a function a effect, of three lines, written by hand or by {@code okay-tiny-sugar}. A null in
 * place of a {@code Has} said of a type compiles, and fails where the handlers are put, before the program is run;
 * a null handler does not compile, its clauses' row being a capture.
 */
@SuppressWarnings({"unchecked", "rawtypes"})
public final class Has<P, Z extends P, A, B> {
  private final Fx.Handlers handlers;

  private Has(Fx.Handlers handlers) { this.handlers = handlers; }

  /** No handler yet: what is answered is nothing, and the whole gives what the part does, {@code B}. */
  public static <B> Has<Object, ?, B, B> top() { return new Has<>(Fx.<B>top()); }

  /** The next step of the chain: {@code then(p -> Handlers.counter(p, 3))}. */
  public <S> S then(Function<? super Has<P, Z, A, B>, S> step) { return step.apply(this); }

  /** Runs a program whose every effect a handler put here answers: its row is above Z. */
  public B run(Comp<A, ? super Z> program) {
    return (B) Fx.run(handlers.handle((Comp) Objects.requireNonNull(program, "the program")));
  }

  /** The same, under an observer (Fx.run(program, see)). */
  public B run(Comp<A, ? super Z> program, Consumer<? super Op<?, ?>> see) {
    return (B) Fx.run(handlers.handle((Comp) Objects.requireNonNull(program, "the program")), see);
  }

  /**
   * For the function of an effect: the handler, put inside those of {@code in}. What it answers is said there:
   * {@code (Has<M, ? extends TheEffect, X, B>) Has.put(in, handler)}, with the handler of {@code Handler<TheEffect, X,
   * A, M>} — the one cast, unchecked ({@code @SuppressWarnings("unchecked")}). Unsaid, it answers nothing more than
   * {@code in} does.
   */
  public static <P, M extends P, X, A, B> Has<M, ?, X, B> put(Has<P, M, A, B> in, Handler<?, X, A, ?> handler) {
    Objects.requireNonNull(in, "the handlers put so far");
    return new Has<>(in.handlers.handler((Handler) Objects.requireNonNull(handler, "a handler")));
  }
}
