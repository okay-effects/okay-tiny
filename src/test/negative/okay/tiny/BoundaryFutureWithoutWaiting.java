// javac: no suitable method found for future
package okay.tiny;

import static okay.tiny.Shop.*;

/** The program waits, and the boundary has no handler of Async: `.handler(Async.waits)` was not put. */
class BoundaryFutureWithoutWaiting {
  static <B, R> Fx.Handler<Clock, B, B, R> clock() { return clockAt(7); }

  static <R extends Clock & Async> Fx.Comp<Long, R> waits() {
    return Async.await(done -> done.value(1L)).flatMap(one -> Fx.perform(new Clock.Now()));
  }

  Object x() {
    return Boundary.top().handler(BoundaryFutureWithoutWaiting::clock).future(waits());
  }
}
