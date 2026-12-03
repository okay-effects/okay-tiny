# Asynchrony as an effect

Work that ends later — a call over the network, a query on another thread — is an effect like any other: the
program asks, a handler says what waiting means. There are two meanings in `okay.tiny.Async`, and the program is the
same under both. Every example here is a test: `AsyncTest`.

The effect is made of plain functions. No future, no stage and no thread is in it. It is a file of its own,
`Async.java`, written with what `Fx` gives: `import static okay.tiny.Async.*;`.

## A work

```java
interface Work<X> { void start(Done<X> done); }

interface Done<X> {
  void value(X value);
  void failure(Throwable why);
}
```

A work is a function: given what to call when it has ended, it starts. Nothing is started when it is made — a
program is a value. It calls `done` once, from any thread: with what it gave, or with why it failed. A second
call is not heard. A work that throws where it starts is a work that failed.

```java
Work<Integer> price = done -> client.price("tea", done::value, done::failure);     // a client with callbacks
Work<Integer> ready = done -> done.value(4);                                       // ended as it is started
```

## Asking

```java
static <R extends Async> Comp<Integer, R> total(Work<Integer> a, Work<Integer> b, Work<Integer> c) {
  return await(a).flatMap(first ->
      await(all(List.of(b, c))).map(two -> first + two.get(0) + two.get(1)));
}
```

- `await(work)` gives what the work gives. The work is started when the operation is asked.
- A failure of the work is thrown in the program, at the `await`, as it was (a checked one, in a
  `CompletionException`). So what `ensuring` was to close around it is closed.
- `await(all(works))` starts them all and then waits for all: what they gave, in their order; or the first
  failure, in that order. Two `await` in a chain are one after the other.

The effect has one operation, `Async.Await`, which holds ONE work and is answered with what it ended with,
`Ended<X>`: a value or a failure. `await` reads it; a program that wants a failure as a value asks `Await`
itself.

**Many at once is a function of works.** It is `await(all(works))`: `all` is a plain function
— works in, one work out — that starts each and ends when the last has. The handler is told nothing of it: it
waits for one work. A deadline, a first-of-two, a retry are written the same way, as functions of works.

## Meaning one: the thread waits

```java
int sum = run(total(a, b, c), blocking());
```

`blocking()` is a handler like any other: it starts the work, waits on the thread that runs the program until
`done` is called — from whatever thread — and answers. It may stand anywhere among the other handlers.
Everything bound to that thread — a transaction of Spring, a security context — is still there after the wait.
On a virtual thread this costs what a virtual thread costs.

## Meaning two: no thread waits

```java
start(total(a, b, c), Done.of(sum -> .., why -> ..));
```

