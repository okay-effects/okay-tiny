// javac: ALabelledBreak.java:14: error: @Direct: a labelled statement that has a $
package okay.tiny.direct;

import static okay.tiny.Fx.*;
import static okay.tiny.Std.*;
import static okay.tiny.direct.Do.$;

class ALabelledBreak {
  interface Count { State<Integer, Count> state = State.of(Count.class); }

  @Direct
  static <R extends Count> Comp<Integer, R> x(int n) {
    int got = 0;
    outer:
    for (int i = 0; i < n; i++) {
      for (int j = 0; j < n; j++) {
        got += $(Count.state.get());
        if (got > 10) break outer;
      }
    }
    return pure(got);
  }
}
