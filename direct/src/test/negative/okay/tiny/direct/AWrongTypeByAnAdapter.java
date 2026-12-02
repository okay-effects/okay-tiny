// javac: AWrongTypeByAnAdapter.java:29: error: incompatible types
package okay.tiny.direct;

import static okay.tiny.direct.AWrongTypeByAnAdapter.BoxDo.$;

class AWrongTypeByAnAdapter {
  static final class Box<A> {
    final A value;
    Box(A value) { this.value = value; }
  }

  static final class BoxDo {
    static <A> Box<A> pure(A value) { return new Box<>(value); }

    static <A, B> Box<B> bind(Box<A> first, java.util.function.Function<A, Box<B>> next) {
      return next.apply(first.value);
    }

    static <A> A $(Box<A> box) { throw new IllegalStateException(); }
  }

  @Direct(by = BoxDo.class)
  static Box<Integer> x() {
    int n = 1;
    n++;
    n++;
    n++;
    n++;
    String said = $(new Box<>(n));
    return new Box<>(said.length());
  }
}
