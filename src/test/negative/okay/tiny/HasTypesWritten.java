// javac: HasTypesWritten.java:49: error: incompatible types: Has<Object,Object,Object,Integer,Integer> cannot be co
package okay.tiny;

import static okay.tiny.Fx.*;

import java.util.List;
import okay.tiny.Std.Emit;
import okay.tiny.Std.State;

/** What is answered said by type arguments written: the capture has no name, so they cannot say it. */
@SuppressWarnings("unchecked")
class HasTypesWritten {
  interface Count { State<Integer, Count> state = State.of(Count.class); }
  interface Log { Emit<String, Log> emit = Emit.of(Log.class); }
  sealed interface Clock { record Now() implements Clock, Op<Long, Clock> {} }
  sealed interface Mail { record Send(String to) implements Mail, Op<Void, Mail> {} }

  static <R, P, M extends P, X, A, B> Has<R, M, ? extends Count, X, B> count(Has<R, P, M, A, B> in,
                                                                         Handler<Count, X, A, ? super M> h) {
    return (Has<R, M, ? extends Count, X, B>) Has.put(in, h);
  }
  static <R, P, M extends P, X, A, B> Has<R, M, ? extends Mail, X, B> mail(Has<R, P, M, A, B> in,
                                                                       Handler<Mail, X, A, ? super M> h) {
    return (Has<R, M, ? extends Mail, X, B>) Has.put(in, h);
  }
  static <R, P, M extends P, X, A, B> Has<R, M, ? extends Clock, X, B> clock(Has<R, P, M, A, B> in,
                                                                         Handler<Clock, X, A, ? super M> h) {
    return (Has<R, M, ? extends Clock, X, B>) Has.put(in, h);
  }

  static <B, R> Handler<Clock, B, B, R> clockAt(long now) {
    return handling(Clock.class, op -> switch (op) { case Clock.Now n -> answer(n, now); });
  }
  static <B, R extends Clock> Handler<Mail, B, B, R> mailer(List<String> sent) {
    return handling(Mail.class, op -> switch (op) {
      case Mail.Send s -> on(s, (none, k) ->
          Fx.<Long, Clock, R>perform(new Clock.Now()).flatMap(t -> k.apply(null, none)));
    });
  }

  static <R extends Count & Log> Comp<Integer, R> counted() {
    return Count.state.<R>get().flatMap(n -> Log.emit.<R>tell("saw " + n).map(x -> n));
  }
  static <R extends Count & Mail> Comp<Integer, R> mailed() {
    return Fx.<Void, Mail, R>perform(new Mail.Send("bob")).flatMap(x -> Count.state.<R>get());
  }

  static <R extends Count & Log> Integer ran(List<String> sent) {
    return run(Has.<Integer>top().then(p -> HasTypesWritten.<Object, Object, R, Integer, Integer, Integer>count(p,
        Count.state.local(3)))
        .handle(counted()));
  }
}