`start` runs the program on the calling thread to where it first has to wait, and returns. The rest of the
program goes on, each time, on the thread that calls the work's `done`. The program's own end is a call of the
`done` given to `start`: what it gave, or why it failed — a failure of a work or of the program itself, before a
wait or after one. `start` throws nothing; what it gives back cancels the program ([below](#cancelling)).

Work that has ended as it is started is not waited for at all: the program goes on where it is, and a long
program of such work takes no stack.

`start` takes a program with only `Async` left in its row — `Comp<A, Async>` — as `run` takes one with nothing
left. The other handlers are inside the program and go on with its rest, each with its state as it was:

```java
Comp<Integer, Async> counted =
    Has.<Async, Final<Integer, Integer>>row().then(p -> putCount(p, Count.state.from(10)))
        .handle(countedPrice(price)).map(Final::state);
start(counted, done);                                     // putCount: the put of Count, guide 4
```

javac refuses a program that still asks something else (`no suitable method found for start`).

What `ensuring` was to close stays open across a wait and is closed once, when its part has ended.
`start(program, done, see)` takes an observer as `run(program, see)` does, and it sees the operations after a
wait too.

**A program is a work.** Its end is a call of `done`, as a work's is: `work(program)`. So programs side by side
are works side by side —

```java
await(all(List.of(work(one), work(other))))
```

— each run to its own waits, the whole ended when both have.

## Cancelling

`start` gives back what cancels the program:

```java
Runnable cancel = start(program, done);
..
cancel.run();
```

- **The work waited for is stopped — if it said how.** A work that can be stopped says so as it starts:

  ```java
  Work<Response> sent = done -> {
    Call call = client.send(request, done::value, done::failure);
    done.whenCancelled(call::cancel);
  };
  ```

  One that says nothing runs on, and what it ends with is not heard.
- **The wait ends with a `CancellationException`**, thrown in the program where it waited — as a failure of the
  work is. So what `ensuring` was to close is closed, and the `done` of `start` is told that failure.
- **A program that is not waiting** — it is running between two waits — is cancelled at its next wait, which is
  not started.
- **After the program has ended, cancelling does nothing.** A cancelling and the end of a work at the same moment
  are settled as every end is: the first is what the wait ended with, the other is not heard.

It goes down through functions of works. `all(works)`, cancelled, stops each work that has not ended; a
program run as a work — `work(program)` — is cancelled with who waits for it. Under `blocking()` the cancelling is
the thread's: interrupted, it stops the work and the wait ends with the interruption. At the edge, a future
cancelled cancels its program, and a `stage`, cancelled, cancels the stage.

A program that asks `Await` itself reads the cancelling as a value (`ended.failure()`), and may go on — to undo
something; its later waits end cancelled without being started.

## The first of several, and a limit

Both are functions of works — works in, one work out — and the handler is told nothing of them.

```java
await(first(List.of(fromCache, fromNetwork)))
await(within(sent, Duration.ofSeconds(2)))
```

- **`first(works)`** starts each, in their order, and ends with what the first of them to END ended with — what
  it gave, or why it failed. The others are then stopped, those that said how, and what they say later is not
  heard. A work that has ended as it is started is the first: those after it are not started. Programs are
  works, so of two programs the one that ends first wins and the other is cancelled — and closed.
- **`within(work, limit)`** is the work, unless the limit ends first: then the work is stopped and the wait
  fails with `Async.TimedOut`, thrown where the program waited (it is unchecked, so it is thrown as it is). The
  work ended in time, the limit is stopped. The limit is any work — `within(work, Duration.ofSeconds(2))` is
  `within(work, after(Duration.ofSeconds(2)))` — so a test gives one it ends when it likes, and waits for no
  clock.
- **`after(time)`** is a timer as a work: it ends, with nothing, when the time has passed, and never once it is
  stopped. `await(after(Duration.ofMillis(100)))` is a pause that holds no thread under `start`. The time is the
  JDK's — the one thread that every delayed `CompletableFuture` of the process shares; it is at the edge, as
  `stage` is.

Under `blocking()` they mean the same: the thread waits no longer than the limit, and the work is stopped.

## Where the program goes on

Under `start` the rest of a program goes on on the thread that called the work's `done` — a client's, often
one that must not be kept. Two words say another.

```java
await(onto(executor, sent))                                            // this work's end is told on the executor
Has.<Async, A>row().then(p -> Async.put(p, goingOn(executor))).handle(part)   // every wait of the part
```

`onto(executor, work)` is a function of a work, as `within` is: the work, with `done` called on the executor.
`goingOn(executor)` is a handler of `Async` that asks each work again, outside, as `onto(executor, work)` — so
`Async` is still in the row, for `start` or `future`, and where a program goes on is said once, among its
handlers. What is bound to a thread — a security context, an MDC — goes with the program if the executor carries
it. An executor that refuses is a failure of the wait, not a wait that never ends
(`theProgramGoesOnOnTheExecutorSaid`).

**With the handlers kept** ([the guide, 12](guide.md#12-an-entry-point-of-an-application)) the choice between the
two meanings is the caller's, not the handlers': `Has.top().then(Async::blocking).then(..)`, kept as a
`Has.Named` — then `shop.run(program)` waits on the thread and `shop.future(program, executor)` holds none.

**What is at hand goes with the program.** A framework that keeps a context beside a computation — Reactor's
`Context`, a trace — gives it to the `done` it starts a program with (`Done.carried(type)`), and a work reads it
from the `done` it is started with. Every `done` made of another gives on what that one has: so it reaches a work
inside `all`, `first`, `within` and `onto`, and each wait of a program run as a work
(`whatIsAtHandGoesOnToEveryWork`). No thread holds it. `okay-tiny-spring` carries Reactor's context this way.

## At the edge

A library that waits its own way meets the effect in a line, and only there:

```java
Work<Response> sent = stage(() -> client.sendAsync(request, handler));      // a CompletionStage as a work
CompletableFuture<Integer> sum = future(total(a, b, c));                     // a program as a future
```

`stage` takes what starts the stage, not the stage: the work is started when it is asked. `future` is `start`
with a `done` that ends the future.

## How it is made

Under `blocking()` the clause starts the work with a `done` that counts a latch down, waits for the latch, and
answers with `answer(op, ..)`. Under `start` the handler is a fold that gives nothing (`Void`): where the part
ends it calls the `done` of `start`, and its one clause keeps the rest:

```java
keep(await, (s, k) -> {
  if (going.cancelled) return k.apply(new Ended<>(null, new CancellationException()), null);    // not started
  Wait<X> wait = new Wait<>(k, done, see, going);                       // the `done` this work is given
  going.waiting.set(wait);                                              // what cancels the program now
  if (going.cancelled) wait.cancel();
  if (!wait.isCancelled()) begin(await.work(), wait);
  if (wait.at.compareAndSet(STARTING, WAITING)) return pure(null);      // this run ends here: the work will call
  return wait.at.get() == ENDED_AS_IT_STARTED ? k.apply(wait.with, null)   // ended here, as it started: go on
      : pure(null);                                                     // ended by another thread: that one goes on
});

// in Wait, when it has ended — the work's `done` was called, or it was cancelled:
void goOn(Ended<X> how) {
  with = how;
  if (Thread.currentThread() == starter && at.compareAndSet(STARTING, ENDED_AS_IT_STARTED)) return;   // it goes on
  if (/* this thread moved `at` from STARTING or WAITING to ENDED */) go(k.apply(how, null), done, see);
}
```

`k` is a value, so it can be handed to a callback; and the rest of a part of the outermost handler asks nothing,
so it can be given to `run` again (`go` is `run` with what it throws told to `done`).

Two things are settled here, each by one atomic step, whatever the threads. WHAT the wait ended with is the
first of three — what the work gave, why it failed, a cancelling; the others are not heard. That is `Heard`, the
one object every started work is heard by — under `start`, under `blocking()`, in `all` and in `first`:
a single reference that holds what stops the work until it holds how it ended. WHO goes on
with the rest (`at`): a wait ended by the thread that started its work, while it starts it, leaves the rest to
that thread, which goes on in this run; ended by any other thread, or later, the rest goes on where `done` or
the cancelling was called, in a run of its own — also where the starter has not yet left, which then ends its
run with `pure(null)`. So the rest is never run inside the clause that keeps it (a call in a call for every
such wait), never by two, and **a program goes on on the thread its work ended on** — never, by the chance of
which thread was quicker, on the one that started it. That is what `onto` and `goingOn` stand on
(`aWorkEndedByAnotherThreadWhileItIsStartedGoesOnThere`).

`keep` is `on` for a clause that does this: the kernel then does not take the rest for left when the clause
ends, and does not close what the rest was to close. It is the kernel's one word for asynchrony, and it is not
about asynchrony — a generator or a scheduler keeps the rest the same way
(`ScenariosTest.aRestKeptIsGoneOnWithLaterInARunOfItsOwn`).

Each stretch of the program, from a wait to the next, is a run that ends; nothing is kept from one to the next
but the rest itself. A program that waits a million times holds no more at the last wait than at the first.

## What to know

- **After a wait under `start` the program is on another thread** — the one that called `done`. What a
  framework bound to the first thread is not there. A use case inside a transaction of Spring asks `Async`
  under `blocking()`. Where it goes on can be said: `goingOn(executor)` ([above](#where-the-program-goes-on)).
- **The handlers' states are values and move with the rest.** Mutable things a handler captured are reached
  from whichever thread goes on: one at a time, never two at once, but not the same one.
- **A work may say more than one thing that stops it** — a request and its timer: each `whenCancelled` is run.
- **A work that does not say how it is stopped is not stopped.** Cancelled, the program goes on at once; that work
  runs to its end, and what it gives is not heard. So with a limit: a work that cannot be stopped is left behind.
- **A rest that waits for work that never calls `done` is never gone on with**, and what it was to close is
  never closed.
