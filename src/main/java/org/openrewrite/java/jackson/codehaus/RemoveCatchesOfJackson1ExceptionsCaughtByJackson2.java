/*
 * Copyright 2025 the original author or authors.
 * <p>
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 * <p>
 * https://www.apache.org/licenses/LICENSE-2.0
 * <p>
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package org.openrewrite.java.jackson.codehaus;

import lombok.Getter;
import org.jspecify.annotations.Nullable;
import org.openrewrite.ExecutionContext;
import org.openrewrite.Preconditions;
import org.openrewrite.Recipe;
import org.openrewrite.TreeVisitor;
import org.openrewrite.internal.ListUtils;
import org.openrewrite.java.JavaIsoVisitor;
import org.openrewrite.java.search.UsesType;
import org.openrewrite.java.tree.*;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Code that already uses some of Jackson 2 can catch a Jackson 2 exception and then a Jackson 1 one, such as
 * {@code catch (com.fasterxml.jackson.core.JsonProcessingException e)} followed by
 * {@code catch (org.codehaus.jackson.map.JsonMappingException e)}. Once the Jackson 1 type moves to Jackson 2, the
 * later catch is of a subtype of the earlier one, which doesn't compile. Removes such a catch, or such an alternative of
 * a multi-catch, while the types are still Jackson 1. Runs before the types move.
 */
public class RemoveCatchesOfJackson1ExceptionsCaughtByJackson2 extends Recipe {

    @Getter
    final String displayName = "Remove catches of Jackson Codehaus (legacy) exceptions that an earlier Jackson 2 catch covers";

    @Getter
    final String description = "Removes a `catch` of a Jackson 1 exception, or that alternative of a multi-catch, where " +
                               "an earlier `catch` of the same `try`, or another alternative of the same multi-catch, " +
                               "names a Jackson 2 exception whose Jackson 1 counterpart is that exception or one of its " +
                               "supertypes. Once the migration moves the Jackson 1 exception, the compiler rejects such a " +
                               "catch as already caught.";

    @Override
    public TreeVisitor<?, ExecutionContext> getVisitor() {
        return Preconditions.check(new UsesType<>("org.codehaus.jackson..*", false), new JavaIsoVisitor<ExecutionContext>() {
            @Override
            public J.Try visitTry(J.Try tryable, ExecutionContext ctx) {
                J.Try t = super.visitTry(tryable, ctx);
                List<JavaType> earlier = new ArrayList<>();
                J.Try result = t.withCatches(ListUtils.map(t.getCatches(), c -> {
                    TypeTree caught = c.getParameter().getTree().getTypeExpression();
                    List<JavaType> types = caughtTypes(caught);
                    if (caught instanceof J.MultiCatch) {
                        J.MultiCatch multi = (J.MultiCatch) caught;
                        List<NameTree> alternatives = multi.getAlternatives();
                        List<NameTree> kept = ListUtils.map(alternatives, a ->
                                isCovered(a.getType(), earlier, others(types, a.getType())) ? null : a);
                        earlier.addAll(types);
                        if (kept.isEmpty()) {
                            return null;
                        }
                        if (kept.size() == alternatives.size()) {
                            return c;
                        }
                        removeImports(alternatives, kept);
                        TypeTree replacement = kept.size() == 1 ?
                                kept.get(0).withPrefix(multi.getPrefix()) :
                                multi.getPadding().withAlternatives(keepPadding(multi, kept));
                        return c.withParameter(c.getParameter().withTree(
                                c.getParameter().getTree().withTypeExpression(replacement)));
                    }
                    boolean covered = isCovered(caught == null ? null : caught.getType(), earlier, new ArrayList<>());
                    earlier.addAll(types);
                    if (covered && caught != null) {
                        removeImport(caught.getType());
                        return null;
                    }
                    return c;
                }));
                if (result.getCatches().isEmpty() && result.getFinally() == null) {
                    // Every catch was covered and removed, which leaves the try invalid; keep it as it was
                    return t;
                }
                return result;
            }

            private void removeImports(List<NameTree> alternatives, List<NameTree> kept) {
                for (NameTree a : alternatives) {
                    if (!kept.contains(a)) {
                        removeImport(a.getType());
                    }
                }
            }

            private void removeImport(@Nullable JavaType type) {
                JavaType.FullyQualified fq = TypeUtils.asFullyQualified(type);
                if (fq != null) {
                    maybeRemoveImport(fq.getFullyQualifiedName());
                }
            }
        });
    }

    private static List<JRightPadded<NameTree>> keepPadding(J.MultiCatch multi, List<NameTree> kept) {
        List<JRightPadded<NameTree>> padded = new ArrayList<>();
        for (JRightPadded<NameTree> alternative : multi.getPadding().getAlternatives()) {
            if (kept.contains(alternative.getElement())) {
                padded.add(alternative);
            }
        }
        if (!padded.isEmpty()) {
            JRightPadded<NameTree> first = padded.get(0);
            padded.set(0, first.withElement(first.getElement().withPrefix(
                    multi.getPadding().getAlternatives().get(0).getElement().getPrefix())));
            JRightPadded<NameTree> last = padded.get(padded.size() - 1);
            padded.set(padded.size() - 1, last.withAfter(
                    multi.getPadding().getAlternatives().get(multi.getAlternatives().size() - 1).getAfter()));
        }
        return padded;
    }

    private static List<JavaType> caughtTypes(@Nullable TypeTree caught) {
        List<JavaType> types = new ArrayList<>();
        if (caught instanceof J.MultiCatch) {
            for (NameTree alternative : ((J.MultiCatch) caught).getAlternatives()) {
                if (alternative.getType() != null) {
                    types.add(alternative.getType());
                }
            }
        } else if (caught != null && caught.getType() != null) {
            types.add(caught.getType());
        }
        return types;
    }

    private static List<JavaType> others(List<JavaType> types, @Nullable JavaType type) {
        List<JavaType> others = new ArrayList<>(types);
        others.remove(type);
        return others;
    }

    /**
     * Whether the Jackson 1 exception will be a subtype of, or the same as, one of the Jackson 2 exceptions caught
     * before it or beside it once it moves to Jackson 2.
     */
    private static boolean isCovered(@Nullable JavaType type, List<JavaType> earlier, List<JavaType> beside) {
        JavaType.FullyQualified jackson1 = TypeUtils.asFullyQualified(type);
        if (jackson1 == null || !jackson1.getFullyQualifiedName().startsWith("org.codehaus.jackson.")) {
            return false;
        }
        List<JavaType> covering = new ArrayList<>(earlier);
        covering.addAll(beside);
        for (JavaType c : covering) {
            JavaType.FullyQualified jackson2 = TypeUtils.asFullyQualified(c);
            if (jackson2 == null || !jackson2.getFullyQualifiedName().startsWith("com.fasterxml.jackson.")) {
                continue;
            }
            for (Map.Entry<String, String> counterpart : Jackson2Counterparts.types().entrySet()) {
                if (counterpart.getValue().replace('$', '.').equals(jackson2.getFullyQualifiedName().replace('$', '.')) &&
                    TypeUtils.isAssignableTo(counterpart.getKey().replace('$', '.'), jackson1)) {
                    return true;
                }
            }
        }
        return false;
    }
}
