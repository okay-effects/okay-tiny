# Backlog

What can wait, or is not yet sure to be done. Promoted to `SPRINT.md` with its "how" when it is started.

- **a real application** — the open point of DESIGN.md section 7: okay-tiny on a larger service — Spring, JPA,
  asynchrony, direct style, monads of libraries — to find what no test finds (an API in the way, a message nobody
  understands, inference on large code). Needs an application chosen; PetClinic is too small.

- **shift0's body and its row** — the body of `shift0` runs outside its delimiter, but is typed with the row where
  `shift0` is asked: an effect of a handler between the delimiter and the `shift0` would be asked of a handler
  outside, or of none. javac does not see it. A check in the plugin, or a row of the prompt's own.

- **monads one cannot mark** — a monad of a library (Vavr's `Option`, Reactor's `Mono`) cannot `implements
  Monads.Monadic<A>`, so it is not in direct style. An adapter said by a declaration (`@MonadOf(VavrOption.class)`
  on a class with static `pure`, `bind` and a typed `$`), or `Do.$` overloads generated per adapter.

- **answer-type modification** — full ATM needs the answer types in the type of a program (`Comp<A, R, In, Out>`);
  a separate indexed type for control only (`Ctl<A, In, Out>`) is the honest way, if a task needs it (printf by
  shift, typed formatters). `dollar` already gives the half that is sound: the part's type to the delimiter's.

- **a strict monad of one's own and the stack** — a method of a monad of one's own is reified: each `$` runs the
  rest within the monad's bind, a run within a run, so a long loop of `$` in a strict monad overflows. A monad
  that maps to an effect (as the JDK's do) does not: an interface for that mapping (`Monadic.effect()`).

- **direct style's cost a turn** (DESIGN.md section 5): +31% a turn of a loop, +60% with a join, ×3.8 a method of
  Optional. `$next` and `Do.bindIn` are not it (`ShapeBench`, DESIGN.md section 4): the shape is — a lambda
  holding the loop's object. What is left to try: a loop whose methods read none of the method's locals made of
  static methods (a class with no outer instance); for Optional, a method of it that never goes on twice (no
  choice, no loop) written as a chain of Optional.flatMap, where the stack is not at risk.

- **a second error after a refusal** — where the plugin refuses a statement (a `$` after a call of the same
  statement, say), the statement is left half rewritten, and javac adds `cannot find symbol $9` at it. Leave a
  refused statement as it was written (rewrite a copy, or undo), so the refusal is the only error.
