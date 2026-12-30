/*
 * Copyright 2026 the original author or authors.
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
package org.openrewrite.java.jackson;

import lombok.Getter;
import org.openrewrite.*;
import org.openrewrite.internal.ListUtils;
import org.openrewrite.java.JavaIsoVisitor;
import org.openrewrite.java.JavaTemplate;
import org.openrewrite.java.search.UsesMethod;
import org.openrewrite.java.tree.*;

import java.util.Set;

import static java.util.Collections.singleton;
import static org.openrewrite.java.jackson.JacksonMappers.*;

public class KeepParameterNamesDetection extends Recipe {

    private static final String MAPPER_FEATURE = "com.fasterxml.jackson.databind.MapperFeature";
    private static final String DETECT_PARAMETER_NAMES = "DETECT_PARAMETER_NAMES";

    @Getter
    final String displayName = "Keep detecting constructor parameter names with the Jackson 2 defaults";

    @Getter
    final String description = "Jackson 3 builds in what `ParameterNamesModule` did, as `MapperFeature.DETECT_PARAMETER_NAMES`, but its " +
            "Jackson 2 defaults disable that feature. This recipe enables it where a mapper created in the same file, such as " +
            "`new ObjectMapper()` or `JsonMapper.builder()`, registers that module, so classes are still created through their " +
            "constructors. The feature only exists in Jackson 3, so the code compiles once it is migrated. Only Java sources are changed.";

    @Getter
    final Set<String> tags = singleton("jackson-3");

    @Override
    public TreeVisitor<?, ExecutionContext> getVisitor() {
        return Preconditions.check(Preconditions.or(new UsesMethod<>(REGISTER_MODULE), new UsesMethod<>(ADD_MODULE)), new JavaIsoVisitor<ExecutionContext>() {
            @Override
            public boolean isAcceptable(SourceFile sourceFile, ExecutionContext ctx) {
                // `UseJackson2Defaults` only disables the feature in Java sources
                return sourceFile instanceof J.CompilationUnit;
            }

            @Override
            public J.MethodInvocation visitMethodInvocation(J.MethodInvocation method, ExecutionContext ctx) {
                J.MethodInvocation m = super.visitMethodInvocation(method, ctx);
                if (!REGISTER_MODULE.matches(method) && !ADD_MODULE.matches(method) ||
                    method.getSelect() == null || !isCreatedHere(rootOf(method.getSelect()), getCursor()) ||
                    method.getArguments().stream().noneMatch(arg -> TypeUtils.isOfClassType(arg.getType(), PARAMETER_NAMES_MODULE)) ||
                    isFollowedByEnable()) {
                    return m;
                }
                String receiver = ADD_MODULE.matches(method) ? MAPPER_BUILDER : OBJECT_MAPPER;
                maybeAddImport(MAPPER_FEATURE);
                // Jackson 2 lacks the feature, so the template enables another one that is then renamed
                J.MethodInvocation enabled = JavaTemplate.builder("#{any(" + receiver + ")}.enable(MapperFeature.USE_ANNOTATIONS)")
                        .imports(MAPPER_FEATURE)
                        .javaParser(templateParser(receiver, false, ctx))
                        .build()
                        .apply(getCursor(), m.getCoordinates().replace(), m);
                enabled = enabled.withArguments(ListUtils.map(enabled.getArguments(), arg -> {
                    J.FieldAccess feature = (J.FieldAccess) arg;
                    J.Identifier name = feature.getName();
                    return feature.withName(name.withSimpleName(DETECT_PARAMETER_NAMES)
                            .withFieldType(name.getFieldType() == null ? null : name.getFieldType().withName(DETECT_PARAMETER_NAMES)));
                }));
                // Keep the registration as it was, and in a chain spread over several lines put `enable` on a line of its own
                JRightPadded<Expression> select = enabled.getPadding().getSelect();
                return enabled.getPadding().withSelect(select
                        .withElement(m.withPrefix(select.getElement().getPrefix()))
                        .withAfter(m.getPadding().getSelect().getAfter()));
            }

            private boolean isFollowedByEnable() {
                Object parent = getCursor().getParentTreeCursor().getValue();
                return parent instanceof J.MethodInvocation && "enable".equals(((J.MethodInvocation) parent).getSimpleName()) &&
                       ((J.MethodInvocation) parent).getArguments().stream()
                               .map(JacksonMappers::variableName)
                               .anyMatch(feature -> feature != null && DETECT_PARAMETER_NAMES.equals(feature.getSimpleName()));
            }
        });
    }
}
