// javac: AfterACall.java:20: error: @Direct: this $ would be run before `next()`
package okay.tiny.direct;

import static okay.tiny.Fx.*;
import static okay.tiny.Std.*;
import static okay.tiny.direct.Do.$;

class AfterACall {
  interface Count { State<Integer, Count> state = State.of(Count.class); }

  static int last;

  static int next() { return ++last; }

  @Direct
  static <R extends Count> Comp<Integer, R> x() {
    int first = $(Count.state.get()) + next();          // a call after the $: in the order written
    int both = $(Count.state.get()) + $(Count.state.update(n -> n + 1).map(none -> 1));     // a call inside a $
    // Java runs next() and then the program; the chain would run the program first
    int sum = next() + $(Count.state.get());
    return pure(first + both + sum);
  }
}
