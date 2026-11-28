// javac: ABranchsNameUsedAfterIt.java:16: error: @Direct: a branch that has a $ declares n, a name used after the if
package okay.tiny.direct;

import static okay.tiny.Fx.*;
import static okay.tiny.Std.*;
import static okay.tiny.direct.Do.$;

class ABranchsNameUsedAfterIt {
  interface Count { State<Integer, Count> state = State.of(Count.class); }

  int n = 100;

  /** A branch that may end the method has what follows the if inside it: its n would be the branch's. */
  @Direct
  <R extends Count> Comp<Integer, R> x(boolean early) {
    if (early) {
      Integer n = $(Count.state.get());
      if (n > 5) return pure(-1);
    }
    return pure(n);
  }
}
