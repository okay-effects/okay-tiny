// javac: incompatible types
package okay.tiny;

import static okay.tiny.Shop.*;

import java.util.Map;

/** The row names Clock, and no handler of it was put: the name does not fit the handlers. */
class BoundaryWithoutAHandler {
  static final class Orders<V extends Stock & Refusal & Clock> extends Boundary.Named<V> {
    Orders(Boundary.Fixed<? extends V> handlers) { super(handlers); }
  }

  static <B, R> Fx.Handler<Stock, B, B, R> stock() { return Shop.stock(Map.of()); }

  Orders<?> x() {
    return Boundary.top().handler(Shop::first).handler(BoundaryWithoutAHandler::stock).as(Orders::new);
  }
}
