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
import org.openrewrite.java.AnnotationMatcher;
import org.openrewrite.java.JavaParser;
import org.openrewrite.java.JavaTemplate;
import org.openrewrite.java.JavaVisitor;
import org.openrewrite.java.search.UsesType;
import org.openrewrite.java.tree.J;
import org.openrewrite.java.tree.Space;
import org.openrewrite.java.tree.Statement;

import java.util.Comparator;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

public class JsonIncludeAnnotation extends Recipe {
    private static final String ORG_CODEHAUS_JACKSON_MAP_ANNOTATE_JSON_SERIALIZE = "org.codehaus.jackson.map.annotate.JsonSerialize";
    private static final String COM_FASTERXML_JACKSON_ANNOTATION_JSON_INCLUDE = "com.fasterxml.jackson.annotation.JsonInclude";
    private static final AnnotationMatcher JSON_SERIALIZE_MATCHER = new AnnotationMatcher("@" + ORG_CODEHAUS_JACKSON_MAP_ANNOTATE_JSON_SERIALIZE, false);
    private static final AnnotationMatcher JSON_INCLUDE_MATCHER = new AnnotationMatcher("@" + COM_FASTERXML_JACKSON_ANNOTATION_JSON_INCLUDE, false);

    @Getter
    final String displayName = "Migrate to Jackson `@JsonInclude`";

    @Getter
    final String description = "Move Codehaus' `@JsonSerialize.include` argument to FasterXMLs `@JsonInclude` annotation.";

    @Override
    public TreeVisitor<?, ExecutionContext> getVisitor() {
        return Preconditions.check(
                new UsesType<>(ORG_CODEHAUS_JACKSON_MAP_ANNOTATE_JSON_SERIALIZE, false),
                new IntroduceJsonIncludeVisitor());
    }

    private static class IntroduceJsonIncludeVisitor extends JavaVisitor<ExecutionContext> {
        @Override
        public J visitClassDeclaration(J.ClassDeclaration decl, ExecutionContext ctx) {
            J.ClassDeclaration cd = (J.ClassDeclaration) super.visitClassDeclaration(decl, ctx);

            // Loop over annotations and extract the include argument from the old JsonSerialize annotation
            AtomicReference<String> includeArgument = new AtomicReference<>();
            cd = cd.withLeadingAnnotations(ListUtils.map(cd.getLeadingAnnotations(),
                    ann -> mapAnnotation(ann, includeArgument, false)));

            // Skip the add if a @JsonInclude sibling is already present (any value).
            // Same-value siblings would produce a duplicate non-@Repeatable annotation (compile error);
            // different-value siblings are user-authored, so defer to them rather than overwrite.
            if (includeArgument.get() != null && !hasJsonIncludeSibling(cd.getLeadingAnnotations())) {
                List<J.Annotation> siblings = cd.getLeadingAnnotations();
                cd = JavaTemplate.builder("@JsonInclude(value = JsonInclude.Include." + includeArgument.get() + ")")
                        .imports(COM_FASTERXML_JACKSON_ANNOTATION_JSON_INCLUDE)
                        .javaParser(JavaParser.fromJavaVersion().classpathFromResources(ctx, "jackson-annotations"))
                        .build()
                        .apply(updateCursor(cd), cd.getCoordinates().addAnnotation(Comparator.comparing(J.Annotation::getSimpleName)));
                cd = cd.withLeadingAnnotations(keepFormatting(siblings, cd.getLeadingAnnotations()));
                maybeAddImport(COM_FASTERXML_JACKSON_ANNOTATION_JSON_INCLUDE);
            }

            return cd;
        }

