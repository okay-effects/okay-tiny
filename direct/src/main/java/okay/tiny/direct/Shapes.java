package okay.tiny.direct;

import com.sun.tools.javac.tree.JCTree;
import com.sun.tools.javac.tree.JCTree.JCAssign;
import com.sun.tools.javac.tree.JCTree.JCAssignOp;
import com.sun.tools.javac.tree.JCTree.JCBlock;
import com.sun.tools.javac.tree.JCTree.JCBreak;
import com.sun.tools.javac.tree.JCTree.JCClassDecl;
import com.sun.tools.javac.tree.JCTree.JCContinue;
import com.sun.tools.javac.tree.JCTree.JCEnhancedForLoop;
import com.sun.tools.javac.tree.JCTree.JCExpression;
import com.sun.tools.javac.tree.JCTree.JCExpressionStatement;
import com.sun.tools.javac.tree.JCTree.JCIdent;
import com.sun.tools.javac.tree.JCTree.JCIf;
import com.sun.tools.javac.tree.JCTree.JCLambda;
import com.sun.tools.javac.tree.JCTree.JCMethodInvocation;
import com.sun.tools.javac.tree.JCTree.JCReturn;
import com.sun.tools.javac.tree.JCTree.JCStatement;
import com.sun.tools.javac.tree.JCTree.JCSwitchExpression;
import com.sun.tools.javac.tree.JCTree.JCThrow;
import com.sun.tools.javac.tree.JCTree.JCTry;
import com.sun.tools.javac.tree.JCTree.JCUnary;
import com.sun.tools.javac.tree.JCTree.JCVariableDecl;
import com.sun.tools.javac.tree.TreeScanner;
import com.sun.tools.javac.tree.TreeTranslator;
import com.sun.tools.javac.util.List;
import com.sun.tools.javac.util.Name;
import com.sun.source.tree.CaseTree;
import com.sun.tools.javac.tree.JCTree.JCCase;
import com.sun.tools.javac.tree.JCTree.JCCatch;
import com.sun.tools.javac.tree.JCTree.JCDefaultCaseLabel;
import com.sun.tools.javac.tree.JCTree.JCDoWhileLoop;
import com.sun.tools.javac.tree.JCTree.JCForLoop;
import com.sun.tools.javac.tree.JCTree.JCLabeledStatement;
import com.sun.tools.javac.tree.JCTree.JCLiteral;
import com.sun.tools.javac.tree.JCTree.JCSwitch;
import com.sun.tools.javac.tree.JCTree.JCWhileLoop;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/** What a tree of a method has, and the trees it is made of: functions of trees alone, no state of a rewrite. */
final class Shapes {
  private Shapes() {}

  /** The tree, every node of it at this place. */
  static <T extends JCTree> T placed(T tree, int pos) {
    new TreeScanner() {
      @Override public void scan(JCTree node) {
        if (node != null) node.pos = pos;
        super.scan(node);
      }
    }.scan(tree);
    return tree;
  }

  /** A statement that, whenever it is run, asks a $ first: of a declaration, a statement, an if's condition. */
  static boolean runsAsk(JCStatement statement) {
    return switch (statement) {
      case JCVariableDecl declared -> declared.init != null && asks(declared.init);
      case JCExpressionStatement executed -> asks(executed.expr);
      case JCIf branch -> asks(branch.cond);
      default -> false;
    };
  }

  /** The names these use, as variables: not the names of methods called, not inside a class. */
  static Set<Name> used(JCTree tree) {
    Set<Name> used = new HashSet<>();
    new TreeScanner() {
      @Override public void visitIdent(JCIdent name) { used.add(name.name); }
      @Override public void visitApply(JCMethodInvocation call) {
        if (!(call.meth instanceof JCIdent)) scan(call.meth);
        scan(call.args);
      }
      @Override public void visitClassDef(JCClassDecl inner) {}
    }.scan(tree);
    return used;
  }

  static Set<Name> used(List<? extends JCTree> trees) {
    Set<Name> used = new HashSet<>();
    for (JCTree tree : trees) used.addAll(used(tree));
    return used;
  }

