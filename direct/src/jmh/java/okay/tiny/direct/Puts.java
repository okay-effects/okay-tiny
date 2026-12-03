package okay.tiny.direct;

import okay.tiny.Fx.Handler;
import okay.tiny.Has;

/** One function an effect of the benchmarks, apart from it: puts any handler of it among those of a Has. */
@SuppressWarnings("unchecked")
final class Puts {
  private Puts() {}

  static <R, P, M extends P, X, A, B> Has<R, M, ? extends DirectBench.Price, X, B> price(Has<R, P, M, A, B> in,
      Handler<DirectBench.Price, X, A, ? super M> h) {
    return (Has<R, M, ? extends DirectBench.Price, X, B>) Has.put(in, h);
  }

}
