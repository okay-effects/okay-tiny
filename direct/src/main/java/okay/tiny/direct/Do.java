package okay.tiny.direct;

import java.util.function.Function;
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
}