        @Override
        public J visitMethodDeclaration(J.MethodDeclaration decl, ExecutionContext ctx) {
            J.MethodDeclaration md = (J.MethodDeclaration) super.visitMethodDeclaration(decl, ctx);

            // Loop over annotations and extract the include argument from the old JsonSerialize annotation
            AtomicReference<String> includeArgument = new AtomicReference<>();
            boolean keepAsProperty = !md.hasModifier(J.Modifier.Type.Public);
            md = md.withLeadingAnnotations(ListUtils.map(md.getLeadingAnnotations(),
                    ann -> mapAnnotation(ann, includeArgument, keepAsProperty)));

            if (includeArgument.get() != null && !hasJsonIncludeSibling(md.getLeadingAnnotations())) {
                List<J.Annotation> siblings = md.getLeadingAnnotations();
                md = JavaTemplate.builder("@JsonInclude(value = JsonInclude.Include." + includeArgument.get() + ")")
                        .imports(COM_FASTERXML_JACKSON_ANNOTATION_JSON_INCLUDE)
                        .javaParser(JavaParser.fromJavaVersion().classpathFromResources(ctx, "jackson-annotations"))
                        .build()
                        .apply(updateCursor(md), md.getCoordinates().addAnnotation(Comparator.comparing(J.Annotation::getSimpleName)));
                md = md.withLeadingAnnotations(keepFormatting(siblings, md.getLeadingAnnotations()));
                maybeAddImport(COM_FASTERXML_JACKSON_ANNOTATION_JSON_INCLUDE);
            }

            return md;
        }

        @Override
        public J visitVariableDeclarations(J.VariableDeclarations decl, ExecutionContext ctx) {
            J.VariableDeclarations vd = (J.VariableDeclarations) super.visitVariableDeclarations(decl, ctx);

            // Loop over annotations and extract the include argument from the old JsonSerialize annotation
            AtomicReference<String> includeArgument = new AtomicReference<>();
            boolean keepAsProperty = isFieldWithoutPublicAccessor(vd);
            vd = vd.withLeadingAnnotations(ListUtils.map(vd.getLeadingAnnotations(),
                    ann -> mapAnnotation(ann, includeArgument, keepAsProperty)));

            if (includeArgument.get() != null && !hasJsonIncludeSibling(vd.getLeadingAnnotations())) {
                List<J.Annotation> siblings = vd.getLeadingAnnotations();
                vd = JavaTemplate.builder("@JsonInclude(value = JsonInclude.Include." + includeArgument.get() + ")")
                        .imports(COM_FASTERXML_JACKSON_ANNOTATION_JSON_INCLUDE)
                        .javaParser(JavaParser.fromJavaVersion().classpathFromResources(ctx, "jackson-annotations"))
                        .build()
                        .apply(updateCursor(vd), vd.getCoordinates().addAnnotation(Comparator.comparing(J.Annotation::getSimpleName)));
                vd = vd.withLeadingAnnotations(keepFormatting(siblings, vd.getLeadingAnnotations()));
                maybeAddImport(COM_FASTERXML_JACKSON_ANNOTATION_JSON_INCLUDE);
            }
            return vd;
        }

        /**
         * Adding an annotation formats the others, such as the array of a {@code @JsonPropertyOrder}, so each keeps
         * the form it had.
         */
        private static List<J.Annotation> keepFormatting(List<J.Annotation> before, List<J.Annotation> after) {
            return ListUtils.map(after, annotation -> {
                for (J.Annotation original : before) {
                    if (original.getId().equals(annotation.getId())) {
                        return original.withPrefix(annotation.getPrefix());
                    }
                }
                return annotation;
            });
        }

        private static boolean hasJsonIncludeSibling(List<J.Annotation> annotations) {
            for (J.Annotation ann : annotations) {
                if (JSON_INCLUDE_MATCHER.matches(ann)) {
                    return true;
                }
            }
            return false;
        }

