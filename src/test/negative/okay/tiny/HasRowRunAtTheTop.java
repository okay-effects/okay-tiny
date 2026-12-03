// javac: HasRowRunAtTheTop.java:25: error: no suitable method found for run(Comp<Integer,R>)
package okay.tiny;

import static okay.tiny.Fx.*;

import okay.tiny.Std.Emit;
import okay.tiny.Std.State;

/** Handlers around a part leave R outside: run takes only a program with nothing left, so this is refused. */
@SuppressWarnings("unchecked")
class HasRowRunAtTheTop {
  interface Count { State<Integer, Count> state = State.of(Count.class); }
  interface Log { Emit<String, Log> emit = Emit.of(Log.class); }

  static <R, P, M extends P, X, A, B> Has<R, M, ? extends Count, X, B> count(Has<R, P, M, A, B> in,
                                                                             Handler<Count, X, A, ? super M> h) {
    return (Has<R, M, ? extends Count, X, B>) Has.put(in, h);
  }

  static <R extends Count & Log> Comp<Integer, R> counted() {
    return Count.state.<R>get().flatMap(n -> Log.emit.<R>tell("saw " + n).map(x -> n));
  }

  static <R extends Log> Integer ran() {
    return run(Has.<R, Integer>row().then(p -> count(p, Count.state.local(3))).handle(counted()));
  }
}
