// javac: AControlOfBranchesUnalike.java:24: error: incompatible types: inference variable I has incompatible equality constraints
package okay.tiny.direct;

import static okay.tiny.Fx.*;
import static okay.tiny.direct.Do.$;

import java.util.function.Function;
import okay.tiny.Control;

class AControlOfBranchesUnalike {
  static <I, R> Control<String, I, Function<Integer, Comp<I, R>>, R> anInt() {
    return Control.shift(k -> pure((Integer n) -> k.apply(String.valueOf(n))));
  }

  /** One branch has a hole and the other none: the answer types of the two ways are not one. */
  @Direct
  static <R> Control<String, String, Function<Integer, Comp<String, R>>, R> either(boolean words) {
    String said;
    if (words) {
      said = "n = " + $(anInt());
    } else {
      said = "none";
    }
    return Control.pure(said);
  }
}
