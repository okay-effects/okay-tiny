// javac: TwoEffectsTheRowHasNot.java:18: error: @Direct: this $ asks Choice & Log, which the row R of x() has not (R extends Count)
package okay.tiny.direct;

import static okay.tiny.Fx.*;
import static okay.tiny.Std.*;
import static okay.tiny.direct.Do.$;

import java.util.List;

class TwoEffectsTheRowHasNot {
  interface Count { State<Integer, Count> state = State.of(Count.class); }
  interface Log { Emit<String, Log> emit = Emit.of(Log.class); }

  static <R extends Log & Choice> Comp<Integer, R> both() { return choose(List.of(1, 2)); }

  @Direct
  static <R extends Count> Comp<Integer, R> x() {
    Integer now = $(both());
    return pure(now);
  }
}
