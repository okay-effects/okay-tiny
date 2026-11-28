package okay.tiny.spring;

import static okay.tiny.Fx.handling;
import static okay.tiny.Fx.on;

import java.util.Optional;
import okay.tiny.Async;
import okay.tiny.Async.Done;
import okay.tiny.Async.Ended;
import okay.tiny.Async.Work;
import okay.tiny.Fx;
import okay.tiny.Fx.Case;
import okay.tiny.Fx.Comp;
import okay.tiny.Fx.Handler;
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
 * transaction of a `TransactionalOperator`, who is signed in (`ReactiveSecurityContextHolder`), a trace.
 */
public final class Reactive {
  private Reactive() {}

  /** The context of the program whose work is being started on this thread, while it is being started. */
  private static final ThreadLocal<ContextView> CARRIED = new ThreadLocal<>();

  /**
   * A `Mono` as a work: subscribed when the work is started — each time it is — its value the work's, its error
   * the work's failure. A `Mono` that ends empty gives null. Cancelled, the subscription is disposed. In a program
   * run by `mono(program)` it is subscribed with that program's context.
   */
  public static <X> Work<X> work(Mono<X> mono) {
    Mono<Optional<X>> ended = mono.map(Optional::of).defaultIfEmpty(Optional.empty());
    return done -> {
      ContextView carried = CARRIED.get();
      Mono<Optional<X>> here = carried == null ? ended : ended.contextWrite(context -> context.putAll(carried));
      Disposable subscribed = here.subscribe(value -> done.value(value.orElse(null)), done::failure);
      done.whenCancelled(subscribed::dispose);
    };
  }

  /**
   * A program as a `Mono`: started when it is subscribed to — each time it is — on the subscriber's thread, and
   * gone on with where its works end (`Async.goingOn(executor)` says another place). Its value is the `Mono`'s, null
   * an empty one; its failure the error. The subscription cancelled, the program is: what it waits for is stopped and
   * what it had open is closed. The subscriber's context is the context of every `Mono` the program waits for.
   */
  public static <A> Mono<A> mono(Comp<A, Async> program) {
    return Mono.deferContextual(context -> {
      Comp<A, Async> carried = context.isEmpty() ? program
          : Fx.<Async, A>row().handler(Reactive.<A, Async>carrying(context)).handle(program);
      return Mono.create(sink -> sink.onCancel(Async.start(carried, Done.of(sink::success, sink::error))::run));
    });
  }

  /**
   * A part of a program in a reactive transaction — R2DBC's, which is Reactor's and not the thread's, so
   * `Transactions` is not for it. Committed when the part gives a value, rolled back when it fails. The part is run
   * as a program of its own, with only `Async` left in its row: its other handlers are put inside it.
   */
  public static <A, R extends Async> Comp<A, R> transactional(TransactionalOperator operator, Comp<A, Async> part) {
    return Async.await(work(operator.transactional(mono(part))));
  }

  /** Every work of the part is started with `context` at hand: a handler that asks each again, outside. */
  private static <B, R extends Async> Handler<Async, B, B, R> carrying(ContextView context) {
    return handling(Async.class, op -> switch (op) {
      case Async.Await<?> await -> again(context, await);
    });
  }

  private static <X, B, R extends Async> Case<Async, Void, B, R> again(ContextView context, Async.Await<X> await) {
    Work<X> work = await.work();
    Work<X> carried = done -> {
      ContextView was = CARRIED.get();
      CARRIED.set(context);
      try {
        work.start(done);
      } finally {
        if (was == null) CARRIED.remove(); else CARRIED.set(was);
      }
    };
    return on(await, (s, k) -> Fx.<Ended<X>, Async, R>perform(new Async.Await<>(carried))
        .flatMap(ended -> k.apply(ended, s)));
  }
}
