// javac: HasNamedOfAHandlerOfAnotherType.java:28: error: method as in class Has<R,P#2,Z#2,A#2,B> cannot be applied
package okay.tiny;

import static okay.tiny.Fx.*;
import static okay.tiny.Shop.*;

import okay.tiny.Std.Final;
import okay.tiny.Std.State;

/** A handler that changes the type of what it is around cannot be kept: each run is of its own program's type. */
@SuppressWarnings("unchecked")
class HasNamedOfAHandlerOfAnotherType {
  interface Count { State<Integer, Count> state = State.of(Count.class); }

  static <R, P, M extends P, X, A, B> Has<R, M, ? extends Count, X, B> count(Has<R, P, M, A, B> in,
                                                                       Handler<Count, X, A, ? super M> h) {
    return (Has<R, M, ? extends Count, X, B>) Has.put(in, h);
  }

  static final class Orders<V extends Stock & Refusal & Clock & Count> extends Has.Named<V> {
    Orders(Has.Fixed<? extends V> handlers) { super(handlers); }
  }

  static Object made() {
    return Has.<Final<Integer, Object>>top().then(p -> HasNamedTest.Puts.refusal(p, first()))
        .then(p -> HasNamedTest.Puts.clock(p, clockAt(1)))
        .then(p -> HasNamedTest.Puts.stock(p, stock(java.util.Map.of())))
        .then(p -> count(p, Count.state.from(0))).then(p -> Has.as(p, Orders::new));
  }
}
