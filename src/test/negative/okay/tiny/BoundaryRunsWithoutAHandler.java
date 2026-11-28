// javac: no suitable method found for run
package okay.tiny;

import static okay.tiny.Shop.*;

import java.util.Map;

/** Run by the boundary itself: the program asks Clock, and no handler of it was put. */
class BoundaryRunsWithoutAHandler {
  static <B, R> Fx.Handler<Stock, B, B, R> stock() { return Shop.stock(Map.of()); }

  Object x() {
    return Boundary.top().handler(Shop::first).handler(BoundaryRunsWithoutAHandler::stock).run(place(null));
  }
}
