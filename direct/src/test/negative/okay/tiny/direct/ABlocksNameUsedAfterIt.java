// javac: ABlocksNameUsedAfterIt.java:16: error: @Direct: a block that has a $ declares n, a name used after the block
package okay.tiny.direct;

import static okay.tiny.Fx.*;
import static okay.tiny.Std.*;
import static okay.tiny.direct.Do.$;

class ABlocksNameUsedAfterIt {
  interface Count { State<Integer, Count> state = State.of(Count.class); }

  int n = 100;

  /** What follows the block is run inside it, as the rest of a function: its n would be the block's, not the field. */
  @Direct
  <R extends Count> Comp<Integer, R> x() {
    {
      Integer n = $(Count.state.get());
      $(Count.state.put(n + 1));
    }
    return pure(n);
  }
}
