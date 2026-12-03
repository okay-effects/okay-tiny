// javac: ARunOfSeveralWhoseHandlerAsksOutside.java:29: error: okay-tiny: the clauses of this handler ask check.ARunOfSeveralWhoseHandlerAsksOutside.Clock, which no handler around it answers
package check;

import static okay.tiny.Fx.*;

import okay.tiny.Std.State;

/** The inner handler's clauses ask the clock; the one around it is Count's: none answers Clock. */
class ARunOfSeveralWhoseHandlerAsksOutside {
  interface Count { State<Integer, Count> state = State.of(Count.class); }
  sealed interface Clock {
    record Now() implements Clock, Op<Long, Clock> {}
  }
  sealed interface Mail {
    record Send(String to) implements Mail, Op<Void, Mail> {}
  }

  static <B, R extends Clock> Handler<Mail, B, B, R> mail() {
    return handling(Mail.class, op -> switch (op) {
      case Mail.Send s -> on(s, (none, k) -> perform(new Clock.Now()).flatMap(t -> k.apply(null, none)));
    });
  }

  static <R extends Mail & Count> Comp<Integer, R> sent() {
    return perform(new Mail.Send("a")).flatMap(x -> Count.state.<R>get());
  }

  static Object ran() {
    return run(sent(), Count.state.local(3), mail());
  }
}
