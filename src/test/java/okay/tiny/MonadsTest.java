package okay.tiny;

import static okay.tiny.Fx.*;
import static okay.tiny.Monads.*;
import static okay.tiny.Std.*;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Stream;
import okay.tiny.Std.Choice;
import okay.tiny.Std.Final;
import org.junit.jupiter.api.Test;

/** Monads in a program of effects: each one an effect of its own, anywhere; any one, as the base. */
class MonadsTest {
  interface Count { State<Integer, Count> state = State.of(Count.class); }

  // ---- monads that are effects

  static <R extends Maybe & Count> Comp<Integer, R> half(Optional<Integer> given) {
    return Monads.<Integer, R>from(given).flatMap(x -> Count.state.<R>update(s -> s + 1).map(none -> x / 2));
  }

  @Test
  void anOptionalIsAFailure() {
    assertEquals(Optional.of(new Final<>(1, 21)),
        run(Fx.<Optional<Final<Integer, Integer>>>top().handler(maybe()).handler(Count.state.from(0))
            .handle(half(Optional.of(42)))));
    assertEquals(Optional.empty(),
        run(Fx.<Optional<Final<Integer, Integer>>>top().handler(maybe()).handler(Count.state.from(0))
            .handle(half(Optional.empty()))));
    // a failure inside a state keeps the state: the order of the handlers is meaning, as for any two effects
    assertEquals(new Final<>(0, Optional.empty()),
        run(Fx.<Final<Integer, Optional<Integer>>>top().handler(Count.state.from(0)).handler(maybe())
            .handle(half(Optional.empty()))));
  }

  static <R extends Choice> Comp<String, R> pairs() {
    return Monads.<Integer, R>from(List.of(1, 2)).flatMap(n ->
        Monads.<String, R>from(Stream.of("a", "b")).map(s -> n + s));
  }

  @Test
  void aListAndAStreamAreChoices() {
    assertEquals(List.of(List.of("1a", "1b"), List.of("2a", "2b")).stream().flatMap(List::stream).toList(),
        run(Fx.<List<String>>top().handler(all()).handle(pairs())));
  }

  @Test
  void aFutureIsAWait() {
    CompletableFuture<Integer> later = new CompletableFuture<>();
    new Thread(() -> later.complete(7)).start();
    Comp<Integer, Async> waited = Monads.<Integer, Async>from(later).map(x -> x * 6);
    assertEquals(42, run(Fx.<Integer>top().handler(Async.blocking()).handle(waited)));
  }

  /** Several monads and an effect in one program, each handled by its own handler. */
  static <R extends Maybe & Choice & Count> Comp<String, R> mixed(Optional<String> name) {
    return Monads.<String, R>from(name).flatMap(n -> Monads.<Integer, R>from(List.of(1, 2)).flatMap(i ->
        Count.state.<R>update(s -> s + i).flatMap(none -> Count.state.<R>get()).map(s -> n + i + ":" + s)));
  }

  @Test
  void monadsAndEffectsInOneProgram() {
    assertEquals(Optional.of(List.of(new Final<>(1, "x1:1"), new Final<>(2, "x2:2"))),
        run(Fx.<Optional<List<Final<Integer, String>>>>top().handler(maybe()).handler(all())
            .handler(Count.state.from(0)).handle(mixed(Optional.of("x")))));
    assertEquals(Optional.empty(),
        run(Fx.<Optional<List<Final<Integer, String>>>>top().handler(maybe()).handler(all())
            .handler(Count.state.from(0)).handle(mixed(Optional.empty()))));
  }

  // ---- any monad, as the base

  static <F, R extends Reflected> Comp<Integer, R> sum(Monad<F> monad, Kind<F, Integer> one, Kind<F, Integer> other) {
    return Monads.<F, Integer, R>reflect(monad, one).flatMap(a ->
        Monads.<F, Integer, R>reflect(monad, other).map(b -> a + b));
  }

