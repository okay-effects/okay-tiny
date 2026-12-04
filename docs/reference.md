# Reference

Everything `okay.tiny.Fx` and `okay.tiny.Std` have. The [guide](guide.md) explains; this page lists.

## Types

| Type | What it is |
|---|---|
| `Op<A, F>` | an operation: `A` is the type of its answer, `F` its effect. A record implements it. `of()`: what a generic record of a template is of — the template as it was said for one effect, a `Template<F>`; none where the record is the effect's own |
| `Comp<A, R>` | a program: `A` is what it gives, `R` the effects it may ask |
| `Handler<F, A, B, R>` | a handler of the effect `F`: the part it is around gives `A`, it gives `B`, its clauses ask `R` |
| `Clause<X, S, B, R>` | what a handler does for one operation: `(state, k) -> Comp<B, R>`; `X` is the operation's answer type |
| `Case<F, S, B, R>` | a clause together with the operation it was made for; made only by `on`, `answer`, `leave` |
| `Handlers<R, W, A, B>` | handlers being put, the outermost first: `R` stays, they give `B`; `W` is the row inside them, and `A` what is to be given there |
| `Fx.Where` | added (suppressed) to an exception thrown out of `run`: the operation asked last, the handlers in force; its stack trace the places of the program, the one that asked first |
| `Comp.bind(first, next, where)` | `first.flatMap(next)`, said where it is written — `"class\|method\|file\|line"`, a constant: a place in `Where`'s trace. The plugin of direct style gives each `$` its own |

`k`, the rest of a part, is a `BiFunction<X, S, Comp<B, R>>`: the answer and the next state.

## Making a program

| | | |
|---|---|---|
| `pure(a)` | `Comp<A, R>` | asks nothing, gives `a` |
| `perform(op)` | `Comp<A, R>`, `R extends F` | asks `op`, gives its answer |
| `p.flatMap(a -> q)` | `Comp<B, Q>`, `Q extends R` | `p`, then `q` made of what it gave |
| `p.map(a -> b)` | `Comp<B, Q>`, `Q extends R` | `p`, then `b` made of what it gave |
| `Comp.bind(p, a -> q)`, `Comp.pure(a)` | `Comp<B, R>`, `Comp<A, R>` | `p.flatMap(a -> q)` and `pure(a)` as static methods of the type: the protocol of a binding statement (docs/proposals), which the direct-style plugin writes `$` with; `q` may ask less than `R` |
| `ensuring(part, after)` | `Comp<A, R>` | `part`; `after` is run when it ends, however it ends |
| `catching(part, E.class, e -> program)` | `Comp<A, R>` | `part`; where it throws an `E`, what it opened is closed and the program of the exception goes on in its place; not what an observer throws |
| `defer(() -> program)` | `Comp<A, R>` | the program, made when it is reached: a call with nothing asked before it, as a step of the machine |

`Q extends R` is how a program of fewer effects is one of more: the row of a chain is the row of its parts.

## Making a handler

| | |
|---|---|
| `folding(E.class, state, ret, op -> switch (op) { .. })` | a handler: the initial state, `ret: (lastState, a) -> b`, a `Case` for each operation |
| `handling(E.class, op -> switch (op) { .. })` | one with no state that gives what its part gives: `Handler<E, B, B, R>` |
| `on(op, (state, k) -> ..)` | the clause for the operation matched; `k.apply(answer, nextState)` goes on with the rest |
| `answer(op, value)` | `on(op, (s, k) -> k.apply(value, s))`, answered where it is asked |
| `leave(value)` | a clause for any operation of the effect: the part is left, the handler gives `value` |
| `Template<F>` | what a template of effects is, said for the effect `F`: a marker its class implements, so that javac ties its operations and its handler to `F` |
| `by(of, state, ret, cases)` | a handler found by the template `of` that its operations say (`Op.of()`), not by a class. Its clauses are given the operations as what the template made them |
| `keep(op, (state, k) -> ..)` | `on` for a clause that keeps `k` to go on with it after the clause has ended, in a run of its own: the rest is not closed when the clause ends |

A clause may: apply `k` once (answer); not apply it (the part is left with the clause's own value, and `ret` is
not called); apply it and go on after it with `map` or `flatMap`; apply it more than once. It is a program of
the row `R`, so it may `perform` what stays outside its part.

## Putting handlers

