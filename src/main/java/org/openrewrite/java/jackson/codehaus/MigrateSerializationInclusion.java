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
import org.openrewrite.java.JavaIsoVisitor;
import org.openrewrite.java.JavaParser;
import org.openrewrite.java.JavaTemplate;
import org.openrewrite.java.MethodMatcher;
import org.openrewrite.java.search.SemanticallyEqual;
import org.openrewrite.java.search.UsesMethod;
import org.openrewrite.java.tree.Expression;
import org.openrewrite.java.tree.J;
import org.openrewrite.marker.SearchResult;

/**
 * Jackson 2's {@code SerializationConfig} has neither {@code withSerializationInclusion(Inclusion)} nor
 * {@code setSerializationInclusion(Inclusion)}, so once the types move, a Jackson 1 call to either no longer compiles.
 * Where the call configures a mapper's own serialization config, it becomes
 * {@code mapper.setSerializationInclusion(inclusion)}, which Jackson 1 and Jackson 2 both have. A
 * {@code withSerializationInclusion} statement whose result is discarded did nothing in Jackson 1, since it returns a
 * new config, so it is removed rather than turned into a setting that would change what the mapper writes. Runs before
 * the types move to Jackson 2, while the calls still resolve to the Jackson 1 types.
 */
public class MigrateSerializationInclusion extends Recipe {

    private static final String SERIALIZATION_CONFIG = "org.codehaus.jackson.map.SerializationConfig";
    private static final String OBJECT_MAPPER = "org.codehaus.jackson.map.ObjectMapper";

    private static final MethodMatcher WITH_INCLUSION = new MethodMatcher(SERIALIZATION_CONFIG + " withSerializationInclusion(..)");
    private static final MethodMatcher SET_INCLUSION = new MethodMatcher(SERIALIZATION_CONFIG + " setSerializationInclusion(..)");
    private static final MethodMatcher GET_CONFIG = new MethodMatcher(OBJECT_MAPPER + " getSerializationConfig()", true);
    private static final MethodMatcher SET_CONFIG = new MethodMatcher(OBJECT_MAPPER + " setSerializationConfig(..)", true);

    @Getter
    final String displayName = "Migrate Jackson Codehaus (legacy) serialization inclusion on `SerializationConfig`";

    @Getter
    final String description = "Jackson 2's `SerializationConfig` has no `withSerializationInclusion` or " +
                               "`setSerializationInclusion`. Rewrites `mapper.getSerializationConfig().setSerializationInclusion(x);` " +
                               "as a statement, and " +
                               "`mapper.setSerializationConfig(mapper.getSerializationConfig().withSerializationInclusion(x))`, " +
                               "to `mapper.setSerializationInclusion(x)`. Removes a `withSerializationInclusion(x);` statement " +
                               "whose result is discarded: it returned a new config that was thrown away, so it did nothing, " +
                               "and the mapper keeps behaving as before. " +
                               "Marks every other call, where `ObjectMapper.setSerializationInclusion` or " +
                               "`ObjectMapper.setDefaultPropertyInclusion(JsonInclude.Value)` takes its place.";

