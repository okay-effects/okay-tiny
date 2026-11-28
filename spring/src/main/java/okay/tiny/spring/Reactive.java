package okay.tiny.spring;

import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import okay.tiny.Async;
import okay.tiny.Async.Done;
import okay.tiny.Async.Work;
import okay.tiny.Fx.Comp;
import org.springframework.transaction.reactive.TransactionalOperator;
import reactor.core.Disposable;
import reactor.core.publisher.Mono;
import reactor.util.context.ContextView;

/**
 * Reactor at the edge, both ways: a `Mono` is a work, and a program is a `Mono`. So a use case waits for a
 * `WebClient` or a reactive repository with `await(work(mono))`, and a WebFlux controller returns
 * `mono(program)`. Nothing of Reactor is in the program between them.
 *
 * <p>Reactor's `Context` goes through: what the subscriber of `mono(program)` has in its context, every `Mono` the
 * program waits for has in its own. So what Reactor keeps there is where a reactive application expects it — the
 * transaction of a `TransactionalOperator`, who is signed in (`ReactiveSecurityContextHolder`), a trace. It goes
 * the way a work's end comes back: as what the program's `done` has at hand (`Done.carried`), which every `done`
 * made of it gives on. No thread holds it.
 */
public final class Reactive {
  private Reactive() {}

  /**
   * A `Mono` as a work: subscribed when the work is started — each time it is — its value the work's, its error
   * the work's failure. A `Mono` that ends empty gives null. Cancelled, the subscription is disposed. In a program
   * run by `mono(program)` it is subscribed with that program's context.
   */
  public static <X> Work<X> work(Mono<X> mono) {
    Mono<Optional<X>> ended = mono.map(Optional::of).defaultIfEmpty(Optional.empty());
    return done -> {
      ContextView carried = done.carried(ContextView.class);
      Mono<Optional<X>> here = carried == null ? ended : ended.contextWrite(context -> context.putAll(carried));
      Disposable subscribed = here.subscribe(value -> done.value(value.orElse(null)), done::failure);
      done.whenCancelled(subscribed::dispose);
    };
  }

  /**
   * A program as a `Mono`: started when it is subscribed to — each time it is — on the subscriber's thread, and
   * gone on with where its works end (`Async.goingOn(executor)` says another place). Its value is the `Mono`'s, null
   * an empty one; its failure the error. The subscription cancelled, the program is: what it waits for is stopped
   * and what it had open is closed. The subscriber's context is the context of every `Mono` the program waits for
   * — through `all`, `first` and `onto`, and in a program run as a work (`Async.work(program)`) at each of its
   * waits.
   */
  public static <A> Mono<A> mono(Comp<A, Async> program) {
    return Mono.deferContextual(context -> Mono.create(sink -> {
      AtomicBoolean cancelled = new AtomicBoolean();
      Runnable cancel = Async.start(program, new Done<A>() {
        // a subscription that was cancelled is told nothing more: the program's cancelling is not an error of its
        @Override public void value(A value) { if (!cancelled.get()) sink.success(value); }

        @Override public void failure(Throwable why) { if (!cancelled.get()) sink.error(why); }

        @Override public <T> T carried(Class<T> type) { return type.isInstance(context) ? type.cast(context) : null; }
      });
      sink.onCancel(() -> {
        cancelled.set(true);
        cancel.run();
      });
    }));
  }

  /**
   * A part of a program in a reactive transaction — R2DBC's, which is Reactor's and not the thread's, so
   * `Transactions` is not for it. Committed when the part gives a value, rolled back when it fails. The part is run
   * as a program of its own, with only `Async` left in its row: its other handlers are put inside it.
   */
  public static <A, R extends Async> Comp<A, R> transactional(TransactionalOperator operator, Comp<A, Async> part) {
    return Async.await(work(operator.transactional(mono(part))));
  }
}
