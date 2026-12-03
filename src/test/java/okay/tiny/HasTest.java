package okay.tiny;

import static okay.tiny.Fx.*;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import okay.tiny.Std.Emit;
import okay.tiny.Std.Final;
import okay.tiny.Std.State;
import org.junit.jupiter.api.Test;

/**
 * Handlers put by Has: javac alone checks that a program's every effect is answered (src/test/negative, the
 * programs that it refuses). The effects know nothing of their handlers, nor the handlers of Has: one function an
 * effect (Puts) puts any handler of it.
 */
class HasTest {
  // ---- the effects
  interface Count { State<Integer, Count> state = State.of(Count.class); }
  interface Log { Emit<String, Log> emit = Emit.of(Log.class); }
  sealed interface Clock {
    record Now() implements Clock, Op<Long, Clock> {}
  }
  sealed interface Mail {
    record Send(String to) implements Mail, Op<Void, Mail> {}
  }

  // ---- one function an effect, apart from it: puts any handler of it, its clauses asking what is around (M)
  @SuppressWarnings("unchecked")
  static final class Puts {
    static <R, P, M extends P, X, A, B> Has<R, M, ? extends Count, X, B> count(Has<R, P, M, A, B> in,
                                                                         Handler<Count, X, A, ? super M> handler) {
      return (Has<R, M, ? extends Count, X, B>) Has.put(in, handler);
    }

    static <R, P, M extends P, X, A, B> Has<R, M, ? extends Log, X, B> log(Has<R, P, M, A, B> in,
                                                                     Handler<Log, X, A, ? super M> handler) {
      return (Has<R, M, ? extends Log, X, B>) Has.put(in, handler);
    }

    static <R, P, M extends P, X, A, B> Has<R, M, ? extends Clock, X, B> clock(Has<R, P, M, A, B> in,
                                                                         Handler<Clock, X, A, ? super M> handler) {
      return (Has<R, M, ? extends Clock, X, B>) Has.put(in, handler);
    }

    static <R, P, M extends P, X, A, B> Has<R, M, ? extends Mail, X, B> mail(Has<R, P, M, A, B> in,
                                                                       Handler<Mail, X, A, ? super M> handler) {
      return (Has<R, M, ? extends Mail, X, B>) Has.put(in, handler);
    }
  }

  // ---- the handlers: plain values, apart from the effects and from Puts
  static <B, R> Handler<Clock, B, B, R> clockAt(long now) {
    return handling(Clock.class, op -> switch (op) { case Clock.Now n -> answer(n, now); });
  }

  /** Its clauses ask the clock: R extends Clock, and R is what is put around it. */
  static <B, R extends Clock> Handler<Mail, B, B, R> mailer(List<String> sent) {
    return handling(Mail.class, op -> switch (op) {
      case Mail.Send s -> on(s, (none, k) -> Fx.<Long, Clock, R>perform(new Clock.Now()).flatMap(t -> {
        sent.add(s.to() + "@" + t);
        return k.apply(null, none);
      }));
    });
  }

  // ---- the programs: rows as intersections, as ever
  static final List<String> ran = new ArrayList<>();

  static <R extends Count & Log> Comp<Integer, R> counted() {
    return defer(() -> {
      ran.add("counted");
      return Count.state.<R>get().flatMap(n -> Log.emit.<R>tell("saw " + n).map(x -> n * 10));
    });
  }

  static <R extends Count & Mail> Comp<Integer, R> mailed() {
    return Fx.<Void, Mail, R>perform(new Mail.Send("bob")).flatMap(x -> Count.state.<R>get());
  }

  @Test
  void eachEffectAnsweredRuns() {
    List<String> log = new ArrayList<>();
    int n = run(Has.<Integer>top().then(p -> Puts.log(p, Log.emit.to(log::add)))
        .then(p -> Puts.count(p, Count.state.local(3))).handle(counted()));
    assertEquals(30, n);
    assertEquals(List.of("saw 3"), log);
    int other = run(Has.<Integer>top().then(p -> Puts.count(p, Count.state.local(4)))
        .then(p -> Puts.log(p, Log.emit.to(log::add))).handle(counted()));
    assertEquals(40, other);
  }

