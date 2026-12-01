package okay.tiny.direct;

import java.util.function.Function;
import java.util.function.Supplier;
import okay.tiny.Fx;
import okay.tiny.Fx.Comp;

/** What a {@link Direct} method is written with, and what is said in what it is rewritten into. */
public final class Do {
  private Do() {}

  /**
   * In a {@link Direct} method: the program is run here, and this is its value. It is never called: the plugin
   * takes it out. Called, the method was compiled without the plugin.
   */
  public static <A, R> A $(Comp<A, R> program) {
    throw new IllegalStateException(
        "$ was called: its method was compiled without -Xplugin:OkayDirect, or is not @Direct");
  }

  /** A row, as a type alone: no value is of it. The plugin gives a method's to every bind of that method. */
  public interface Row<R> {}

  /**
   * {@link Comp#bind}, told the row of the method it is written in: so javac takes R from it, and does not infer it
   * of the binds around; and what it refuses of `first` — an effect the row has not — it refuses there, at its $.
   */
  public static <A, B, R> Comp<B, R> bindIn(Row<R> row, Comp<A, ? super R> first,
                                           Function<? super A, ? extends Comp<B, ? super R>> next) {
    return Comp.bind(first, next);
  }

  // ---- a lambda whose body has a loop, a switch or a join with a $: methods of a class made in it give what the
  // lambda gives, a type javac infers only after the plugin. They give it as Comp<?, ?>; each return the lambda
  // wrote is checked, by Typed.of, against the type the lambda gives, which typed takes from where the lambda is.

  /** What a lambda gives, as a type: each program it returns is checked against it. */
  public static final class Typed<T> {
    private Typed() {}

    /** A program the lambda returns, checked to be of the type the lambda gives. */
    public Comp<?, ?> of(T program) { return (Comp<?, ?>) program; }
  }

  /** The body of such a lambda: given the type the lambda gives, the program of its body, as that type. */
  @SuppressWarnings("unchecked")
  public static <T> T typed(Function<Typed<T>, Comp<?, ?>> body) {
    return (T) body.apply(new Typed<>());     // each return of the body was checked to be a T by Typed.of
  }

  /** Comp.bind, of programs whose row is not said: what such a body binds with. */
  @SuppressWarnings("unchecked")
  public static <A> Comp<?, ?> bindAny(Comp<A, ?> first, Function<? super A, ? extends Comp<?, ?>> next) {
    return Comp.bind((Comp<A, Object>) first, (Function<? super A, ? extends Comp<Object, Object>>) next);
  }

  /** Fx.defer, of such a body. */
  @SuppressWarnings("unchecked")
  public static Comp<?, ?> deferAny(Supplier<? extends Comp<?, ?>> body) {
    return Fx.<Object, Object>defer(() -> (Comp<Object, Object>) body.get());
  }
}
