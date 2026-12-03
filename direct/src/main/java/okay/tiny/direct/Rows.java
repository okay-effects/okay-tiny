package okay.tiny.direct;

import com.sun.source.util.TaskEvent;
import com.sun.source.util.Trees;
import com.sun.tools.javac.code.Symbol;
import com.sun.tools.javac.tree.JCTree;
import com.sun.tools.javac.tree.JCTree.JCMethodInvocation;
import com.sun.tools.javac.tree.TreeInfo;
import com.sun.tools.javac.tree.TreeScanner;
import java.util.HashSet;
import java.util.Set;
import javax.tools.Diagnostic;

/**
 * A handler put with its type arguments written — {@code top().<R, A>handler(h)} — is refused, in every file the
 * plugin compiles. The row inside the handlers is a type variable bounded by what they answer, and it is exact only
 * where javac infers it alone: written, it may be made larger, as a row that also asks an effect no handler answers,
 * and the program compiles and fails when that is asked. The type arguments are erased in bytecode, so this is a
 * check of source, not of okay-audit.
 */
final class Rows {
  private static final Set<String> PUT = Set.of("okay.tiny.Fx.Handlers", "okay.tiny.Boundary");
  private final Set<String> said = new HashSet<>();

  void check(TaskEvent event, Trees trees) {
    if (event.getKind() != TaskEvent.Kind.ANALYZE || event.getCompilationUnit() == null) return;
    String file = event.getCompilationUnit().getSourceFile().toUri().toString();
    new TreeScanner() {
      @Override public void visitApply(JCMethodInvocation call) {
        super.visitApply(call);
        if (call.typeargs.isEmpty() || !(TreeInfo.symbol(call.meth) instanceof Symbol.MethodSymbol method)
            || !method.name.contentEquals("handler")
            || !PUT.contains(method.owner.getQualifiedName().toString())) {
          return;
        }
        if (said.add(file + ":" + call.pos)) {
          trees.printMessage(Diagnostic.Kind.ERROR, "okay-tiny: a handler is put with its type arguments written:"
              + " the row inside the handlers would be what is written, not what they answer — an effect no handler"
              + " answers would compile, and fail when asked. Let javac infer them: handler(h)",
              call.meth, event.getCompilationUnit());
        }
      }
    }.scan((JCTree) event.getCompilationUnit());
  }
}