  @Test
  void anOptionalAsTheBase() {
    assertEquals(Optional.of(3), ForOptional.optional(reify(OPTIONAL,
        sum(OPTIONAL, ForOptional.of(Optional.of(1)), ForOptional.of(Optional.of(2))))));
    assertEquals(Optional.empty(), ForOptional.optional(reify(OPTIONAL,
        sum(OPTIONAL, ForOptional.of(Optional.of(1)), ForOptional.of(Optional.empty())))));
  }

  @Test
  void aListAsTheBaseGoesOnWithTheRestForEach() {
    assertEquals(List.of(11, 21, 12, 22), ForList.list(reify(LIST,
        sum(LIST, ForList.of(List.of(1, 2)), ForList.of(List.of(10, 20))))));
  }

  /** A stream is read once: what follows a reflect of it is run for each item, with no other stream read again. */
  @Test
  void aStreamAsTheBase() {
    assertEquals(List.of(10, 20), ForStream.stream(reify(STREAM,
        Monads.<ForStream, Integer, Reflected>reflect(STREAM, ForStream.of(Stream.of(1, 2))).map(a -> a * 10)))
        .toList());
  }

  @Test
  void aFutureAsTheBaseGoesOnLater() throws Exception {
    CompletableFuture<Integer> one = new CompletableFuture<>();
    CompletableFuture<Integer> other = new CompletableFuture<>();
    CompletableFuture<Integer> sum = ForFuture.future(reify(FUTURE,
        sum(FUTURE, ForFuture.of(one), ForFuture.of(other))));
    one.complete(40);
    new Thread(() -> other.complete(2)).start();
    assertEquals(42, sum.get());
  }

  /** A monad of one's own: a value and a log — its values are Kinds of its brand, Writer.Of, as they are. */
  record Writer<A>(A value, List<String> log) implements Kind<Writer.Of, A> {
    /** The brand: Writer as a type constructor. */
    static final class Of {
      private Of() {}
    }

    /** The way back: a Kind of this brand is a Writer — the one class that is. */
    static <A> Writer<A> of(Kind<Of, A> monadic) { return (Writer<A>) monadic; }

    static <A> Writer<A> pure(A value) { return new Writer<>(value, List.of()); }

    static <A, B> Writer<B> bind(Writer<A> first, java.util.function.Function<? super A, Writer<B>> next) {
      Writer<B> then = next.apply(first.value());
      List<String> both = new ArrayList<>(first.log());
      both.addAll(then.log());
      return new Writer<>(then.value(), both);
    }

    static Writer<Void> note(String line) { return new Writer<>(null, List.of(line)); }
  }

  /** Its Monad: the two functions, typed as a monad's — no cast but the way back, which javac checks. */
  static final Monad<Writer.Of> WRITER = new Monad<>() {
    @Override public <A> Kind<Writer.Of, A> pure(A value) { return Writer.pure(value); }

    @Override public <A, B> Kind<Writer.Of, B> bind(
        Kind<Writer.Of, A> monadic, java.util.function.Function<? super A, ? extends Kind<Writer.Of, B>> next) {
      return Writer.bind(Writer.of(monadic), a -> Writer.of(next.apply(a)));
    }
  };

  /** A monad of one's own as the base, with an effect handled inside it. */
  static <R extends Reflected & Count> Comp<Integer, R> noted() {
    return Monads.<Writer.Of, Void, R>reflect(WRITER, Writer.note("begin")).flatMap(none -> Count.state.<R>get())
        .flatMap(n -> Monads.<Writer.Of, Void, R>reflect(WRITER, Writer.note("got " + n)).map(none -> n * 2));
  }

  @Test
  void aMonadOfOnesOwnAsTheBase() {
    Writer<Integer> written = Writer.of(reify(WRITER,
        Fx.<Reflected, Integer>row().handler(Count.state.local(21)).handle(noted())));
    assertEquals(new Writer<>(42, List.of("begin", "got 21")), written);
  }

  @Test
  void aReflectOfAnotherMonadIsRefused() {
    IllegalStateException refused = assertThrows(IllegalStateException.class, () -> reify(LIST,
        Monads.<ForOptional, Integer, Reflected>reflect(OPTIONAL, ForOptional.of(Optional.of(1)))));
    assertEquals("a reflect of OPTIONAL run by reify of another monad", refused.getMessage());
  }
}
