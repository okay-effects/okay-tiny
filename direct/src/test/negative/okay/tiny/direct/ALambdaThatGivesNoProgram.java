// javac: ALambdaThatGivesNoProgram.java:17: error: incompatible types: bad return type in lambda expression
package okay.tiny.direct;

import static okay.tiny.Fx.*;
import static okay.tiny.Std.*;
import static okay.tiny.direct.Do.$;

import java.util.List;

class ALambdaThatGivesNoProgram {
  interface Count { State<Integer, Count> state = State.of(Count.class); }
  interface Log { Emit<String, Log> emit = Emit.of(Log.class); }

  /** A lambda with a $ is a program, and gives one: here javac wants an int, and refuses it. */
  @Direct
  static <R extends Count> Comp<Integer, R> x(List<Integer> items) {
    int sum = items.stream().mapToInt(item -> item + $(Count.state.get())).sum();
    return pure(sum);
  }
}
