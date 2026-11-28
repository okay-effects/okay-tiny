# Asynchrony as an effect

Work that ends later — a call over the network, a query on another thread — is an effect like any other: the
program asks, a handler says what waiting means. There are two meanings in `Std`, and the program is the same
under both. Every example here is a test: `AsyncTest`.

The effect is made of plain functions. No future, no stage and no thread is in it.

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
  return Std.<Integer, R>await(a).flatMap(first ->
      Std.<Integer, R>awaitAll(List.of(b, c)).map(two -> first + two.get(0) + two.get(1)));
}
```

- `await(work)` gives what the work gives. The work is started when the operation is asked.
- A failure of the work is thrown in the program, at the `await`, as it was (a checked one, in a
  `CompletionException`). So what `ensuring` was to close around it is closed.
- `awaitAll(works)` starts them all and then waits for all: what they gave, in their order; or the first
  failure, in that order. Two `await` in a chain are one after the other.

The effect has one operation, `Async.Await`, which holds ONE work and is answered with what it ended with,
`Ended<X>`: a value or a failure. `await` reads it; a program that wants a failure as a value asks `Await`
itself.

**Many at once is a function of works.** `awaitAll(works)` is `await(all(works))`, and `all` is a plain function
— works in, one work out — that starts each and ends when the last has. The handler is told nothing of it: it
waits for one work. A deadline, a first-of-two, a retry are written the same way, as functions of works.

## Meaning one: the thread waits

```java
int sum = run(Fx.<Integer>top().handler(blocking()).handle(total(a, b, c)));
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
wait or after one. `start` gives nothing back and throws nothing.

Work that has ended as it is started is not waited for at all: the program goes on where it is, and a long
program of such work takes no stack.

`start` takes a program with only `Async` left in its row — `Comp<A, Async>` — as `run` takes one with nothing
left. The other handlers are inside the program and go on with its rest, each with its state as it was:

```java
Comp<Integer, Async> counted =
    Fx.<Async, Final<Integer, Integer>>row().handler(Count.state.from(10)).handle(countedPrice(price))
        .map(Final::state);
start(counted, done);
```

javac refuses a program that still asks something else (`no suitable method found for start`).

What `ensuring` was to close stays open across a wait and is closed once, when its part has ended.
`start(program, done, see)` takes an observer as `run(program, see)` does, and it sees the operations after a
wait too.

**A program is a work.** Its end is a call of `done`, as a work's is: `work(program)`. So programs side by side
are works side by side —

```java
awaitAll(List.of(work(one), work(other)))
```

— each run to its own waits, the whole ended when both have.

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
  AtomicInteger at = new AtomicInteger(STARTING);
  AtomicReference<Ended<X>> with = new AtomicReference<>();
  Consumer<Ended<X>> ended = how -> {
    if (!with.compareAndSet(null, how)) return;                         // a second call is not heard
    if (at.compareAndSet(STARTING, ENDED_AS_IT_STARTED)) return;        // the starter goes on with it
    if (at.compareAndSet(WAITING, ENDED)) go(k.apply(how, null), done, see);
  };
  begin(await.work(), Done.of(value -> ended.accept(new Ended<>(value, null)),
      why -> ended.accept(new Ended<>(null, why))));
  if (at.compareAndSet(STARTING, WAITING)) return pure(null);           // this run ends here: the work will call
  return k.apply(with.get(), null);                                     // it has ended already: go on here
});
```

`k` is a value, so it can be handed to a callback; and the rest of a part of the outermost handler asks nothing,
so it can be given to `run` again (`go` is `run` with what it throws told to `done`).

Who goes on with the rest is settled once, between the one that starts the work and the one that ends it,
whatever threads they are. A work that has ended by the time it is started leaves the rest to its starter, who
goes on in this run. Any later, the starter has left — its run ended with `pure(null)` — and the rest goes on
where `done` is called, in a run of its own. So the rest is never run inside the clause that keeps it (a call in
a call for every such wait), and never by two.

`keep` is `on` for a clause that does this: the kernel then does not take the rest for left when the clause
ends, and does not close what the rest was to close. It is the kernel's one word for asynchrony, and it is not
about asynchrony — a generator or a scheduler keeps the rest the same way
(`ScenariosTest.aRestKeptIsGoneOnWithLaterInARunOfItsOwn`).

Each stretch of the program, from a wait to the next, is a run that ends; nothing is kept from one to the next
but the rest itself. A program that waits a million times holds no more at the last wait than at the first.

## What to know

- **After a wait under `start` the program is on another thread** — the one that called `done`. What a
  framework bound to the first thread is not there. A use case inside a transaction of Spring asks `Async`
  under `blocking()`. A work that is to be gone on with elsewhere says so itself: a function of a work that
  calls `done` on an executor.
- **The handlers' states are values and move with the rest.** Mutable things a handler captured are reached
  from whichever thread goes on: one at a time, never two at once, but not the same one.
- **There is no cancelling.** Nothing stops a work that was started. Nor is there a timeout: it is a function of
  a work — one that calls `done` with a failure when a timer ends first.
- **A rest that waits for work that never calls `done` is never gone on with**, and what it was to close is
  never closed.
