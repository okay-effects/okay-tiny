package okay.tiny.spring;

import java.util.Optional;
import okay.tiny.Async;
import okay.tiny.Async.Done;
import okay.tiny.Async.Work;
import okay.tiny.Fx.Comp;
import reactor.core.Disposable;
import reactor.core.publisher.Mono;

/**
 * Reactor at the edge, both ways: a `Mono` is a work, and a program is a `Mono`. So a use case waits for a
 * `WebClient` or a reactive repository with `await(work(mono))`, and a WebFlux controller returns
 * `mono(program)`. Nothing of Reactor is in the program between them.
 */
public final class Reactive {
  private Reactive() {}

  /**
   * A `Mono` as a work: subscribed when the work is started — each time it is — its value the work's, its error
   * the work's failure. A `Mono` that ends empty gives null. Cancelled, the subscription is disposed.
   */
  public static <X> Work<X> work(Mono<X> mono) {
    Mono<Optional<X>> ended = mono.map(Optional::of).defaultIfEmpty(Optional.empty());
    return done -> {
      Disposable subscribed = ended.subscribe(value -> done.value(value.orElse(null)), done::failure);
      done.whenCancelled(subscribed::dispose);
    };
  }

  /**
   * A program as a `Mono`: started when it is subscribed to — each time it is — on the subscriber's thread, and
   * gone on with where its works end (`Async.goingOn(executor)` says another place). Its value is the `Mono`'s, null an
   * empty one; its failure the error. The subscription cancelled, the program is: what it waits for is stopped and
   * what it had open is closed. Reactor's `Context` is not the program's: what a handler needs of it is read before.
   */
  public static <A> Mono<A> mono(Comp<A, Async> program) {
    return Mono.create(sink -> sink.onCancel(Async.start(program, Done.of(sink::success, sink::error))::run));
  }
}
