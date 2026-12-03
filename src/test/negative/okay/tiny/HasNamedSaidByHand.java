// javac: HasNamedSaidByHand.java:17: error: method as in class Has<P#2,Z#2,A#2,B> cannot be applied to given types;
package okay.tiny;

import static okay.tiny.Fx.*;
import static okay.tiny.Shop.*;

/** V said by hand, R: javac takes it from what is put, and R is not that. */
class HasNamedSaidByHand {
  static final class Orders<V extends Stock & Refusal & Clock> extends Has.Named<V> {
    Orders(Has.Fixed<? extends V> handlers) { super(handlers); }
  }

  static <R extends Stock & Refusal & Clock> Object made() {
    return Has.top().then(p -> HasNamedTest.Puts.refusal(p, first()))
        .then(p -> HasNamedTest.Puts.clock(p, clockAt(1)))
        .then(p -> HasNamedTest.Puts.stock(p, stock(java.util.Map.of())))
        .then(p -> Has.as(p, (Has.Fixed<? extends R> f) -> new Orders<R>(f)));
  }
}
