# Backlog

What can wait, or is not yet sure to be done. Promoted to `SPRINT.md` with its "how" when it is started.

- **a real application** — the open point of DESIGN.md section 7: okay-tiny on a larger service — Spring, JPA,
  asynchrony, direct style, monads of libraries — to find what no test finds (an API in the way, a message nobody
  understands, inference on large code). Needs an application chosen; PetClinic is too small.

- **shift0's body and its row** — the body of `shift0` runs outside its delimiter, but is typed with the row where
  `shift0` is asked: an effect of a handler between the delimiter and the `shift0` would be asked of a handler
  outside, or of none. javac does not see it. A check in the plugin, or a row of the prompt's own.

- **direct style's cost a turn** (DESIGN.md section 5): +31% a turn of a loop, +60% with a join, ×3.8 a method of
  Optional. `$next` and `Do.bindIn` are not it (`ShapeBench`, DESIGN.md section 4): the shape is — a lambda
  holding the loop's object. Tried and not kept: static methods for a loop (7%), a chain of
  Optional.flatMap for a method with no loop (SPRINT.md, static-loops and optional-chain).


- **ifs of a Control one after another** — what follows an if with a `$` of a Control in a branch is written in
  each branch (the branches may change the answer type unalike, and are checked apart), so n such ifs one after
  another write the rest 2^n times. Where both branches keep the type it could be a part (as `controlIf` does for
  lifted ones) — but whether a `$` of a Control keeps it is javac's to know, not the plugin's.

- **Has: what else** — `Has` puts handlers at the top only (`run`). Inside a program, with a row that stays (as
  `Fx.<R, B>row()`), a `handle` giving `Comp<B, R>`; `Boundary` on `Has`. And the handlers of `Std`'s templates as
  functions written by `okay-tiny-sugar` for each effect said of one (`@Effect` on `interface Count`), so that the
  three lines a effect are not written by hand.