  /** The locals these declare, not inside a class. */
  static Set<Name> declared(List<? extends JCTree> trees) {
    Set<Name> declared = new HashSet<>();
    new TreeScanner() {
      @Override public void visitVarDef(JCVariableDecl local) { declared.add(local.name); super.visitVarDef(local); }
      @Override public void visitClassDef(JCClassDecl inner) {}
    }.scan(trees);
    return declared;
  }

  /** The variables these assign, or ++ or --: not inside a lambda or a class, whose are their own. */
  static Set<Name> assigned(List<? extends JCTree> trees) {
    Set<Name> assigned = new HashSet<>();
    new OfTheMethod() {
      @Override public void visitAssign(JCAssign assign) {
        if (assign.lhs instanceof JCIdent target) assigned.add(target.name);
        super.visitAssign(assign);
      }
      @Override public void visitAssignop(JCAssignOp assign) {
        if (assign.lhs instanceof JCIdent target) assigned.add(target.name);
        super.visitAssignop(assign);
      }
      @Override public void visitUnary(JCUnary unary) {
        switch (unary.getTag()) {
          case PREINC, PREDEC, POSTINC, POSTDEC -> {
            if (unary.arg instanceof JCIdent target) assigned.add(target.name);
          }
          default -> { }
        }
        super.visitUnary(unary);
      }
    }.scan(trees);
    return assigned;
  }

  static List<Name> sorted(Set<Name> names) {
    ArrayList<Name> sorted = new ArrayList<>(names);
    sorted.sort(java.util.Comparator.comparing(Name::toString));
    return List.from(sorted);
  }

  /** These variables named anew, where they are used: the trees are changed in place. */
  static void rename(List<JCStatement> trees, Map<Name, Name> renamed) {
    new TreeScanner() {
      @Override public void visitIdent(JCIdent name) {
        Name own = renamed.get(name.name);
        if (own != null) name.name = own;
      }
      @Override public void visitApply(JCMethodInvocation call) {
        if (!(call.meth instanceof JCIdent)) scan(call.meth);
        scan(call.typeargs);
        scan(call.args);
      }
      @Override public void visitClassDef(JCClassDecl inner) {}
    }.scan(trees);
  }

  /**
   * The statements with every break of this loop or switch, and every continue of this loop, made what is said:
   * not those of a loop or a switch inside, of a lambda or of a class.
   */
  static List<JCStatement> jumps(List<JCStatement> statements,
                                        java.util.function.Supplier<JCStatement> broken,
                                        java.util.function.Supplier<JCStatement> continued) {
    return jumps(statements, broken, continued, null);
  }

  /** And every break and continue of this label, however deep: the label is this loop's. */
  static List<JCStatement> jumps(List<JCStatement> statements,
                                        java.util.function.Supplier<JCStatement> broken,
                                        java.util.function.Supplier<JCStatement> continued, Name named) {
    TreeTranslator translator = new TreeTranslator() {
      int loops, switches;
      @Override public void visitBreak(JCBreak left) {
        boolean ours = left.label == null ? loops + switches == 0 : left.label == named;
        result = ours ? broken.get() : left;
      }
      @Override public void visitContinue(JCContinue left) {
        boolean ours = left.label == null ? loops == 0 : left.label == named;
        result = continued != null && ours ? continued.get() : left;
      }
      @Override public void visitWhileLoop(JCWhileLoop loop) { loops++; super.visitWhileLoop(loop); loops--; }
      @Override public void visitDoLoop(JCDoWhileLoop loop) { loops++; super.visitDoLoop(loop); loops--; }
      @Override public void visitForLoop(JCForLoop loop) { loops++; super.visitForLoop(loop); loops--; }
      @Override public void visitForeachLoop(JCEnhancedForLoop loop) {
        loops++;
        super.visitForeachLoop(loop);
        loops--;
      }
      @Override public void visitSwitch(JCSwitch chosen) { switches++; super.visitSwitch(chosen); switches--; }
      @Override public void visitSwitchExpression(JCSwitchExpression chosen) {
        switches++;
        super.visitSwitchExpression(chosen);
        switches--;
      }
      @Override public void visitLambda(JCLambda lambda) { result = lambda; }
      @Override public void visitClassDef(JCClassDecl inner) { result = inner; }
    };
    return translator.translate(statements);
  }

