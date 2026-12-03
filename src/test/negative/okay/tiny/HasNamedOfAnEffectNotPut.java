// javac: HasNamedOfAnEffectNotPut.java:16: error: incompatible types: cannot infer type-variable(s) P,Z,A,S
package okay.tiny;

import static okay.tiny.Fx.*;
import static okay.tiny.Shop.*;

/** Orders names Clock, and no handler of it is put: javac refuses the name. */
class HasNamedOfAnEffectNotPut {
  static final class Orders<V extends Stock & Refusal & Clock> extends Has.Named<V> {
    Orders(Has.Fixed<? extends V> handlers) { super(handlers); }
  }

  static <R extends Stock & Refusal & Clock> Object made() {
    return Has.top().then(p -> HasNamedTest.Puts.refusal(p, first()))
        .then(p -> HasNamedTest.Puts.stock(p, stock(java.util.Map.of())))
        .then(p -> Has.as(p, Orders::new));
  }
}