    @Override
    public TreeVisitor<?, ExecutionContext> getVisitor() {
        return Preconditions.check(
                Preconditions.or(
                        new UsesMethod<>(WITH_INCLUSION),
                        new UsesMethod<>(SET_INCLUSION)),
                new JavaIsoVisitor<ExecutionContext>() {
                    @Override
                    public J.@Nullable MethodInvocation visitMethodInvocation(J.MethodInvocation method, ExecutionContext ctx) {
                        J.MethodInvocation m = super.visitMethodInvocation(method, ctx);
                        Expression mapper = null;
                        Expression inclusion = null;
                        boolean statement = getCursor().getParentTreeCursor().getValue() instanceof J.Block;
                        if (WITH_INCLUSION.matches(m) && statement) {
                            if (hasNoSideEffects(m.getSelect()) && hasNoSideEffects(m.getArguments().get(0))) {
                                // Its result was discarded, so in Jackson 1 it did nothing
                                maybeRemoveImport("org.codehaus.jackson.map.annotate.JsonSerialize");
                                maybeRemoveImport("org.codehaus.jackson.map.annotate.JsonSerialize.Inclusion");
                                return null;
                            }
                        } else if (SET_INCLUSION.matches(m) && statement) {
                            mapper = mapperOf(m.getSelect());
                            inclusion = m.getArguments().get(0);
                        } else if (SET_CONFIG.matches(m) && m.getSelect() != null &&
                                   m.getArguments().get(0) instanceof J.MethodInvocation &&
                                   WITH_INCLUSION.matches((J.MethodInvocation) m.getArguments().get(0))) {
                            J.MethodInvocation with = (J.MethodInvocation) m.getArguments().get(0);
                            Expression configOf = mapperOf(with.getSelect());
                            if (configOf != null && SemanticallyEqual.areEqual(configOf, m.getSelect())) {
                                mapper = m.getSelect();
                                inclusion = with.getArguments().get(0);
                            }
                        }
                        if (mapper != null && inclusion != null) {
                            return JavaTemplate.builder("#{any(" + OBJECT_MAPPER + ")}.setSerializationInclusion(#{any(org.codehaus.jackson.map.annotate.JsonSerialize.Inclusion)})")
                                    .javaParser(JavaParser.fromJavaVersion().classpathFromResources(ctx, "jackson-core-asl", "jackson-mapper-asl"))
                                    .build()
                                    .apply(getCursor(), m.getCoordinates().replace(), mapper, inclusion);
                        }
                        if ((WITH_INCLUSION.matches(m) || SET_INCLUSION.matches(m)) && !isArgumentOfRewrittenSetConfig()) {
                            return SearchResult.found(m, "Jackson 2's SerializationConfig has no " + m.getSimpleName() +
                                                         ": call ObjectMapper.setSerializationInclusion(JsonInclude.Include) " +
                                                         "on the mapper, or ObjectMapper.setDefaultPropertyInclusion(JsonInclude.Value)");
                        }
                        return m;
                    }

                    /**
                     * Whether this call is the argument of a {@code setSerializationConfig} call that is rewritten as
                     * a whole on the way back up.
                     */
                    private boolean isArgumentOfRewrittenSetConfig() {
                        Object parent = getCursor().getParentTreeCursor().getValue();
                        if (!(parent instanceof J.MethodInvocation) || !SET_CONFIG.matches((J.MethodInvocation) parent)) {
                            return false;
                        }
                        J.MethodInvocation setConfig = (J.MethodInvocation) parent;
                        J.MethodInvocation with = getCursor().getValue();
                        Expression configOf = mapperOf(with.getSelect());
                        return setConfig.getSelect() != null && configOf != null &&
                               SemanticallyEqual.areEqual(configOf, setConfig.getSelect());
                    }

                    /**
                     * Whether evaluating the expression has no effect beyond giving its value, so that removing it
                     * changes nothing.
                     */
                    private boolean hasNoSideEffects(@Nullable Expression expression) {
                        if (expression == null || expression instanceof J.Identifier || expression instanceof J.Literal) {
                            return true;
                        }
                        if (expression instanceof J.FieldAccess) {
                            return hasNoSideEffects(((J.FieldAccess) expression).getTarget());
                        }
                        if (expression instanceof J.MethodInvocation && GET_CONFIG.matches((J.MethodInvocation) expression)) {
                            return hasNoSideEffects(((J.MethodInvocation) expression).getSelect());
                        }
                        return false;
                    }

                    private @Nullable Expression mapperOf(@Nullable Expression config) {
                        if (config instanceof J.MethodInvocation && GET_CONFIG.matches((J.MethodInvocation) config)) {
                            return ((J.MethodInvocation) config).getSelect();
                        }
                        return null;
                    }
                });
    }
}
