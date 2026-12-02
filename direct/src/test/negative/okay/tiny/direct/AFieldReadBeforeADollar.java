// javac: AFieldReadBeforeADollar.java:17: error: @Direct: this $ would be run before `total`
package okay.tiny.direct;

import static okay.tiny.Fx.*;
import static okay.tiny.Std.*;
import static okay.tiny.direct.Do.$;

class AFieldReadBeforeADollar {
  interface Count { State<Integer, Count> state = State.of(Count.class); }

  int total = 1;

  /** Every $ of a statement is run first: the field would be read after the program has run, not before. */
  @Direct
  <R extends Count> Comp<Integer, R> x() {
    total = 5;
    int r = total + $(Count.state.get());
    return pure(r);
  }
}
