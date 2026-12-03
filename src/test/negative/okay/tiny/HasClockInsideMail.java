// javac: HasClockInsideMail.java:44: error: method mail in class HasClockInsideMail cannot be applied to given types
package okay.tiny;

import static okay.tiny.Fx.*;

import java.util.ArrayList;
import java.util.List;
import okay.tiny.Std.Emit;
import okay.tiny.Std.State;

/** The clock is put inside the mail handler: its clauses ask it of what is around, where it is not. */
@SuppressWarnings("unchecked")
class HasClockInsideMail {
  interface Count { State<Integer, Count> state = State.of(Count.class); }
  interface Log { Emit<String, Log> emit = Emit.of(Log.class); }
  sealed interface Clock { record Now() implements Clock, Op<Long, Clock> {} }
  sealed interface Mail { record Send(String to) implements Mail, Op<Void, Mail> {} }

  static <P, M extends P, A, B> Has<M, ? extends Count, A, B> counter(Has<P, M, A, B> in, int initial) {
    return (Has<M, ? extends Count, A, B>) Has.put(in, Count.state.<A, Object>local(initial));
  }
  static <P, M extends P, A, B> Has<M, ? extends Log, A, B> logged(Has<P, M, A, B> in) {
    return (Has<M, ? extends Log, A, B>) Has.put(in, Log.emit.<A, Object>to(x -> {}));
  }
  static <P, M extends P, A, B> Has<M, ? extends Clock, A, B> clock(Has<P, M, A, B> in) {
    return (Has<M, ? extends Clock, A, B>) Has.put(in,
        Fx.<Clock, A, Object>handling(Clock.class, op -> switch (op) { case Clock.Now n -> answer(n, 1L); }));
  }
  static <P, M extends P, A, B> Has<M, ? extends Mail, A, B> mail(Has<P, M, A, B> in, Class<? super M> needs) {
    return (Has<M, ? extends Mail, A, B>) Has.put(in, Fx.<Mail, A, Clock>handling(Mail.class, op -> switch (op) {
      case Mail.Send s -> on(s, (none, k) ->
          Fx.<Long, Clock, Clock>perform(new Clock.Now()).flatMap(t -> k.apply(null, none)));
    }));
  }

  static <R extends Count & Log> Comp<Integer, R> counted() {
    return Count.state.<R>get().flatMap(n -> Log.emit.<R>tell("saw " + n).map(x -> n));
  }
  static <R extends Count & Mail> Comp<Integer, R> mailed() {
    return Fx.<Void, Mail, R>perform(new Mail.Send("bob")).flatMap(x -> Count.state.<R>get());
  }

  static <R extends Count & Log> Integer ran() {
    return Has.<Integer>top().then(p -> counter(p, 3)).then(p -> mail(p, Clock.class))
        .then(p -> clock(p)).run(mailed());
  }
}
