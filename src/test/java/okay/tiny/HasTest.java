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
 * programs that it refuses). The effects know nothing of their handlers; the handlers are functions of their own.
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

  // ---- the handlers, apart: each says its effect in its own signature, and its cast is its word (unchecked)
  @SuppressWarnings("unchecked")
  static final class Handlers {
    static <P, M extends P, A, B> Has<M, ? extends Count, A, B> counter(Has<P, M, A, B> in, int initial) {
      return (Has<M, ? extends Count, A, B>) Has.put(in, Count.state.<A, Object>local(initial));
    }

    static <P, M extends P, A, B> Has<M, ? extends Count, A, B> counted(Has<P, M, Final<Integer, A>, B> in,
                                                                        int initial) {
      return (Has<M, ? extends Count, A, B>) Has.put(in, Count.state.<A, Object>from(initial));
    }

    static <P, M extends P, A, B> Has<M, ? extends Log, A, B> logged(Has<P, M, A, B> in, Consumer<String> to) {
      return (Has<M, ? extends Log, A, B>) Has.put(in, Log.emit.<A, Object>to(to));
    }

    static <P, M extends P, A, B> Has<M, ? extends Clock, A, B> clock(Has<P, M, A, B> in, long now) {
      return (Has<M, ? extends Clock, A, B>) Has.put(in,
          Fx.<Clock, A, Object>handling(Clock.class, op -> switch (op) { case Clock.Now n -> answer(n, now); }));
    }

    /** Its clauses ask the clock: `needs` says so, and javac needs the clock among the handlers around it. */
    static <P, M extends P, A, B> Has<M, ? extends Mail, A, B> mail(Has<P, M, A, B> in, Class<? super M> needs,
                                                                    List<String> sent) {
      java.util.Objects.requireNonNull(needs, "what its clauses ask");
      return (Has<M, ? extends Mail, A, B>) Has.put(in, Fx.<Mail, A, Clock>handling(Mail.class, op -> switch (op) {
        case Mail.Send s -> on(s, (none, k) -> Fx.<Long, Clock, Clock>perform(new Clock.Now()).flatMap(t -> {
          sent.add(s.to() + "@" + t);
          return k.apply(null, none);
        }));
      }));
    }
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
    int n = Has.<Integer>top().then(p -> Handlers.logged(p, log::add)).then(p -> Handlers.counter(p, 3))
        .run(counted());
    assertEquals(30, n);
    assertEquals(List.of("saw 3"), log);
    int other = Has.<Integer>top().then(p -> Handlers.counter(p, 4)).then(p -> Handlers.logged(p, log::add))
        .run(counted());
    assertEquals(40, other);
  }

  @Test
  void aHandlerThatGivesATypeOfItsOwn() {
    Final<Integer, Integer> both = Has.<Final<Integer, Integer>>top().then(p -> Handlers.logged(p, x -> {}))
        .then(p -> Handlers.counted(p, 4)).run(counted());
    assertEquals(new Final<>(4, 40), both);
  }

  @Test
  void aHandlerThatAsksAnotherEffectOfThoseAround() {
    List<String> sent = new ArrayList<>();
    int n = Has.<Integer>top().then(p -> Handlers.clock(p, 99)).then(p -> Handlers.mail(p, Clock.class, sent))
        .then(p -> Handlers.counter(p, 5)).run(mailed());
    assertEquals(5, n);
    assertEquals(List.of("bob@99"), sent);
  }

  @Test
  void underAnObserver() {
    List<Object> seen = new ArrayList<>();
    Has.<Integer>top().then(p -> Handlers.logged(p, x -> {})).then(p -> Handlers.counter(p, 1))
        .run(counted(), seen::add);
    assertEquals(2, seen.size());                         // get and tell
  }

  /** A null compiles where Java lets any type be null: it fails where the handlers are put, before the program. */
  @Test
  void aNullFailsBeforeTheProgramRuns() {
    ran.clear();
    assertThrows(NullPointerException.class, () -> HasTest.<NullRow>nullPut());
    assertThrows(NullPointerException.class, () -> HasTest.<NullRow>nullClass());
    assertThrows(NullPointerException.class, () -> HasTest.<NullRow>nullStep());
    assertTrue(ran.isEmpty(), "a program ran: " + ran);
  }

  interface NullRow extends Count, Log {}

  static <R extends Count & Log> Integer nullPut() {
    return Has.<Integer>top().then(p -> Handlers.counter((Has<Object, R, Integer, Integer>) null, 3)).run(counted());
  }

  static <R extends Count & Log> Integer nullClass() {
    return Has.<Integer>top().then(p -> Handlers.mail(p, null, new ArrayList<>())).then(p -> Handlers.counter(p, 3))
        .run(defer(() -> {
          ran.add("mailed");
          return mailed();
        }));
  }

  static <R extends Count & Log> Integer nullStep() {
    return Has.<Integer>top().then(p -> Handlers.counter(p, 3)).<Has<Object, R, Integer, Integer>>then(p -> null)
        .run(counted());
  }
}
