// javac: HasNamedProgramAsksMore.java:17: error: no suitable method found for run(Comp<Integer,Counter>)
package okay.tiny;

import static okay.tiny.Fx.*;
import static okay.tiny.Shop.*;

/** A program that asks Counter, run by Orders, which does not name it. */
class HasNamedProgramAsksMore {
  static final class Orders<V extends Stock & Refusal & Clock> extends Has.Named<V> {
    Orders(Has.Fixed<? extends V> handlers) { super(handlers); }
  }

  static <R extends Stock & Refusal & Clock> Object made() {
    Orders<?> orders = Has.top().then(p -> HasNamedTest.Puts.refusal(p, first()))
        .then(p -> HasNamedTest.Puts.clock(p, clockAt(1)))
        .then(p -> HasNamedTest.Puts.stock(p, stock(java.util.Map.of()))).then(p -> Has.as(p, Orders::new));
    return orders.run(count(3));
  }
}
