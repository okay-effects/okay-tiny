package okay.tiny;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.Function;
import okay.tiny.Fx.Comp;
import okay.tiny.Fx.Handler;
import okay.tiny.Fx.Op;

/**
 * The handlers of an application, put once: its entry points then run a program in a line,
 * {@code shop.run(Payments.pay(from, to, amount))}, and javac still refuses a handler that was forgotten and a
 * program that asks more.
 *
 * <pre>{@code
 * // the row, named: the one place the application says which effects its use cases may ask
 * final class Shop<V extends Accounts & Clock & Refuse> extends Boundary.Named<V> {
 *   Shop(Boundary.Fixed<? extends V> handlers) { super(handlers); }
 * }
 *
 * // the handlers, the outermost first — each a method of no argument, as a bean's is
 * Shop<?> shop = Boundary.top().handler(handlers::refusing).handler(handlers::clock).handler(handlers::accounts)
 *     .as(Shop::new);
 *
 * Receipt receipt = shop.run(Payments.pay(from, to, amount));
 * }</pre>
 *
 * <p>Written with what `Fx` gives. A chain of `Fx.top()` is made for one type of result, and its row — an
 * intersection of the effects — is a type Java has no name for, so it can be held in no field. Here a handler is
 * given as what makes it for EVERY type of result ({@link Maker}: a method reference to
 * {@code <B, R> Handler<F, B, B, R> accounts()}), and the row gets a name where Java lets an intersection be
 * written: the bound of a class's type variable. So the handlers that fit are those that leave the part's type as
 * it is and ask nothing outside; one that makes an `Optional` of the part, or asks another effect, is put with
 * `Fx.row()` inside the program, as before.
 */
public final class Boundary<W> {
  /**
   * A handler of the effect F for whatever the part gives and whatever stays outside: what a method reference to
   * {@code <B, R> Handler<F, B, B, R> accounts()} is. It is asked for a handler each time a program is run, so a
   * handler with a state begins anew. (It gives a handler of a supertype of F so that javac learns the effect from
   * the method referred to.)
   */
  public interface Maker<F> {
    <B, R> Handler<? super F, B, B, R> handler();
  }

  private final List<Maker<?>> makers;         // the outermost first

  private Boundary(List<Maker<?>> makers) { this.makers = makers; }

  /** No handler yet: {@code Boundary.top().handler(..).handler(..)}, the outermost first, as `Fx.top()` is. */
  public static Boundary<Object> top() { return new Boundary<>(List.of()); }

  /** The next handler, inside those put so far. V is the row with its effect: W and that. */
  public <V extends W> Boundary<V> handler(Maker<? super V> maker) {
    Objects.requireNonNull(maker, "a handler");
    List<Maker<?>> more = new ArrayList<>(makers);
    more.add(maker);
    return new Boundary<>(List.copyOf(more));
  }

  /** Runs a program under these handlers; javac refuses one that asks more than they answer. */
  public <A> A run(Comp<A, ? super W> program) { return run(program, null); }

  /** With an observer, as `Fx.run(program, see)`. */
  public <A> A run(Comp<A, ? super W> program, Consumer<? super Op<?, ?>> see) {
    @SuppressWarnings("unchecked")   // the row is a phantom, and every effect of W has its handler below
    Comp<A, Object> whole = (Comp<A, Object>) program;
    for (int i = makers.size() - 1; i >= 0; i--) whole = around(makers.get(i), whole);
    return Fx.run(whole, see);
  }

  private static <F, A> Comp<A, Object> around(Maker<F> maker, Comp<A, Object> part) {
    return Fx.<Object, A>row().handler(maker.<A, Object>handler()).handle(part);
  }

  /**
   * The handlers given to what names their row: {@code .as(Shop::new)}. It is a step of its own so that which
   * effects are handled is settled before the row is named: javac then checks the name against them, and refuses a
   * row that names an effect no handler was put for.
   */
  public <S> S as(Function<? super Fixed<W>, S> named) { return named.apply(new Fixed<>(this)); }

  /** The handlers of a boundary, settled: what `as` gives, and nothing else makes. */
  public static final class Fixed<W> {
    private final Boundary<W> boundary;

    private Fixed(Boundary<W> boundary) { this.boundary = boundary; }
  }

  /**
   * The row of an application, named: a class of the application extends this with the row as the bound of its
   * type variable, and is held as {@code Shop<?>}.
   */
  public abstract static class Named<V> {
    private final Boundary<? extends V> boundary;

    protected Named(Fixed<? extends V> handlers) { this.boundary = handlers.boundary; }

    /** Runs a program of this row — or of fewer effects — under the handlers. */
    public <A> A run(Comp<A, V> program) { return boundary.run(program); }

    public <A> A run(Comp<A, V> program, Consumer<? super Op<?, ?>> see) { return boundary.run(program, see); }
  }
}
