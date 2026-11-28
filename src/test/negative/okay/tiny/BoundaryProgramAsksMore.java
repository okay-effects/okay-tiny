// javac: no suitable method found for run
package okay.tiny;

import static okay.tiny.Shop.*;

import java.util.Map;

/** The program asks Mail, which the row does not name. */
class BoundaryProgramAsksMore {
  static final class Orders<V extends Stock & Clock> extends Boundary.Named<V> {
    Orders(Boundary.Fixed<? extends V> handlers) { super(handlers); }
  }

  static <B, R> Fx.Handler<Stock, B, B, R> stock() { return Shop.stock(Map.of()); }

  static <B, R> Fx.Handler<Clock, B, B, R> clock() { return clockAt(7); }

  Object x() {
    Orders<?> orders =
        Boundary.top().handler(BoundaryProgramAsksMore::clock).handler(BoundaryProgramAsksMore::stock).as(Orders::new);
    return orders.run(twoLetters());
  }
}
