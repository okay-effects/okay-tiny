package okay.tiny.direct;

import okay.tiny.Fx.Handler;
import okay.tiny.Has;

/** One function an effect of the tests, apart from it: puts any handler of it among those of a Has. */
@SuppressWarnings("unchecked")
final class Puts {
  private Puts() {}

  static <R, P, M extends P, X, A, B> Has<R, M, ? extends Programs.Count, X, B> count(Has<R, P, M, A, B> in,
      Handler<Programs.Count, X, A, ? super M> h) {
    return (Has<R, M, ? extends Programs.Count, X, B>) Has.put(in, h);
  }

  static <R, P, M extends P, X, A, B> Has<R, M, ? extends Programs.Steps, X, B> steps(Has<R, P, M, A, B> in,
      Handler<Programs.Steps, X, A, ? super M> h) {
    return (Has<R, M, ? extends Programs.Steps, X, B>) Has.put(in, h);
  }

  static <R, P, M extends P, X, A, B> Has<R, M, ? extends Programs.Log, X, B> log(Has<R, P, M, A, B> in,
      Handler<Programs.Log, X, A, ? super M> h) {
    return (Has<R, M, ? extends Programs.Log, X, B>) Has.put(in, h);
  }

  static <R, P, M extends P, X, A, B> Has<R, M, ? extends Programs.Notes, X, B> notes(Has<R, P, M, A, B> in,
      Handler<Programs.Notes, X, A, ? super M> h) {
    return (Has<R, M, ? extends Programs.Notes, X, B>) Has.put(in, h);
  }

  static <R, P, M extends P, X, A, B> Has<R, M, ? extends Programs.Stock, X, B> stock(Has<R, P, M, A, B> in,
      Handler<Programs.Stock, X, A, ? super M> h) {
    return (Has<R, M, ? extends Programs.Stock, X, B>) Has.put(in, h);
  }

  static <R, P, M extends P, X, A, B> Has<R, M, ? extends Programs.Refusal, X, B> refusal(Has<R, P, M, A, B> in,
      Handler<Programs.Refusal, X, A, ? super M> h) {
    return (Has<R, M, ? extends Programs.Refusal, X, B>) Has.put(in, h);
  }

}
