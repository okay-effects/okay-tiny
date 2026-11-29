package okay.tiny;

import static okay.tiny.Fx.*;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.function.BiConsumer;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;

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
    /** The state changed by a function of itself: one operation, not a get and a put. */
    public record Update<S, F>(State<S, F> of, Function<S, S> f) implements Asked<S, F>, Op<Void, F> {}

    private final Class<F> effect;

    private State(Class<F> effect) { this.effect = effect; }

    public static <S, F> State<S, F> of(Class<F> effect) { return new State<>(effect); }

    @Override public String toString() { return effect.getSimpleName(); }

    public <R extends F> Comp<S, R> get() { return perform(new Get<>(this)); }

    public <R extends F> Comp<Void, R> put(S state) { return perform(new Put<>(this, state)); }

    public <R extends F> Comp<Void, R> update(Function<S, S> f) { return perform(new Update<>(this, f)); }

    /** Its handler: the part is run from this state, and gives its value with the state it ended in. */
    public <A, R> Handler<F, A, Final<S, A>, R> from(S initial) { return from(initial, Final::new); }

    /** The same, with the state the part's own: it gives what the part gives, and the state is gone with it. */
    public <A, R> Handler<F, A, A, R> local(S initial) { return from(initial, (state, value) -> value); }

    private <A, B, R> Handler<F, A, B, R> from(S initial, BiFunction<S, A, B> ret) {
      return by(this, initial, ret, (Asked<S, F> op) -> switch (op) {
        case Get<S, F> get -> on(get, (s, k) -> k.apply(s, s));
        case Put<S, F> put -> on(put, (s, k) -> k.apply(null, put.state()));
        case Update<S, F> update -> on(update, (s, k) -> k.apply(null, update.f().apply(s)));
      });
    }

    /**
     * A handler that sees every change of the state, and holds no state itself: put nearer the program than the
     * state's own handler, it asks each operation again outside, where that one answers, and gives `seen` the
     * state before the change and after it. An `update` is asked outside as a get and a put.
     */
    public <A, R extends F> Handler<F, A, A, R> seen(BiConsumer<? super S, ? super S> seen) {
      return by(this, null, (none, a) -> a, (Asked<S, F> op) -> switch (op) {
        case Get<S, F> get -> on(get, (none, k) -> this.<R>get().flatMap(state -> k.apply(state, none)));
        case Put<S, F> put -> on(put, (none, k) -> this.<R>get().flatMap(before ->
            this.<A, R>changed(before, put.state(), seen, k.apply(null, none))));
        case Update<S, F> update -> on(update, (none, k) -> this.<R>get().flatMap(before ->
            this.<A, R>changed(before, update.f().apply(before), seen, k.apply(null, none))));
      });
    }

    /** The state is put outside, the change is told, and the rest goes on. */
    private <A, R extends F> Comp<A, R> changed(S before, S after, BiConsumer<? super S, ? super S> seen,
                                                Comp<A, R> rest) {
      return this.<R>put(after).flatMap(put -> {
        seen.accept(before, after);
        return rest;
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

    // Made once: a handler that takes nothing is the same for every part it is put around.
    private final Handler<F, Object, Optional<Object>, Object> option =
        by(this, null, (s, a) -> Optional.of(a), (Raise<E, F> raise) -> leave(Optional.empty()));
    private final Handler<F, Object, Result<E, Object>, Object> result = by(this, null, (s, a) -> new Result.Ok<>(a),
        (Raise<E, F> raise) -> leave(new Result.Failed<>(raise.error())));

    public <A, R> Handler<F, A, Optional<A>, R> option() { return any(option); }

    public <A, R> Handler<F, A, Result<E, A>, R> result() { return any(result); }

    /** The part gives what it gives; failed, what `value` makes of the error. */
    public <A, R> Handler<F, A, A, R> orElse(Function<? super E, ? extends A> value) {
      return by(this, null, (s, a) -> a, (Raise<E, F> raise) -> leave(value.apply(raise.error())));
    }

    /** The part gives what it gives; failed, the exception made of the error is thrown — at the edge, where a
     * framework waits for one. What was to be closed is closed. */
    public <A, R> Handler<F, A, A, R> orThrow(Function<? super E, ? extends RuntimeException> thrown) {
      return by(this, null, (s, a) -> a, (Raise<E, F> raise) -> on(raise, (s, k) -> {
        throw thrown.apply(raise.error());
      }));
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
    public <A, R> Handler<F, A, Told<T, A>, R> told() { return any(told); }

    private final Handler<F, Object, Told<T, Object>, Object> told =
        by(this, (Link<T>) null, (told, a) -> new Told<>(listed(told), a),
            (Tell<T, F> tell) -> on(tell, (told, k) -> k.apply(null, new Link<>(tell.item(), told))));

    /** Each item goes to `sink` as it is told — a log, a list, a metric — and the part gives what it gives. */
    public <A, R> Handler<F, A, A, R> to(Consumer<? super T> sink) {
      return by(this, null, (s, a) -> a, (Tell<T, F> tell) -> on(tell, (s, k) -> {
        sink.accept(tell.item());
        return k.apply(null, s);
      }));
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
    return folding(Choice.class, null, (s, a) -> Collections.singletonList(a), op -> switch (op) {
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

  // ---- the usual shapes of a program: what a loop and an `if` are in a chain. Each is a program, and nothing of
  // its body is run when it is made. The row of a body may be less than the whole's: `? super R`.

  /** The body for each item, in their order. */
  public static <X, R> Comp<Void, R> forEach(Iterable<X> items,
                                             Function<? super X, ? extends Comp<?, ? super R>> body) {
    List<X> all = listOf(items);
    return defer(() -> each(all, 0, body));
  }

  private static <X, R> Comp<Void, R> each(List<X> items, int at,
                                          Function<? super X, ? extends Comp<?, ? super R>> body) {
    return at == items.size() ? pure(null)
        : Std.<Object, R>of(body.apply(items.get(at))).flatMap(done -> each(items, at + 1, body));
  }

  /** What the body gives for each item, in their order. */
  public static <X, Y, R> Comp<List<Y>, R> collect(Iterable<X> items,
                                                   Function<? super X, ? extends Comp<Y, ? super R>> body) {
    List<X> all = listOf(items);
    return defer(() -> gather(all, 0, null, body));
  }

  private static <X, Y, R> Comp<List<Y>, R> gather(List<X> items, int at, Link<Y> given,
                                                  Function<? super X, ? extends Comp<Y, ? super R>> body) {
    return at == items.size() ? pure(listed(given))
        : Std.<Y, R>of(body.apply(items.get(at))).flatMap(y -> gather(items, at + 1, new Link<>(y, given), body));
  }

  /** A state carried through the items: each step gives the next one. */
  public static <X, S, R> Comp<S, R> fold(Iterable<X> items, S initial,
                                          BiFunction<? super S, ? super X, ? extends Comp<S, ? super R>> step) {
    List<X> all = listOf(items);
    return defer(() -> from(all, 0, initial, step));
  }

  private static <X, S, R> Comp<S, R> from(List<X> items, int at, S state,
                                           BiFunction<? super S, ? super X, ? extends Comp<S, ? super R>> step) {
    return at == items.size() ? pure(state)
        : Std.<S, R>of(step.apply(state, items.get(at))).flatMap(next -> from(items, at + 1, next, step));
  }

  /**
   * The items as a list by index, not an iterator: a rest gone on with twice goes on from the same item twice.
   * And a list of its own: what is done to the one given, after the loop is made, is not the loop's.
   */
  private static <X> List<X> listOf(Iterable<X> items) {
    List<X> all = new ArrayList<>();
    items.forEach(all::add);
    return all;
  }

  /** A loop with no list: the step again while the state says so. */
  public static <S, R> Comp<S, R> iterate(S initial, Predicate<? super S> goesOn,
                                          Function<? super S, ? extends Comp<S, ? super R>> step) {
    return defer(() -> turn(initial, goesOn, step));
  }

  private static <S, R> Comp<S, R> turn(S state, Predicate<? super S> goesOn,
                                        Function<? super S, ? extends Comp<S, ? super R>> step) {
    return !goesOn.test(state) ? pure(state)
        : Std.<S, R>of(step.apply(state)).flatMap(next -> turn(next, goesOn, step));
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

  /**
   * A handler made once, for a part of any type and a row of any effects: it holds no value of the part's type,
   * and nothing of a row is in a value.
   */
  @SuppressWarnings("unchecked")
  private static <F, A, B, R> Handler<F, A, B, R> any(Handler<F, ?, ?, ?> handler) {
    return (Handler<F, A, B, R>) handler;
  }

  /** A program of fewer effects is one of more as it is: the row is a phantom. */
  @SuppressWarnings("unchecked")
  private static <A, R> Comp<A, R> of(Comp<? extends A, ? super R> program) { return (Comp<A, R>) program; }

  // ----

  /** The two, one after the other: one of them as it is, where the other is empty. */
  private static <X> List<X> both(List<X> items, List<X> others) {
    if (items.isEmpty()) return others;
    if (others.isEmpty()) return items;
    List<X> more = new ArrayList<>(items.size() + others.size());
    more.addAll(items);
    more.addAll(others);
    return Collections.unmodifiableList(more);
  }
}
