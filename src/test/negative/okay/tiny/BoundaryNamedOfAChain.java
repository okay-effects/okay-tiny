// javac: cannot infer type arguments
package okay.tiny;

import static okay.tiny.Shop.*;

/** The row is named of handlers that are settled — what `as` gives — not of a chain still being put. */
class BoundaryNamedOfAChain {
  static final class Orders<V extends Refusal & Clock> extends Boundary.Named<V> {
    Orders(Boundary.Fixed<? extends V> handlers) { super(handlers); }
  }

  Orders<?> x() {
    return new Orders<>(Boundary.top().handler(Shop::first).as(fixed -> fixed));
  }
}
