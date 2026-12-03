// javac: AControlLoop.java:20: error: incompatible types: inference variable I#1 has incompatible equality constraints
package okay.tiny.direct;

import static okay.tiny.Fx.*;
import static okay.tiny.direct.Do.$;

import java.util.function.Function;
import okay.tiny.Control;

class AControlLoop {
  static <I, R> Control<String, I, Function<Integer, Comp<I, R>>, R> anInt() {
    return Control.shift(k -> pure((Integer n) -> k.apply(String.valueOf(n))));
  }

  /** A loop of holes: each turn would change the answer type, which a turn keeps — javac says so at the $. */
  @Direct
  static <R> Control<String, String, Function<Integer, Comp<String, R>>, R> holes(int n) {
    String all = "";
    for (int i = 0; i < n; i++) {
      all = all + $(anInt());
    }
    return Control.pure(all);
  }
}