        /**
         * Jackson 2 detects only public fields and getters, unless an annotation such as {@code @JsonSerialize} marks
         * the member. {@code @JsonInclude} doesn't, so a non-public field without a public getter keeps the bare
         * {@code @JsonSerialize} to stay in the JSON.
         */
        private boolean isFieldWithoutPublicAccessor(J.VariableDeclarations vd) {
            if (vd.hasModifier(J.Modifier.Type.Public) || vd.hasModifier(J.Modifier.Type.Static) ||
                    !(getCursor().getParentTreeCursor().getValue() instanceof J.Block) ||
                    !(getCursor().getParentTreeCursor().getParentTreeCursor().getValue() instanceof J.ClassDeclaration)) {
                return false;
            }
            J.ClassDeclaration cd = getCursor().getParentTreeCursor().getParentTreeCursor().getValue();
            for (J.VariableDeclarations.NamedVariable variable : vd.getVariables()) {
                String name = variable.getSimpleName();
                String capitalized = name.isEmpty() ? name : Character.toUpperCase(name.charAt(0)) + name.substring(1);
                boolean hasGetter = false;
                for (Statement statement : cd.getBody().getStatements()) {
                    if (statement instanceof J.MethodDeclaration) {
                        J.MethodDeclaration m = (J.MethodDeclaration) statement;
                        if (m.hasModifier(J.Modifier.Type.Public) &&
                                (m.getSimpleName().equals("get" + capitalized) || m.getSimpleName().equals("is" + capitalized)) &&
                                m.getParameters().stream().allMatch(p -> p instanceof J.Empty)) {
                            hasGetter = true;
                        }
                    }
                }
                if (!hasGetter) {
                    return true;
                }
            }
            return false;
        }

        private J.@Nullable Annotation mapAnnotation(J.Annotation ann, AtomicReference<String> includeArgument, boolean keepAsProperty) {
            if (!JSON_SERIALIZE_MATCHER.matches(ann)) {
                maybeRemoveImport(ORG_CODEHAUS_JACKSON_MAP_ANNOTATE_JSON_SERIALIZE);
                return ann;
            }

            // Without arguments it makes the member a property, as Jackson 2's @JsonSerialize does, so it stays
            if (ann.getArguments() == null || ann.getArguments().stream().allMatch(arg -> arg instanceof J.Empty)) {
                return ann;
            }

            Space firstPrefix = ann.getArguments().get(0).getPrefix();
            // Strip out the include argument from the old JsonSerialize annotation
            ann = ann.withArguments(ListUtils.map(ann.getArguments(), arg -> {
                J.Assignment assignment = (J.Assignment) arg;
                J.Identifier variable = (J.Identifier) assignment.getVariable();
                if (!"include".equals(variable.getSimpleName())) {
                    return arg;
                }

                // Extract the include argument value as String for the new JsonInclude annotation
                J right = assignment.getAssignment();
                if (right instanceof J.FieldAccess) {
                    includeArgument.set(((J.FieldAccess) right).getName().getSimpleName());
                } else if (right instanceof J.Identifier) {
                    includeArgument.set(((J.Identifier) right).getSimpleName());
                }

                maybeRemoveImport(ORG_CODEHAUS_JACKSON_MAP_ANNOTATE_JSON_SERIALIZE + ".Inclusion");
                maybeRemoveImport(ORG_CODEHAUS_JACKSON_MAP_ANNOTATE_JSON_SERIALIZE + ".Inclusion." + includeArgument.get());
                return null;
            }));

            // The argument that now comes first takes the place of the one removed before it
            ann = ann.withArguments(ListUtils.mapFirst(ann.getArguments(), arg -> arg.withPrefix(firstPrefix)));

            // If arguments are now empty remove the entire annotation, unless it is what makes the member a property
            if (ann.getArguments() == null || ann.getArguments().isEmpty()) {
                if (keepAsProperty) {
                    return ann.withArguments(null);
                }
                maybeRemoveImport(ORG_CODEHAUS_JACKSON_MAP_ANNOTATE_JSON_SERIALIZE);
                return null;
            }

            return ann;
        }
    }
}
