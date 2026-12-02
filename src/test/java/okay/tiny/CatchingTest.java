package okay.tiny;

import static okay.tiny.Fx.*;
import static okay.tiny.Std.*;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** catching: an exception of the part, the program of it in the part's place. */
class CatchingTest {
  interface Count { State<Integer, Count> state = State.of(Count.class); }
  sealed interface Db { record Read() implements Db, Op<Integer, Db> {} }
  sealed interface Mail { record Send() implements Mail, Op<Void, Mail> {} }

  static IllegalStateException boom(String why) { return new IllegalStateException(why); }

  static <T> T failing(RuntimeException why) { throw why; }

  @Test
  void anExceptionOfThePartIsGivenAndWhatFollowsGoesOn() {
    Comp<String, Object> part = Fx.<Integer, Object>pure(1).map(x -> { throw boom("one"); });
    Comp<String, Object> whole = catching(part, IllegalStateException.class, e -> pure("caught " + e.getMessage()))
        .map(s -> s + ", then on");
    assertEquals("caught one, then on", run(whole));
  }

  @Test
  void anotherTypeIsNotCaughtAndWhatWasOpenIsClosed() {
    List<String> log = new ArrayList<>();
    IllegalStateException thrown = boom("two");
    Comp<String, Object> part = ensuring(Fx.<String, Object>pure("x").map(x -> { throw thrown; }),
        () -> log.add("closed"));
    Comp<String, Object> whole = catching(part, ArithmeticException.class, e -> pure("not this"));
    assertSame(thrown, assertThrows(IllegalStateException.class, () -> run(whole)));
    assertEquals(List.of("closed"), log);
  }

  @Test
  void whatThePartOpenedIsClosedBeforeTheExceptionIsGiven() {
    List<String> log = new ArrayList<>();
    Comp<String, Object> part = ensuring(ensuring(Fx.<String, Object>pure("x").map(x -> { throw boom("three"); }),
        () -> log.add("inner closed")), () -> log.add("outer closed"));
    Comp<String, Object> whole = ensuring(catching(part, RuntimeException.class, e -> {
      log.add("caught");
      return pure("recovered");
    }), () -> log.add("around closed"));
    assertEquals("recovered", run(whole));
    assertEquals(List.of("inner closed", "outer closed", "caught", "around closed"), log);
  }

  @Test
  void aHandlerInsideThePartIsLeftAndItsStateWithIt() {
    Comp<Integer, Count> part = Count.state.put(5).flatMap(x -> Count.state.<Count>get())
        .map(n -> { if (n == 5) throw boom("four"); return n; });
    Comp<Integer, Object> whole = catching(Fx.<Object, Integer>row().handler(Count.state.local(0)).handle(part),
        IllegalStateException.class, e -> pure(-1));
    assertEquals(-1, run(whole));
  }

  @Test
  void anExceptionAnAnswerThrowsIsThrownWhereItWasAsked() {
    Comp<Integer, Db> asks = catching(perform(new Db.Read()), IllegalStateException.class, e -> pure(0));
    Integer got = run(Fx.<Integer>top().handler(Fx.<Db, Integer, Object>handling(Db.class, op -> switch (op) {
      case Db.Read r -> answer(r, CatchingTest.<Integer>failing(boom("down")));
    })).handle(asks));
    assertEquals(0, got);
  }

  @Test
  void eachWayOfARestGoneOnWithTwiceIsCaughtOnItsOwn() {
    Comp<String, Choice> part = Std.<Integer, Choice>choose(List.of(1, 2))
        .map(n -> { if (n == 2) throw boom("two"); return "ok " + n; });
    Comp<String, Choice> whole = catching(part, IllegalStateException.class, e -> pure("caught " + e.getMessage()));
    assertEquals(List.of("ok 1", "caught two"), run(Fx.<List<String>>top().handler(Std.all()).handle(whole)));
  }

  @Test
  void whatRecoverThrowsGoesOnOutward() {
    Comp<String, Object> inner = catching(Fx.<String, Object>pure("x").map(x -> { throw boom("first"); }),
        IllegalStateException.class, e -> { throw new ArithmeticException("second"); });
    Comp<String, Object> whole = catching(inner, ArithmeticException.class, e -> pure(e.getMessage()));
    assertEquals("second", run(whole));
  }

  @Test
  void whatTheObserverRefusesIsNotCaught() {
    SecurityException refused = new SecurityException("no mail");
    Comp<String, Mail> part = catching(Fx.<Void, Mail, Mail>perform(new Mail.Send()).map(x -> "sent"),
        Throwable.class, e -> pure("caught"));
    Comp<String, Object> whole = Fx.<String>top().handler(Fx.<Mail, String, Object>handling(Mail.class,
        op -> switch (op) { case Mail.Send s -> answer(s, null); })).handle(part);
    assertSame(refused, assertThrows(SecurityException.class, () -> run(whole, op -> { throw refused; })));
  }

  @Test
  void aCatchingInALongLoopTakesNoStack() {
    Comp<Integer, Object> loop = iterate(0, n -> n < 200_000, n -> catching(
        Fx.<Integer, Object>pure(n).map(x -> { if (x % 2 == 0) throw boom("even"); return x + 1; }),
        IllegalStateException.class, e -> pure(n + 1)));
    assertEquals(200_000, run(loop));
  }
}
