package okay.tiny;

import static okay.tiny.Fx.*;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.stream.Stream;

/**
 * Every monad in a program of effects, two ways.
 *
 * <p>A monad that is an effect of its own — Optional a failure, a list or a stream a choice, a future a wait — is
 * made one by `from`: a program of that effect, which goes into a program of any others, and is handled where its
 * handler is put, anywhere in the stack (`maybe()`, `Std.all()`, `Async.blocking()`).
 *
 * <p>Any monad at all — one written as two functions, `pure` and `bind` — is the base of a program: `reflect(m)`
 * asks its value, and `reify(monad, program)` runs the program in the monad (Filinski, "Representing monads"). The
 * rest of the program after a `reflect` is a value; the monad's own `bind` is given it, as a function that runs it —
 * so a monad that goes on with it twice, as a list does, or later, as a future does, does. The base is outermost:
 * every other effect of the program is handled inside it, so that what follows a reflect can be run alone.
 */
public final class Monads {
  private Monads() {}

  // ---- monads that are effects --------------------------------------------------------------------------------------

  /** An optional value that may be absent: absent, the part does not go on. */
  public sealed interface Maybe {
    record Absent<X>() implements Maybe, Op<X, Maybe> {}
  }

  /** The value; absent, the part does not go on (`maybe()`: Optional.empty()). */
  public static <X, R extends Maybe> Comp<X, R> from(Optional<X> optional) {
    return optional.isPresent() ? pure(optional.get()) : perform(new Maybe.Absent<X>());
  }

  /** Each of the items: a choice (`Std.all()`: what the part gives for each, in their order). */
  public static <X, R extends Std.Choice> Comp<X, R> from(List<X> items) { return Std.choose(items); }

  /** Each of the items of the stream, taken when the program is run: a choice. The stream is read to its end. */
  public static <X, R extends Std.Choice> Comp<X, R> from(Stream<X> items) {
    return defer(() -> Std.<X, R>choose(items.toList()));
  }

  /** What the stage ends with: a wait (`Async.blocking()`, `Async.start`); its failure thrown here. */
  public static <X, R extends Async> Comp<X, R> from(CompletionStage<X> stage) {
    return Async.await(Async.stage(() -> stage));
  }

  /** Maybe's handler: the part's value, present; absent where it was left. */
  /** A handler of Maybe put among those of a Has ({@code Monads.maybe(p, maybe())}): then javac knows it is
   * answered. */
  @SuppressWarnings("unchecked")
  public static <R, P, M extends P, X, A, B> Has<R, M, ? extends Maybe, X, B> maybe(Has<R, P, M, A, B> in,
                                                                                   Handler<Maybe, X, A, ? super M> handler) {
    return (Has<R, M, ? extends Maybe, X, B>) Has.put(in, handler);
  }

  public static <A, R> Handler<Maybe, A, Optional<A>, R> maybe() {
    return folding(Maybe.class, null, (none, a) -> Optional.of(a), op -> leave(Optional.empty()));
  }

  // The program of a JDK monad's effect run into that monad: what a @Direct method of it gives. A program of each
  // gives the value the caller says — its element is the method's to say.

  @SuppressWarnings("unchecked")
  public static <T> T optional(Comp<?, ? super Maybe> program) {
    return (T) run(Fx.<Optional<Object>>top().handler(Monads.<Object, Object>maybe())
        .handle((Comp<Object, Maybe>) program));
  }

  @SuppressWarnings("unchecked")
  public static <T> T list(Comp<?, ? super Std.Choice> program) {
    return (T) run(Fx.<List<Object>>top().handler(Std.<Object, Object>all())
        .handle((Comp<Object, Std.Choice>) program));
  }

  public static <T> T stream(Comp<?, ? super Std.Choice> program) {
    List<Object> all = list(program);
    @SuppressWarnings("unchecked") T made = (T) all.stream();
    return made;
  }

  @SuppressWarnings("unchecked")
  public static <T> T future(Comp<?, ? super Async> program) {
    return (T) Async.future((Comp<Object, Async>) program);
  }

  /**
   * A monad of one's own says it is one, of A, by this — nothing else is asked of it: so a $ of it in a @Direct
   * method is of the type it holds, as javac and an editor see the method as written. Its class has static pure
   * and bind, which the plugin calls.
   */
  public interface Monadic<A> {}