| | |
|---|---|
| `Has.<R, B>row()` | handlers, the outermost first, around a part of a program: the whole gives `B`; the row `R` stays, unanswered |
| `Has.<B>top()` | the same with nothing left: `run` takes what it handles |
| `.then(p -> putF(p, h))` | `h` inside those put before it; its clauses ask exactly what is around it — `R` and the effects of those before it |
| `putF`, one an effect | `@SuppressWarnings("unchecked") static <R, P, M extends P, X, A, B> Has<R, M, ? extends F, X, B> putF(Has<R, P, M, A, B> in, Handler<F, X, A, M> h) { return (Has<R, M, ? extends F, X, B>) Has.put(in, h); }` — what is answered is a capture, a type of no name, so no type argument says more than is put. Written once an effect, or by `okay-tiny-sugar` (`FOps.put`); the library's own: `Std.choice(p, all())`, `Monads.maybe(p, maybe())`, `Async.put(p, h)`, the step `Async::blocking` |
| `.handle(part)` | the part with the handlers around it: `Comp<B, R>`; refused where the part asks more than is put and stays |

## Running

| | |
|---|---|
| `run(program)` | runs a program with nothing left to ask, and gives its value |
| `run(Has.<B>top().then(..).handle(program))` | the whole program under its handlers |
| `run(program, handler)` | runs it with its one handler, what that gives inferred: `run(counted(), Count.state.from(0))` is a `Final<Integer, ..>` with no `top()` |
| `Has.as(p, Shop::new)`, `final class Shop<V extends A & B> extends Has.Named<V>` | the handlers of an application put once by `Has` (guide 12), named by a class of its own whose type parameter is bounded by its effects, held as `Shop<?>`: javac refuses a bound that names an effect no handler answers, and a program that asks more. Each run does the steps again, for its program's type (handlers that keep the part's type). `.run(program)`, `.run(program, see)`; with `.then(Async::blocking)` among the steps also `.future(program)`, `.future(program, executor)`, `.future(program, executor, see)` — no thread waits; `.later(program)`: a `Comp<A, Async>` |
| `run(program, see)` | the same; `see` is given every operation asked before it is answered, and stops the program by throwing |

`run` is called at an entry point. A program does not call it: to answer an effect inside a program, put a
handler there with `row()`.

## Std

| Effect | Operations | Functions | Handlers |
|---|---|---|---|
| `State<S, F>` | `Get`, `Put`, `Update` | `.get()`, `.put(s)`, `.update(f)` | `.from(initial)`: `Handler<F, A, Final<S, A>, R>`; `.seen((before, after) -> ..)`: sees each change, put nearer the program than the state's own; `.local(initial)`: `A`, the state gone with the part |
| `Fail<E, F>` | `Raise` | `.with(error)`, of any type | `.option()`: `Optional<A>`; `.result()`: `Result<E, A>`; `.orElse(error -> value)`: `A`; `.orThrow(error -> exception)`: `A`, or the exception thrown |
| `Emit<T, F>` | `Tell` | `.tell(item)` | `.told()`: `Told<T, A>`; `.to(sink)`: `A`, each item given to the `Consumer` as it is told |
| `Env<E, F>` | `Ask` | `.ask()` | `.given(value)`: `A` |
| `Choice` | `Of<X>` | `choose(options)` | `all()`: `List<A>`, every way run first; `Choice.stream()`: `Stream<A>`, a way run when the stream gets to it — its row Object, so first at the top |
| `Monads.Maybe` (`okay.tiny.Monads`) | `Absent<X>` | `from(optional)`; and `from(list)`, `from(stream)` (a `Choice`), `from(stage)` (an `Async` wait) | `maybe()`: `Optional<A>` |
| a monad that is an effect of its own: `Monads.Effectful<A, F>` (`perform()`: what it holds, asked as `F`) | its own | `from(effectful)` | its class's static `handle(Comp<A, F>)`: a program of `F` made one of it again |
| any monad, as the base (`Monads.Monad<F>` of a brand `F`, its values `Kind<F, A>`: `<A> Kind<F, A> pure(A)`, `<A, B> Kind<F, B> bind(Kind<F, A>, Function<? super A, ? extends Kind<F, B>>)`; `OPTIONAL`, `LIST`, `STREAM`, `FUTURE` of `ForOptional`, `ForList`, `ForStream`, `ForFuture` — `of(..)` in, `optional(..)`, `list(..)`, `stream(..)`, `future(..)` out; a class of one's own `implements Kind<Its.Of, A>`; for direct style `implements Monadic<A>`) | `Reflected.Reflect<F, X>` | `reflect(monad, kind)` | `reify(monad, program)`: `Kind<F, A>` — the base is outermost, every other effect handled inside |
| `Prompt<A, F>`, a delimiter of answers `A` | `Shift0<X, A, F>` | `.shift0(k -> body)`: the body is run where the delimiter was, which is gone; `.shift(k -> body)`: under a delimiter of its own, `shift0(k -> reset(p, body(k)))`; `k.apply(x)`: the rest from the shift up to the delimiter, under it anew | `reset(p, part)`: `A`; `dollar(p, value -> program, part)`: `A`, the part's value given to the return clause outside the delimiter; each also of `() -> part`, for direct style |
| `Control<A, I, O, R>` (`Control.java`, an addition): a part that may change its delimiter's answer type — gives `A` to the rest, the rest answers `I`, the part `O` | — | `Control.hole(x -> a)`: a hole, the answer a `Control.Hole<X, I, R>` (`fill(x)`: a `Comp<I, R>`); `Control.shift(k -> program)`: `k` an `A -> Comp<I, R>`, the body a `Comp<O, R>`; `Control.bind(part, a -> control)`; `Control.pure(a)`, `Control.lift(program)` (asks the row's effects; `I = O`), `.flatMap(a -> control)` (`Control<A,I,O>` then `A -> Control<B,J,I>`: `Control<B,J,O>`), `.map(f)` | `Control.reset(part)`: `Comp<O, R>` of a `Control<A, A, O, R>`, the handlers of `R` put around it as around any program |
| `Async` | `Await<X>` holds a `Work<X>` (`done -> ..`), answered with `Ended<X>` | `await(work)`; `all(works)`, `first(works)`, `within(work, limit)` (fails with `TimedOut`), `after(time)`, `onto(executor, work)`, `work(program)`: works; `goingOn(executor)`: a handler, every wait of its part goes on on the executor; `done.whenCancelled(stop)`: how a work is stopped | `blocking()`: `A`; `start(program, done)`, `start(program, done, see)`: runs a `Comp<A, Async>`, calls `done`, gives a `Runnable` that cancels it. At the edge: `stage(() -> stage)`, `future(program)` |

