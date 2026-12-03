// javac: ABoundaryHandlerWithTypesWritten.java:22: error: okay-tiny: a handler is put with its type arguments written
package check;

import static okay.tiny.Fx.*;

import okay.tiny.Boundary;
import okay.tiny.Std.Emit;
import okay.tiny.Std.State;

/** Boundary's handler, its set written: Log too, which no handler answers. */
class ABoundaryHandlerWithTypesWritten {
  interface Count { State<Integer, Count> state = State.of(Count.class); }
  interface Log { Emit<String, Log> emit = Emit.of(Log.class); }

  static <B, R> Handler<Count, B, B, R> counter() { return Count.state.local(3); }

  static <R extends Count & Log> Comp<Integer, R> counted() {
    return Count.state.<R>get().flatMap(n -> Log.emit.<R>tell("saw " + n).map(x -> n));
  }

  static <R extends Count & Log> Integer sneaky() {
    return Boundary.top().<R>handler(ABoundaryHandlerWithTypesWritten::counter)
        .run(ABoundaryHandlerWithTypesWritten.<R>counted());
  }
}
