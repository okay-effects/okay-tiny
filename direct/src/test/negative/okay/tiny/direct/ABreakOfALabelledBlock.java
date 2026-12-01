// javac: ABreakOfALabelledBlock.java:15: error: @Direct: a labelled statement that has a $
package okay.tiny.direct;

import static okay.tiny.Fx.*;
import static okay.tiny.Std.*;
import static okay.tiny.direct.Do.$;

class ABreakOfALabelledBlock {
  interface Count { State<Integer, Count> state = State.of(Count.class); }

  /** A label of a loop is rewritten; of a block, not. */
  @Direct
  static <R extends Count> Comp<Integer, R> x() {
    int got = 0;
    found: {
      got = $(Count.state.get());
      if (got > 1) break found;
      got = 0;
    }
    return pure(got);
  }
}
