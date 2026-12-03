package okay.tiny.direct;

import com.sun.source.tree.CompilationUnitTree;
import com.sun.source.util.Trees;
import com.sun.tools.javac.tree.JCTree;
import com.sun.tools.javac.util.Context;
import com.sun.tools.javac.util.JCDiagnostic;
import com.sun.tools.javac.util.Log;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;
import javax.tools.Diagnostic;

/**
 * javac's words of the answer types of a method of Control — "inference variable I#1 has incompatible equality
 * constraints .." — said plainly before them, at the loop, the if or the method they are of. javac's own are not
 * held back. It sees each diagnostic by a DeferredDiagnosticHandler whose filter defers none: its constructor is
 * (Log, Predicate) in the class file both where it is static (JDK 21) and an inner class (later), so one reflective
 * call serves both; where it is not there, nothing is said more.
 */
final class Answers {
  /** Where a method of Control is, a loop in it, or what follows an if written in each branch. */
  record Span(String file, int start, int end, String said, JCTree at, CompilationUnitTree unit) {}

  private final List<Span> spans = new ArrayList<>();
  private final Set<Span> told = new HashSet<>();
  private Trees trees;

  void install(Context context, Trees trees) {
    this.trees = trees;
    try {
      Predicate<JCDiagnostic> seen = diagnostic -> {
        heard(diagnostic);
        return false;                               // deferred: none — each goes on to javac's own handler
      };
      Log.DeferredDiagnosticHandler.class.getConstructor(Log.class, Predicate.class)
          .newInstance(Log.instance(context), seen);
    } catch (ReflectiveOperationException | RuntimeException none) {
      // another javac: its words alone
    }
  }

  void add(String file, int start, int end, String said, JCTree at, CompilationUnitTree unit) {
    spans.add(new Span(file, start, end, said, at, unit));
  }

  private void heard(JCDiagnostic diagnostic) {
    if (diagnostic.getKind() != Diagnostic.Kind.ERROR || diagnostic.getSource() == null) return;
    String message = diagnostic.getMessage(null);
    if (message == null || !message.contains("inference variable")) return;
    String file = diagnostic.getSource().toUri().toString();
    long pos = diagnostic.getPosition();
    Span innermost = null;
    for (Span span : spans) {
      if (span.file().equals(file) && span.start() <= pos && pos <= span.end()
          && (innermost == null || span.end() - span.start() < innermost.end() - innermost.start())) {
        innermost = span;
      }
    }
    if (innermost != null && told.add(innermost)) {
      trees.printMessage(Diagnostic.Kind.ERROR, innermost.said(), innermost.at(), innermost.unit());
    }
  }
}
