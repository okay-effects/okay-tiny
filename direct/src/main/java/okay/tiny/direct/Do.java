package okay.tiny.direct;

import java.util.AbstractList;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletionStage;
import java.util.stream.Stream;
import java.util.function.Function;
import java.util.function.IntFunction;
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

  /**
   * $, told the row of its method: what the plugin's own look at the method, before the rewrite, sees in place of
   * each $ of the method's body — so the types it finds there are of that row, as they will be after the rewrite.
   * Not to be written.
   */
  public static <A, R> A $(Row<R> row, Comp<A, ? super R> program) {
    throw new IllegalStateException("$ was called: its method was compiled without -Xplugin:OkayDirect");
  }

  /**
   * The items of a for-each with a $, as a list it goes through by index: an Iterable copied once, when the loop
   * begins; an array as it is, read at each turn, as Java reads one.
   */
  public static <T> List<T> items(Iterable<T> items) {
    ArrayList<T> all = items instanceof Collection<T> known ? new ArrayList<>(known) : new ArrayList<>();
    if (!(items instanceof Collection)) items.forEach(all::add);
    return all;
  }

  public static <T> List<T> items(T[] items) { return Arrays.asList(items); }
  public static List<Integer> items(int[] items) { return of(items.length, i -> items[i]); }
  public static List<Long> items(long[] items) { return of(items.length, i -> items[i]); }
  public static List<Double> items(double[] items) { return of(items.length, i -> items[i]); }
  public static List<Float> items(float[] items) { return of(items.length, i -> items[i]); }
  public static List<Short> items(short[] items) { return of(items.length, i -> items[i]); }
  public static List<Byte> items(byte[] items) { return of(items.length, i -> items[i]); }
  public static List<Character> items(char[] items) { return of(items.length, i -> items[i]); }
  public static List<Boolean> items(boolean[] items) { return of(items.length, i -> items[i]); }

  private static <T> List<T> of(int size, IntFunction<T> at) {
    return new AbstractList<>() {
      @Override public T get(int index) { return at.apply(index); }
      @Override public int size() { return size; }
    };
  }

  /** Throws it as it is, checked or not: `throw Do.sneaky(t);` in a body that lets every exception through. */
  public static RuntimeException sneaky(Throwable thrown) { return Do.<RuntimeException, RuntimeException>as(thrown); }

  /** Throws it on, as it is: what a rewritten catch does with an exception none of its catches takes. */
  public static <T> T rethrow(Throwable thrown) { return Do.<T, RuntimeException>as(thrown); }

  @SuppressWarnings("unchecked")
  private static <T, E extends Throwable> T as(Throwable thrown) throws E { throw (E) thrown; }

  /** What a try with a $ changed and what follows it uses: a value, and the next — the rewritten try gives it on. */
  public record Kept<A, B>(A value, B more) {}

  /** In a {@link Direct} method: the value of the optional; absent, the part does not go on (Monads.Maybe). */
  public static <A> A $(Optional<A> optional) { throw notRewritten(); }

  /** In a {@link Direct} method: each of the items, the rest gone on with for each (Std.Choice). */
  public static <A> A $(List<A> items) { throw notRewritten(); }

  /** In a {@link Direct} method: each of the items of the stream (Std.Choice). */
  public static <A> A $(Stream<A> items) { throw notRewritten(); }

  /** In a {@link Direct} method: what the stage ends with, waited for (Async). */
  public static <A> A $(CompletionStage<A> stage) { throw notRewritten(); }

  /** What the plugin's own look at a method sees for these: told the row, as a program's $ is. */
  public static <A, R> A $(Row<R> row, Optional<A> optional) { throw notRewritten(); }
  public static <A, R> A $(Row<R> row, List<A> items) { throw notRewritten(); }
  public static <A, R> A $(Row<R> row, Stream<A> items) { throw notRewritten(); }
  public static <A, R> A $(Row<R> row, CompletionStage<A> stage) { throw notRewritten(); }

  /**
   * In a {@link Direct} method that gives a monad of one's own — a class with static pure and bind that says it is
   * one, Monads.Monadic — the value it holds.
   */
  public static <A> A $(okay.tiny.Monads.Monadic<A> monadic) { throw notRewritten(); }

  /**
   * In a {@link Direct} method that gives a {@code Control}: the value the part gives its rest. The method is a
   * chain of {@code Control.bind}, so javac checks the answer types as written.
   */
  public static <A> A $(okay.tiny.Control<A, ?, ?, ?> part) { throw notRewritten(); }

  private static IllegalStateException notRewritten() {
    return new IllegalStateException("$ was called: its method was compiled without -Xplugin:OkayDirect");
  }

  /** The condition as it is: what a constant condition of an if is made, so javac does not take a branch for dead. */
  public static boolean is(boolean condition) { return condition; }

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

  /** The same, said where it is written: the plugin gives each $ its place (Comp.bind's where). */
  public static <A, B, R> Comp<B, R> bindIn(Row<R> row, Comp<A, ? super R> first,
                                           Function<? super A, ? extends Comp<B, ? super R>> next, String where) {
    return Comp.bind(first, next, where);
  }
}