  /** Has a break of this loop or switch: not of one inside it, of a lambda or of a class. */
  static boolean breaks(List<JCStatement> statements) { return breaks(statements, null); }

  /** Or of this label, however deep. */
  static boolean breaks(List<JCStatement> statements, Name named) {
    boolean[] found = {false};
    new OfTheMethod() {
      int loops, switches;
      @Override public void visitBreak(JCBreak left) {
        found[0] |= left.label == null ? loops + switches == 0 : left.label == named;
      }
      @Override public void visitWhileLoop(JCWhileLoop loop) { loops++; super.visitWhileLoop(loop); loops--; }
      @Override public void visitDoLoop(JCDoWhileLoop loop) { loops++; super.visitDoLoop(loop); loops--; }
      @Override public void visitForLoop(JCForLoop loop) { loops++; super.visitForLoop(loop); loops--; }
      @Override public void visitForeachLoop(JCEnhancedForLoop loop) {
        loops++;
        super.visitForeachLoop(loop);
        loops--;
      }
      @Override public void visitSwitch(JCSwitch chosen) { switches++; super.visitSwitch(chosen); switches--; }
      @Override public void visitSwitchExpression(JCSwitchExpression chosen) {
        switches++;
        super.visitSwitchExpression(chosen);
        switches--;
      }
    }.scan(statements);
    return found[0];
  }

  /**
   * Has a break or a continue of a label that is neither this loop's nor of a statement inside it: one of a
   * statement around, which the methods this loop is made into cannot leave by a jump.
   */
  static boolean foreign(List<JCStatement> statements, Name named) {
    Set<Name> inside = new HashSet<>();
    if (named != null) inside.add(named);
    new OfTheMethod() {
      @Override public void visitLabelled(JCLabeledStatement labelled) {
        inside.add(labelled.label);
        super.visitLabelled(labelled);
      }
    }.scan(statements);
    boolean[] found = {false};
    new OfTheMethod() {
      @Override public void visitBreak(JCBreak left) {
        found[0] |= left.label != null && !inside.contains(left.label);
      }
      @Override public void visitContinue(JCContinue left) {
        found[0] |= left.label != null && !inside.contains(left.label);
      }
    }.scan(statements);
    return found[0];
  }

  /**
   * Has a break of this loop or switch — of a loop, a continue too — inside a try or a synchronized inside
   * it: one that, made a call of what follows, would run what follows inside them.
   */
  static boolean guarded(List<JCStatement> statements, Name named, boolean loop) {
    boolean[] found = {false};
    new OfTheMethod() {
      int loops, switches, guards;
      @Override public void visitBreak(JCBreak left) {
        boolean ours = left.label == null ? loops + switches == 0 : left.label == named;
        found[0] |= ours && guards > 0;
      }
      @Override public void visitContinue(JCContinue left) {
        boolean ours = left.label == null ? loops == 0 : left.label == named;
        found[0] |= loop && ours && guards > 0;
      }
      @Override public void visitTry(JCTry attempt) { guards++; super.visitTry(attempt); guards--; }
      @Override public void visitSynchronized(JCTree.JCSynchronized held) {
        guards++;
        super.visitSynchronized(held);
        guards--;
      }
      @Override public void visitWhileLoop(JCWhileLoop inner) { loops++; super.visitWhileLoop(inner); loops--; }
      @Override public void visitDoLoop(JCDoWhileLoop inner) { loops++; super.visitDoLoop(inner); loops--; }
      @Override public void visitForLoop(JCForLoop inner) { loops++; super.visitForLoop(inner); loops--; }
      @Override public void visitForeachLoop(JCEnhancedForLoop inner) {
        loops++;
        super.visitForeachLoop(inner);
        loops--;
      }
      @Override public void visitSwitch(JCSwitch inner) { switches++; super.visitSwitch(inner); switches--; }
    }.scan(statements);
    return found[0];
  }

  /** Has a $ anywhere. */
  static boolean asks(JCTree tree) {
    boolean[] found = {false};
    new TreeScanner() {
      @Override public void visitApply(JCMethodInvocation call) {
        if (Plugin.isAsk(call)) found[0] = true;
        super.visitApply(call);
      }
    }.scan(tree);
    return found[0];
  }

