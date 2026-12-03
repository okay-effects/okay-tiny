/** Algebraic effects for Java 21: the kernel (okay.tiny.Fx), the usual effects (okay.tiny.Std), asynchrony
 * (okay.tiny.Async), the handlers of an application put once (okay.tiny.Boundary), and put so that javac alone
 * checks the rows (okay.tiny.Has). No dependency. */
module okay.tiny {
  exports okay.tiny;
}
