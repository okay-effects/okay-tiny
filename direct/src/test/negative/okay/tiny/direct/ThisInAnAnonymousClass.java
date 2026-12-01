// javac: ThisInAnAnonymousClass.java:19: error: @Direct: this, super, or a method of Object, in a loop or after a join
package okay.tiny.direct;

import static okay.tiny.Fx.*;
import static okay.tiny.Std.*;
import static okay.tiny.direct.Do.$;

class ThisInAnAnonymousClass {
  interface Count { State<Integer, Count> state = State.of(Count.class); }

  interface Named { Comp<String, Count> name(); }

  /** Moved into a class made here, `this` would be that class's object; an anonymous class has no name to say. */
  Named named = new Named() {
    @Direct
    public Comp<String, Count> name() {
      int i = 0;
      String seen = "";
      while (i < 2) {
        $(Count.state.put(i));
        seen += toString();
        i++;
      }
      return pure(seen);
    }
  };
}