| The shape | |
|---|---|
| `forEach(items, body)` | `Comp<Void, R>`: the body for each item, in their order |
| `collect(items, body)` | `Comp<List<Y>, R>`: what the body gave for each |
| `fold(items, initial, step)` | `Comp<S, R>`: `step: (state, item) -> Comp<S, R>` |
| `iterate(initial, goesOn, step)` | `Comp<S, R>`: `step` again while `goesOn(state)` |
| `when(condition, program)` | `Comp<Void, R>` |
| `zip(one, other, both)` | `Comp<C, R>`: one, then the other, `both(a, b)` |

Items are any `Iterable`, read once into a list when the program is made. A body's row may be less than `R`.

`Final<S, A>(state, value)`, `Told<X, A>(items, value)`, `Result<E, A>` = `Ok(value)` or `Failed(error)`.
The first four are templates: `F` is the effect said of one, a type of the application's —

```java
interface Count { State<Integer, Count> state = State.of(Count.class); }
```

— and the functions and handlers in their rows are reached through what was made: `Count.state.get()`,
`Count.state.from(0)`. The object made is what tells the effect from another: say it once, as a constant.

## What javac refuses

| | |
|---|---|
| an operation of an effect the row is not bounded by | `inference variable R has incompatible bounds` |
| an effect left without a handler | the same, at `handle` |
| a `switch` that leaves out an operation of the effect | `the switch expression does not cover all possible input values` |
| an answer or a next state of another type | `X cannot be converted to Y` |
| `ret` or a clause that gives another type than the handler's | `inference variable .. has incompatible bounds` |
| a clause for an operation of another effect | `incompatible types` |
| a handler that asks an effect that does not stay around it | `method handler in class Handlers cannot be applied` |
| a handler around a part of another type | the same |
| `run` of a program with an effect still in its row | `no suitable method found for run` |

## What is refused when it runs

| | |
|---|---|
| `NullPointerException` naming it | a null operation, effect class, `ret`, clauses, or handler |
| `no handler for X` | a handler gave, for `X`, a clause made for another operation — `on` or `answer` given another than the one matched: that is no clause for `X`, the handlers around are asked, and none had one. Otherwise not reached by a program javac accepted without an unchecked cast |

## Costs

JMH, Temurin 21, Apple silicon (`./gradlew jmh`); ns an operation:

| | ns |
|---|---|
| `answer`, the handler the innermost of seven / the outermost | 6 / 6 |
| a clause that goes on, with a state that moves on: alone / the innermost of seven / the outermost of seven | 7 / 8 / 10 |
| each `map` | 5 to 8 |

`DESIGN.md` has the table in full and what was given up for it.