  /** Has a return of the method itself. */
  static boolean returns(JCTree tree) {
    boolean[] found = {false};
    new OfTheMethod() {
      @Override public void visitReturn(JCReturn returned) { found[0] = true; }
    }.scan(tree);
    return found[0];
  }

  /**
   * A name these statements declare that what follows them uses or declares. What follows is to be run inside
   * them, as the rest of a function: there such a name would be theirs — not the field, or the other variable,
   * that was meant.
   */
  static Name meets(List<JCStatement> statements, List<JCStatement> rest) {
    java.util.Set<Name> declared = new java.util.HashSet<>();
    for (JCStatement statement : statements) if (statement instanceof JCVariableDecl local) declared.add(local.name);
    Name[] met = {null};
    if (!declared.isEmpty()) {
      new TreeScanner() {
        @Override public void visitIdent(JCIdent used) { if (declared.contains(used.name)) met[0] = used.name; }
        @Override public void visitVarDef(JCVariableDecl local) {
          if (declared.contains(local.name)) met[0] = local.name;
          super.visitVarDef(local);
        }
      }.scan(rest);
    }
    return met[0];
  }

  /** What follows these statements can be reached: by what is written, as far as a return and a throw say. */
  static boolean completes(List<JCStatement> statements) {
    return statements.isEmpty() || completes(statements.last());
  }

  static boolean completes(JCStatement statement) {
    if (statement instanceof JCReturn || statement instanceof JCThrow) return false;
    if (statement instanceof JCBlock block) return completes(block.stats);
    if (statement instanceof JCIf branch) {
      return branch.elsepart == null || completes(branch.thenpart) || completes(branch.elsepart);
    }
    if (statement instanceof JCTry attempt) {
      boolean somewhere = completes(attempt.body);
      for (JCTree.JCCatch caught : attempt.catchers) somewhere |= completes(caught.body);
      return somewhere && (attempt.finalizer == null || completes(attempt.finalizer));
    }
    if (statement instanceof JCSwitch chosen) {
      // whole — a default, or patterns, which javac makes whole — and no case goes on past it, nor breaks
      boolean whole = false;
      for (JCCase each : chosen.cases) {
        for (JCTree label : each.labels) {
          whole |= label instanceof JCDefaultCaseLabel || label instanceof JCTree.JCPatternCaseLabel;
        }
      }
      if (!whole) return true;
      for (JCCase each : chosen.cases) {
        List<JCStatement> stats = each.caseKind == CaseTree.CaseKind.RULE && each.body instanceof JCStatement body
            ? statements(body) : each.stats;
        if (breaks(stats)) return true;
        if (each.caseKind == CaseTree.CaseKind.RULE && completes(stats)) return true;
      }
      JCCase last = chosen.cases.last();
      return last.caseKind == CaseTree.CaseKind.STATEMENT && completes(last.stats);
    }
    if (statement instanceof JCWhileLoop loop) return !isTrue(loop.cond) || breaks(statements(loop.body));
    if (statement instanceof JCForLoop loop) {
      return loop.cond != null && !isTrue(loop.cond) || breaks(statements(loop.body));
    }
    return true;
  }

  static boolean isTrue(JCExpression cond) {
    return com.sun.tools.javac.tree.TreeInfo.skipParens(cond) instanceof JCLiteral literal
        && Boolean.TRUE.equals(literal.getValue());
  }

  /** This statement, the last of the method, surely lets it go on past its end. */
  static boolean ends(JCStatement statement) {
    if (statement instanceof JCVariableDecl || statement instanceof JCExpressionStatement
        || statement instanceof JCEnhancedForLoop) return true;
    if (statement instanceof JCBlock block) return block.stats.isEmpty() || ends(block.stats.last());
    if (statement instanceof JCIf branch) {
      return branch.elsepart == null || ends(branch.thenpart) || ends(branch.elsepart);
    }
    return false;
  }

  /** Not what is inside a lambda or a class: their returns are their own. */
  static class OfTheMethod extends TreeScanner {
    @Override public void visitLambda(JCLambda lambda) {}
    @Override public void visitClassDef(JCClassDecl inner) {}
  }

  static List<JCStatement> statements(JCStatement statement) {
    return statement == null ? List.nil() : statement instanceof JCBlock block ? block.stats : List.of(statement);
  }
}