  @Test
  void aHandlerThatGivesATypeOfItsOwn() {
    Final<Integer, Integer> both = run(Has.<Final<Integer, Integer>>top().then(p -> Puts.log(p, Log.emit.to(x -> {})))
        .then(p -> Puts.count(p, Count.state.from(4))).handle(counted()));
    assertEquals(new Final<>(4, 40), both);
  }

  @Test
  void aHandlerThatAsksAnotherEffectOfThoseAround() {
    List<String> sent = new ArrayList<>();
    int n = run(Has.<Integer>top().then(p -> Puts.clock(p, clockAt(99))).then(p -> Puts.mail(p, mailer(sent)))
        .then(p -> Puts.count(p, Count.state.local(5))).handle(mailed()));
    assertEquals(5, n);
    assertEquals(List.of("bob@99"), sent);
  }

  @Test
  void underAnObserver() {
    List<Object> seen = new ArrayList<>();
    run(Has.<Integer>top().then(p -> Puts.log(p, Log.emit.to(x -> {}))).then(p -> Puts.count(p, Count.state.local(1)))
        .handle(counted()), seen::add);
    assertEquals(2, seen.size());                         // get and tell
  }

  /**
   * A null compiles where Java lets any type be null — in place of a Has said of a type — and fails where the
   * handlers are put, before the program. A null handler does not compile: its clauses' row is a capture.
   */
  @Test
  void aNullFailsBeforeTheProgramRuns() {
    ran.clear();
    assertThrows(NullPointerException.class, () -> HasTest.<NullRow>nullPut());
    assertThrows(NullPointerException.class, () -> HasTest.<NullRow>nullStep());
    assertTrue(ran.isEmpty(), "a program ran: " + ran);
  }

  interface NullRow extends Count, Log {}

  static <R extends Count & Log> Integer nullPut() {
    return run(Has.<Integer>top()
        .then(p -> Puts.count((Has<Object, Object, R, Integer, Integer>) null, Count.state.local(3)))
        .handle(counted()));
  }

  static <R extends Count & Log> Integer nullStep() {
    return run(Has.<Integer>top().then(p -> Puts.count(p, Count.state.local(3)))
        .<Has<Object, Object, R, Integer, Integer>>then(p -> null).handle(counted()));
  }

  /** The library's own effects come with their function: Std.choice, Monads.maybe, Async.put. */
  static <R extends Std.Choice & Monads.Maybe & Count> Comp<String, R> picked() {
    return Std.<Integer, R>choose(List.of(1, 2, 3)).flatMap(n -> Monads.<Integer, R>from(
        n == 2 ? java.util.Optional.<Integer>empty() : java.util.Optional.of(n)).flatMap(m ->
        Count.state.<R>get().map(c -> m + ":" + c)));
  }

  @Test
  void theLibrarysEffectsComeWithTheirFunction() {
    java.util.Optional<List<String>> all = run(Has.<java.util.Optional<List<String>>>top()
        .then(p -> Monads.maybe(p, Monads.maybe())).then(p -> Std.choice(p, Std.all()))
        .then(p -> Puts.count(p, Count.state.local(7))).handle(picked()));
    assertEquals(java.util.Optional.empty(), all);                // 2 is empty, and Maybe is outside the choice
    List<java.util.Optional<String>> each = run(Has.<List<java.util.Optional<String>>>top()
        .then(p -> Std.choice(p, Std.all())).then(p -> Monads.maybe(p, Monads.maybe()))
        .then(p -> Puts.count(p, Count.state.local(7))).handle(picked()));
    assertEquals(List.of(java.util.Optional.of("1:7"), java.util.Optional.empty(), java.util.Optional.of("3:7")),
        each);
  }

  /** Around a part, inside a program: Log stays outside (R), Count is answered here; the part is a program of R. */
  static <R extends Log> Comp<Integer, R> countedInside() {
    return Has.<R, Integer>row().then(p -> Puts.count(p, Count.state.local(5))).handle(counted());
  }

  @Test
  void aroundAPartInsideAProgram() {
    List<String> log = new ArrayList<>();
    int n = run(Has.<Integer>top().then(p -> Puts.log(p, Log.emit.to(log::add))).handle(countedInside()));
    assertEquals(50, n);
    assertEquals(List.of("saw 5"), log);
  }
}
