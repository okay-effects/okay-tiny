// javac: HasRestRunByItself.java:33: error: method log in class HasRestRunByItself cannot be applied to given types
package okay.tiny;

import static okay.tiny.Fx.*;

import okay.tiny.Std.State;

/**
 * A handler of the row Object says its rest asks nothing, so a clause may run it by itself. Put inside a handler of
 * Count it would ask Count all the same — and fail when run: javac refuses to put it there.
 */
@SuppressWarnings("unchecked")
class HasRestRunByItself {
  interface Count { State<Integer, Count> state = State.of(Count.class); }
  sealed interface Log { record Say(String s) implements Log, Op<Void, Log> {} }

  static <R, P, M extends P, X, A, B> Has<R, M, ? extends Count, X, B> count(Has<R, P, M, A, B> in,
      Handler<Count, X, A, M> h) { return (Has<R, M, ? extends Count, X, B>) Has.put(in, h); }
  static <R, P, M extends P, X, A, B> Has<R, M, ? extends Log, X, B> log(Has<R, P, M, A, B> in,
      Handler<Log, X, A, M> h) { return (Has<R, M, ? extends Log, X, B>) Has.put(in, h); }

  static Handler<Log, Integer, Integer, Object> alone() {
    return handling(Log.class, op -> switch (op) {
      case Log.Say say -> on(say, (s, k) -> pure(run(k.apply(null, s))));
    });
  }

  static <R extends Count & Log> Comp<Integer, R> program() {
    return Fx.<Void, Log, R>perform(new Log.Say("hi")).flatMap(x -> Count.state.<R>get());
  }

  static Integer ran() {
    return run(Has.<Integer>top().then(p -> count(p, Count.state.local(7))).then(p -> log(p, alone()))
        .handle(program()));
  }
}
