// javac and the check: a handler put changes the type of the part
package check;

import static okay.tiny.Fx.*;

import java.util.List;
import okay.tiny.Fx;
import okay.tiny.Has;
import okay.tiny.Std.Final;
import okay.tiny.Std.State;

/** A handler that makes a Final of the part cannot be kept. */
@SuppressWarnings("unchecked")
class HasKeptChangesType {
  interface Count { State<Integer, Count> state = State.of(Count.class); }
  sealed interface Clock { record Now() implements Clock, Op<Long, Clock> {} }
  sealed interface Mail { record Send(String to) implements Mail, Op<Void, Mail> {} }

  static <R, P, M extends P, X, A, B> Has<R, M, ? extends Count, X, B> count(Has<R, P, M, A, B> in,
                                                                       Handler<Count, X, A, ? super M> h) {
    return (Has<R, M, ? extends Count, X, B>) Has.put(in, h);
  }
  static <R, P, M extends P, X, A, B> Has<R, M, ? extends Mail, X, B> mail(Has<R, P, M, A, B> in, Handler<Mail, X, A, ? super M> h) {
    return (Has<R, M, ? extends Mail, X, B>) Has.put(in, h);
  }
  static <B, R extends Clock> Handler<Mail, B, B, R> mailer() {
    return handling(Mail.class, op -> switch (op) {
      case Mail.Send s -> on(s, (none, k) ->
          Fx.<Long, Clock, R>perform(new Clock.Now()).flatMap(t -> k.apply(null, none)));
    });
  }
  static final class Orders<V extends Count & Clock> extends Has.Named<V> {
    Orders(Has.Fixed<? extends V> handlers) { super(handlers); }
  }
  static <R extends Count & Mail> Comp<Integer, R> sent() {
    return Fx.<Void, Mail, R>perform(new Mail.Send("bob")).flatMap(x -> Count.state.<R>get());
  }

  static Object made() {
    return Has.<Final<Integer, Object>>top().then(p -> count(p, Count.state.from(0))).then(p -> Has.as(p, Orders::new));
  }
}
