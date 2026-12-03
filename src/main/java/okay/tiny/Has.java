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
 * what they answer. It is never written: it is the capture of a wildcard, a type of no name. A handler of one effect
 * says that effect in its own signature, {@code Has<M, ? extends Count, A, B>}, and the capture of that is below
 * {@code M & Count} — what was answered around it, and its effect. A program, whose row is an intersection as ever
 * ({@code <R extends Count & Log>}), is run only where its row is above that: where each of its effects is answered.
 *
 * <pre>{@code
 * static <P, M extends P, A, B> Has<M, ? extends Count, A, B> counter(Has<P, M, A, B> in, int initial) {
 *   return (Has<M, ? extends Count, A, B>) Has.put(in, Count.state.<A, Object>local(initial));
 * }
 * Integer n = Has.<Integer>top().then(p -> Handlers.logged(p, log::add)).then(p -> Handlers.counter(p, 3))
 *     .run(counted());
 * }</pre>
 *
 * <p>Why so: a set of effects as a type variable is exact only where javac infers it, from the handlers alone; a type
 * argument written may say more ({@code DESIGN.md} section 4). A capture cannot be written. What Java does not allow:
 * one {@code put} for any effect — {@code ? extends F} beside what was answered would be {@code F & M}, of two type
 * variables — so each handler says its effect, and a handler of a template ({@code Std}) is a function of a few lines
 * for each effect said of it. A handler whose clauses ask another effect is given that effect's class,
 * {@code Class<? super M>}: javac then needs it among what is put around. A null in place of a {@code Has}, or of that
 * class, compiles, and fails where the handlers are put, before the program is run.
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
   * For the author of a handler of one effect: the handler, put inside those of {@code in}. What it answers is said
   * by its author, beside it: {@code (Has<M, ? extends TheEffect, X, B>) Has.put(in, handler)} — the one cast,
   * unchecked ({@code @SuppressWarnings("unchecked")} on the handler), and the handler's word. Unsaid, it answers
   * nothing more than {@code in} does.
   */
  public static <P, M extends P, X, A, B> Has<M, ?, X, B> put(Has<P, M, A, B> in, Handler<?, X, A, ?> handler) {
    Objects.requireNonNull(in, "the handlers put so far");
    return new Has<>(in.handlers.handler((Handler) Objects.requireNonNull(handler, "a handler")));
  }
}