  /**
   * A monad of one's own that is an effect of its own, F — as an Optional is Maybe: what it holds is asked as F,
   * anywhere in a stack, beside any other effect. Its class says how a program of F is made one of it again: a
   * static {@code <A> C<A> handle(Comp<A, F> program)}. So a @Direct method of it is a program of F, and a loop of
   * a million $ takes no stack.
   */
  public interface Effectful<A, F> extends Monadic<A> {
    <R extends F> Comp<A, R> perform();
  }

  /** What it holds, asked as its effect. */
  public static <A, F, R extends F> Comp<A, R> from(Effectful<A, F> monadic) { return monadic.<R>perform(); }

  // ---- any monad, as the base ---------------------------------------------------------------------------------------

  /**
   * A monad as its two functions, M a value of it of any element: what a program asks of it, and what it is run
   * into, are said by the program — reflect and reify are typed where they are used.
   */
  public interface Monad<M> {
    M pure(Object value);

    M bind(M monadic, Function<Object, M> next);

    @SuppressWarnings("unchecked")
    static <M> Monad<M> of(Function<Object, ? extends M> pure, BiFunction<M, Function<Object, M>, ? extends M> bind) {
      Objects.requireNonNull(pure, "pure");
      Objects.requireNonNull(bind, "bind");
      return new Monad<M>() {
        @Override public M pure(Object value) { return pure.apply(value); }
        @Override public M bind(M monadic, Function<Object, M> next) { return bind.apply(monadic, next); }
      };
    }
  }

  /** The JDK's monads, as Monads: so they too may be a base (where the effect of each, by `from`, is not wanted). */
  @SuppressWarnings({"unchecked", "rawtypes"})
  public static final Monad<Optional<?>> OPTIONAL = Monad.of(Optional::ofNullable,
      (m, next) -> ((Optional<Object>) m).flatMap((Function) next));

  @SuppressWarnings({"unchecked", "rawtypes"})
  public static final Monad<List<?>> LIST = Monad.of(List::of,
      (m, next) -> ((List<Object>) m).stream().flatMap(x -> ((List<Object>) next.apply(x)).stream()).toList());

  @SuppressWarnings({"unchecked", "rawtypes"})
  public static final Monad<Stream<?>> STREAM = Monad.of(Stream::of,
      (m, next) -> ((Stream<Object>) m).flatMap((Function) next));

  @SuppressWarnings({"unchecked", "rawtypes"})
  public static final Monad<CompletableFuture<?>> FUTURE = Monad.of(CompletableFuture::completedFuture,
      (m, next) -> ((CompletableFuture<Object>) m).thenCompose((Function) next));

  /** A value of a monad asked, by reify's handler: the effect of the base. */
  public sealed interface Reflected {
    record Reflect<X>(Monad<?> monad, Object monadic) implements Reflected, Op<X, Reflected> {}
  }

  /** The value of `monadic`, in a program run by reify(monad, ..): X is what the monad holds, as the program says. */
  public static <X, R extends Reflected> Comp<X, R> reflect(Monad<?> monad, Object monadic) {
    return perform(new Reflected.Reflect<X>(Objects.requireNonNull(monad, "monad"), monadic));
  }

  /**
   * The program run in the monad: what it gives, the monad's pure; each reflect, the monad's bind, given the rest
   * of the program as a function that runs it. Nothing but the base is left to ask: every other effect is handled
   * inside the program given.
   */
  public static <M, A> M reify(Monad<M> monad, Comp<A, ? super Reflected> program) {
    Handler<Reflected, A, M, Object> base = folding(Reflected.class, null, (none, a) -> monad.pure(a),
        op -> switch (op) {
          case Reflected.Reflect<?> asked -> bound(monad, asked);
        });
    return run(Fx.<M>top().handler(base).handle(program));
  }

  /** reify, of a value of the monad the program's caller says: what a @Direct method of a monad gives. */
  @SuppressWarnings("unchecked")
  public static <T> T reified(Monad<?> monad, Comp<?, ? super Reflected> program) {
    return (T) reify((Monad<Object>) monad, program);
  }

  @SuppressWarnings("unchecked")
  private static <M, X> Case<Reflected, Void, M, Object> bound(Monad<M> monad, Reflected.Reflect<X> asked) {
    if (asked.monad() != monad) {
      throw new IllegalStateException("a reflect of " + asked.monad() + " run by reify of another monad");
    }
    // the rest is run alone, by `run`, each time the monad's bind goes on with it: nothing else is left outside
    return on(asked, (none, k) -> pure(monad.bind((M) asked.monadic(), x -> run(k.apply((X) x, none)))));
  }
}
