package okay.tiny.check;

import com.sun.source.tree.ClassTree;
import com.sun.source.tree.CompilationUnitTree;
import com.sun.source.tree.MethodInvocationTree;
import com.sun.source.tree.Tree;
import com.sun.source.util.JavacTask;
import com.sun.source.util.TaskEvent;
import com.sun.source.util.TaskListener;
import com.sun.source.util.TreePath;
import com.sun.source.util.TreePathScanner;
import com.sun.source.util.Trees;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;
import javax.annotation.processing.AbstractProcessor;
import javax.annotation.processing.ProcessingEnvironment;
import javax.annotation.processing.RoundEnvironment;
import javax.annotation.processing.SupportedAnnotationTypes;
import javax.lang.model.SourceVersion;
import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.TypeElement;
import javax.tools.Diagnostic;

/**
 * Refuses a handler put with its type arguments written — {@code Fx.<B>top().<R, A>handler(h)}, {@code Boundary}'s
 * {@code handler} — in every file javac compiles with it.
 *
 * <p>A row is a type variable bounded by effects, and the set inside the handlers is a type variable bounded by what
 * they answer: javac infers it as exactly that, their meet. Written by hand it may be any type below it — one that
 * also says an effect no handler answers — and the program compiles, and fails when that effect is asked. Java can
 * say "exactly these" in no signature (DESIGN.md section 4), so it is checked here: after javac has attributed a
 * class, each call with type arguments written is resolved to the method it calls.
 *
 * <p>Only the public API of javac (com.sun.source): no {@code --add-exports}. It claims no annotation, so other
 * processors see them all. Where annotations are processed at all, javac's {@code -Xlint:processing} warns of those
 * no processor claimed (JUnit's, say) — whatever the processors are said to be of: under {@code -Werror}, add
 * {@code -Xlint:-processing}. javac starts no processor after one that claims every annotation ("*", true). A javac
 * that is not javac (no JavacTask) is left alone.
 */
@SupportedAnnotationTypes("*")
public final class RowsProcessor extends AbstractProcessor {
  /** The methods whose type arguments say the set inside the handlers: by the class they are of. */
  static final Set<String> PUT = Set.of("okay.tiny.Fx.Handlers", "okay.tiny.Boundary");

  static final String SAID = "okay-tiny: a handler is put with its type arguments written: the set of effects inside"
      + " the handlers would be what is written, not what they answer, and an effect no handler answers would"
      + " compile and fail when asked. Let javac infer them: handler(h)";

  @Override public SourceVersion getSupportedSourceVersion() { return SourceVersion.latestSupported(); }

  @Override public synchronized void init(ProcessingEnvironment env) {
    super.init(env);
    JavacTask task;
    try {
      task = JavacTask.instance(env);
    } catch (IllegalArgumentException | UnsupportedOperationException notJavac) {
      return;
    }
    Trees trees = Trees.instance(env);
    Set<Tree> seen = Collections.newSetFromMap(new IdentityHashMap<>());
    task.addTaskListener(new TaskListener() {
      @Override public void finished(TaskEvent event) {
        if (event.getKind() != TaskEvent.Kind.ANALYZE || event.getTypeElement() == null) return;
        TreePath type = trees.getPath(event.getTypeElement());
        if (type == null || !seen.add(type.getLeaf())) return;
        check(trees, type, event.getCompilationUnit(), seen);
      }
    });
  }

  private static void check(Trees trees, TreePath type, CompilationUnitTree unit, Set<Tree> seen) {
    new TreePathScanner<Void, Void>() {
      @Override public Void visitClass(ClassTree inner, Void none) {
        seen.add(inner);                            // a class inside: checked with this one, not again
        return super.visitClass(inner, none);
      }

      @Override public Void visitMethodInvocation(MethodInvocationTree call, Void none) {
        if (!call.getTypeArguments().isEmpty()) {
          Element method = trees.getElement(getCurrentPath());
          if (method != null && method.getKind() == ElementKind.METHOD
              && method.getSimpleName().contentEquals("handler")
              && method.getEnclosingElement() instanceof TypeElement of
              && PUT.contains(of.getQualifiedName().toString())) {
            trees.printMessage(Diagnostic.Kind.ERROR, SAID, call.getMethodSelect(), unit);
          }
        }
        return super.visitMethodInvocation(call, none);
      }
    }.scan(type, null);
  }

  @Override public boolean process(Set<? extends TypeElement> annotations, RoundEnvironment round) {
    return false;                                   // claims none: the check is made after attribution
  }
}
