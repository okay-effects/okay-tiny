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

  /** A handler of Maybe put among those of a Has ({@code Monads.maybe(p, maybe())}): then javac knows it is
   * answered. */
  @SuppressWarnings("unchecked")
  public static <R, P, M extends P, X, A, B> Has<R, M, ? extends Maybe, X, B> maybe(Has<R, P, M, A, B> in,
      Handler<Maybe, X, A, M> handler) {
    return (Has<R, M, ? extends Maybe, X, B>) Has.put(in, handler);
  }

  /** Maybe's handler: the part's value, present; absent where it was left. */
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

  /** A stream read when it is read: a way of the program is run when the stream gets to it (Choice.stream()). */
  @SuppressWarnings("unchecked")
  public static <T> T stream(Comp<?, ? super Std.Choice> program) {
    return (T) run((Comp<Object, Std.Choice>) program, Std.Choice.stream());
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
  //
  // Java has no type of a type constructor: a parameter cannot be `M` of `M<A>`. A monad is said by a brand, F — a
  // type of no value, one a monad — and a value of it holding A is a Kind<F, A> (Yallop and White, "Lightweight
  // higher-kinded polymorphism"). Each value of a monad of one's own implements Kind<F, A>; a value of a monad of
  // a library, which implements nothing of this, is held by a record that does, made by its brand's `of` and read
  // by its brand's way out (a cast, to the one record of that brand that is a Kind of it).

  /** A value of the monad branded F, holding A: {@code Writer<A> implements Kind<Writer.Of, A>}. */
  public interface Kind<F, A> {}

  /** A monad, by its brand F: its two functions, each of any element, typed as a monad's are. */
  public interface Monad<F> {
    <A> Kind<F, A> pure(A value);

    <A, B> Kind<F, B> bind(Kind<F, A> monadic, Function<? super A, ? extends Kind<F, B>> next);
  }

  /** Optional as a monad: `ForOptional.of(optional)` in, `ForOptional.optional(kind)` out. */
  public static final class ForOptional {
    private ForOptional() {}

    public static <A> Kind<ForOptional, A> of(Optional<A> optional) {
      return new OptionalOf<>(Objects.requireNonNull(optional, "the optional"));
    }

    public static <A> Optional<A> optional(Kind<ForOptional, A> monadic) { return ((OptionalOf<A>) monadic).value(); }
  }

  private record OptionalOf<A>(Optional<A> value) implements Kind<ForOptional, A> {}

  /** A list as a monad — every way, in order: `ForList.of(list)` in, `ForList.list(kind)` out. */
  public static final class ForList {
    private ForList() {}

    public static <A> Kind<ForList, A> of(List<A> list) { return new ListOf<>(List.copyOf(list)); }

    public static <A> List<A> list(Kind<ForList, A> monadic) { return ((ListOf<A>) monadic).value(); }
  }

  private record ListOf<A>(List<A> value) implements Kind<ForList, A> {}

  /** A stream as a monad: `ForStream.of(stream)` in, `ForStream.stream(kind)` out. */
  public static final class ForStream {
    private ForStream() {}

    public static <A> Kind<ForStream, A> of(Stream<A> stream) {
      return new StreamOf<>(Objects.requireNonNull(stream, "the stream"));
    }

    public static <A> Stream<A> stream(Kind<ForStream, A> monadic) { return ((StreamOf<A>) monadic).value(); }
  }

  private record StreamOf<A>(Stream<A> value) implements Kind<ForStream, A> {}

  /**
   * A future as a monad — what follows goes on where it ends: `ForFuture.of(future)` in, `ForFuture.future(kind)`
   * out.
   */
  public static final class ForFuture {
    private ForFuture() {}

    public static <A> Kind<ForFuture, A> of(CompletableFuture<A> future) {
      return new FutureOf<>(Objects.requireNonNull(future, "the future"));
    }

    public static <A> CompletableFuture<A> future(Kind<ForFuture, A> monadic) {
      return ((FutureOf<A>) monadic).value();
    }
  }

  private record FutureOf<A>(CompletableFuture<A> value) implements Kind<ForFuture, A> {}

  /** The JDK's monads, as Monads: so they too may be a base (where the effect of each, by `from`, is not wanted). */
  public static final Monad<ForOptional> OPTIONAL = new Monad<>() {
    @Override public <A> Kind<ForOptional, A> pure(A value) { return ForOptional.of(Optional.ofNullable(value)); }

    @Override public <A, B> Kind<ForOptional, B> bind(Kind<ForOptional, A> monadic,
                                                     Function<? super A, ? extends Kind<ForOptional, B>> next) {
      return ForOptional.of(ForOptional.optional(monadic).flatMap(a -> ForOptional.optional(next.apply(a))));
    }

    @Override public String toString() { return "OPTIONAL"; }
  };

  public static final Monad<ForList> LIST = new Monad<>() {
    @Override public <A> Kind<ForList, A> pure(A value) { return ForList.of(List.of(value)); }

    @Override public <A, B> Kind<ForList, B> bind(Kind<ForList, A> monadic,
                                                 Function<? super A, ? extends Kind<ForList, B>> next) {
      return ForList.of(ForList.list(monadic).stream().flatMap(a -> ForList.list(next.apply(a)).stream()).toList());
    }

    @Override public String toString() { return "LIST"; }
  };

  public static final Monad<ForStream> STREAM = new Monad<>() {
    @Override public <A> Kind<ForStream, A> pure(A value) { return ForStream.of(Stream.of(value)); }

    @Override public <A, B> Kind<ForStream, B> bind(Kind<ForStream, A> monadic,
                                                   Function<? super A, ? extends Kind<ForStream, B>> next) {
      return ForStream.of(ForStream.stream(monadic).flatMap(a -> ForStream.stream(next.apply(a))));
    }

    @Override public String toString() { return "STREAM"; }
  };

  public static final Monad<ForFuture> FUTURE = new Monad<>() {
    @Override public <A> Kind<ForFuture, A> pure(A value) {
      return ForFuture.of(CompletableFuture.completedFuture(value));
    }

    @Override public <A, B> Kind<ForFuture, B> bind(Kind<ForFuture, A> monadic,
                                                   Function<? super A, ? extends Kind<ForFuture, B>> next) {
      return ForFuture.of(ForFuture.future(monadic).thenCompose(a -> ForFuture.future(next.apply(a))));
    }

    @Override public String toString() { return "FUTURE"; }
  };

  /** A value of a monad asked, by reify's handler: the effect of the base. */
  public sealed interface Reflected {
    /** The monad, and a value of it holding X: the answer is an X. */
    record Reflect<F, X>(Monad<F> monad, Kind<F, X> monadic) implements Reflected, Op<X, Reflected> {}
  }

  /** The value of `monadic`, in a program run by reify(monad, ..): an X, as the monad's value holds. */
  public static <F, X, R extends Reflected> Comp<X, R> reflect(Monad<F> monad, Kind<F, X> monadic) {
    return perform(new Reflected.Reflect<>(Objects.requireNonNull(monad, "monad"),
        Objects.requireNonNull(monadic, "the monad's value")));
  }

  /**
   * The program run in the monad: what it gives, the monad's pure; each reflect, the monad's bind, given the rest
   * of the program as a function that runs it. Nothing but the base is left to ask: every other effect is handled
   * inside the program given.
   */
  public static <F, A> Kind<F, A> reify(Monad<F> monad, Comp<A, ? super Reflected> program) {
    Handler<Reflected, A, Kind<F, A>, Object> base = folding(Reflected.class, null, (none, a) -> monad.pure(a),
        op -> switch (op) {
          case Reflected.Reflect<?, ?> asked -> bound(monad, asked);
        });
    return run(Fx.<Kind<F, A>>top().handler(base).handle(program));
  }

  /**
   * A reflect, answered by the monad's bind. It is of this monad — the same object, so of its brand: a reflect of
   * another, run by this reify, is refused here.
   */
  @SuppressWarnings("unchecked")                    // the same monad: the same brand, F
  private static <F, G, X, A> Case<Reflected, Void, Kind<F, A>, Object> bound(Monad<F> monad,
                                                                             Reflected.Reflect<G, X> asked) {
    if (asked.monad() != monad) {
      throw new IllegalStateException("a reflect of " + asked.monad() + " run by reify of another monad");
    }
    Kind<F, X> monadic = (Kind<F, X>) asked.monadic();
    // the rest is run alone, by `run`, each time the monad's bind goes on with it: nothing else is left outside
    return on(asked, (none, k) -> pure(monad.bind(monadic, x -> run(k.apply(x, none)))));
  }

  // ---- for the plugin of direct style: a class of a monad, by its static pure and bind ------------------------------
  //
  // A @Direct method may give a value of a class of one's own (Monadic), or of a library's by an adapter, each with
  // static pure and bind. Java cannot say that class as a type constructor either, so the plugin says the class as
  // the method gives it, C (`Writer<Object>`), and its values are held as a Kind of the brand of that class. What
  // each holds is said by the method rewritten, as javac checks it there; here a value is a C.

  /** The brand of a class of a monad, C: what the plugin makes of a @Direct method's static pure and bind. */
  public static final class ForClass<C> {
    private ForClass() {}
  }

  private record ClassOf<C, A>(C value) implements Kind<ForClass<C>, A> {}

  /**
   * The class of a monad, by its static pure and bind, as a Monad: the plugin's. C is the class with the element
   * the plugin writes, Object ({@code Writer<Object>}): so these two are of Object, and nowhere else.
   */
  public static <C> Monad<ForClass<C>> ofClass(Function<Object, ? extends C> pure,
                                               BiFunction<C, Function<Object, C>, ? extends C> bind) {
    Objects.requireNonNull(pure, "pure");
    Objects.requireNonNull(bind, "bind");
    return new Monad<>() {
      @Override public <A> Kind<ForClass<C>, A> pure(A value) { return new ClassOf<>(pure.apply(value)); }

      @SuppressWarnings("unchecked")                // what the value holds is an A: the method's bind gives it
      @Override public <A, B> Kind<ForClass<C>, B> bind(Kind<ForClass<C>, A> monadic,
                                                       Function<? super A, ? extends Kind<ForClass<C>, B>> next) {
        return new ClassOf<>(bind.apply(((ClassOf<C, A>) monadic).value(),
            a -> ((ClassOf<C, B>) next.apply((A) a)).value()));
      }
    };
  }

  /**
   * A $ of a value of the class, in a @Direct method of it: a reflect. The value is of the class with any element
   * ({@code Writer<Void>} where the brand is of {@code Writer<Object>}) — which Java cannot say, being the type
   * constructor missing: so it is taken as it is, and javac has checked it at the $, against the method as written.
   */
  @SuppressWarnings("unchecked")                    // of the class C, whatever it holds
  public static <C, X, R extends Reflected> Comp<X, R> reflectOf(Monad<ForClass<C>> monad, Object value) {
    return reflect(monad, new ClassOf<C, X>((C) value));
  }

  /** The method's program, reified, as a value of its class: what a @Direct method of a monad gives. */
  @SuppressWarnings("unchecked")                    // the method gives a C of the element it says
  public static <C, T> T reified(Monad<ForClass<C>> monad, Comp<?, ? super Reflected> program) {
    return (T) ((ClassOf<C, ?>) reify(monad, (Comp<Object, ? super Reflected>) program)).value();
  }
}
