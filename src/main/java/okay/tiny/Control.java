package okay.tiny;

import java.util.function.Function;
import okay.tiny.Fx.Comp;

/**
 * A part of a program that may change the type of the answer of its delimiter: answer-type modification, shift and
 * reset as Danvy and Filinski typed them. An addition, beside the kernel: nothing in {@link Fx} knows of it, and a
 * program that does not use it pays nothing.
 *
 * <p>{@code Control<A, I, O, R>} gives {@code A} to the rest of the part; the rest, up to the delimiter, answers
 * {@code I}; the part as a whole answers {@code O}. A {@link Std.Prompt}'s shift keeps one answer type, {@code I = O};
 * here they may differ, so a shift can turn the answer into a function — printf's holes, {@link #hole}:
 *
 * <pre>{@code
 * Control<String, String, Hole<Integer, String, R>, R> said = Control.<Integer, String, String, R>hole(String::valueOf)
 *     .map(s -> "n = " + s);
 * String text = run(Control.reset(said).flatMap(f -> f.fill(42)));      // "n = 42"
 * }</pre>
 *
 * <p>The rest and the answers are programs of the row {@code R}: a {@code Control} asks effects ({@link #lift}),
 * and {@link #reset} gives a {@code Comp} that the handlers of {@code R} are put around as around any other. The
 * rest {@code k} is a value: a body may go on with it twice, or never. Every application is put off as a step of
 * the machine ({@code Fx.defer}), so neither a long chain nor a long loop grows the stack.
 */
public final class Control<A, I, O, R> {
  private final Function<Function<? super A, ? extends Comp<I, R>>, Comp<O, R>> body;

  private Control(Function<Function<? super A, ? extends Comp<I, R>>, Comp<O, R>> body) { this.body = body; }

  /** The part with the rest {@code k}: its answer, made when the machine reaches it. */
  private Comp<O, R> with(Function<? super A, ? extends Comp<I, R>> k) {
    return Fx.<O, R>defer(() -> body.apply(k));
  }

  /** An answer that is still to be given an {@code X}: what a hole makes of the answer {@code I} of the rest. */
  @FunctionalInterface
  public interface Hole<X, I, R> {
    Comp<I, R> fill(X value);
  }

  /**
   * A hole: the answer becomes a {@link Hole} that, given an {@code X}, goes on with the rest with {@code show} of
   * it. {@code shift(k -> pure(x -> k.apply(show.apply(x))))}.
   */
  public static <X, A, I, R> Control<A, I, Hole<X, I, R>, R> hole(Function<? super X, ? extends A> show) {
    return shift(k -> Fx.pure((Hole<X, I, R>) x -> k.apply(show.apply(x))));
  }

  /** The part, made when the machine reaches it: a loop's turn that asks nothing grows no stack. */
  public static <A, I, O, R> Control<A, I, O, R> defer(java.util.function.Supplier<Control<A, I, O, R>> part) {
    return new Control<>(k -> part.get().with(k));
  }

  /** Gives {@code value}, and changes no answer type. */
  public static <A, I, R> Control<A, I, I, R> pure(A value) {
    return new Control<>(k -> k.apply(value));
  }

  /** A program of the row as a part that changes no answer type: its value given to the rest. */
  public static <A, I, R> Control<A, I, I, R> lift(Comp<A, R> program) {
    return new Control<>(k -> program.flatMap(k));
  }

  /** This, then {@code next} of what it gave: {@code next}'s rest answers {@code J}, and it answers this one's rest. */
  public <B, J> Control<B, J, O, R> flatMap(Function<? super A, Control<B, J, I, R>> next) {
    return new Control<>(k -> with(a -> next.apply(a).with(k)));
  }

  /** {@code part.flatMap(next)} as a static method: the protocol direct style writes a {@code $} with. */
  public static <A, I, O, R, B, J> Control<B, J, O, R> bind(Control<A, I, O, R> part,
                                                            Function<? super A, Control<B, J, I, R>> next) {
    return part.flatMap(next);
  }

  public <B> Control<B, I, O, R> map(Function<? super A, ? extends B> f) {
    return new Control<>(k -> with(a -> k.apply(f.apply(a))));
  }

  /**
   * shift: the rest up to the delimiter, as {@code k} (a function from {@code A} to the answer {@code I} the rest
   * gives), to the body, which is run in the delimiter's place and answers {@code O} — of a type of its own.
   */
  public static <A, I, O, R> Control<A, I, O, R> shift(Function<Function<A, Comp<I, R>>, ? extends Comp<O, R>> body) {
    return new Control<>(k -> body.apply(a -> k.apply(a)));
  }

  /** reset: the delimiter. The part's rest is the identity, so the type it gives is the answer it began with. */
  public static <A, O, R> Comp<O, R> reset(Control<A, A, O, R> part) {
    return part.with(Fx::pure);
  }
}
