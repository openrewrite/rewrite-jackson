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
package org.openrewrite.java.jackson.codehaus;

import lombok.Getter;
import org.jspecify.annotations.Nullable;
import org.openrewrite.Cursor;
import org.openrewrite.ExecutionContext;
import org.openrewrite.Preconditions;
import org.openrewrite.Recipe;
import org.openrewrite.TreeVisitor;
import org.openrewrite.java.JavaIsoVisitor;
import org.openrewrite.java.JavaParser;
import org.openrewrite.java.JavaTemplate;
import org.openrewrite.java.search.UsesType;
import org.openrewrite.java.tree.Expression;
import org.openrewrite.java.tree.J;
import org.openrewrite.java.tree.JavaType;
import org.openrewrite.java.tree.TypeTree;
import org.openrewrite.java.tree.TypeUtils;

import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.Set;

public class ReplaceNonTypedScalarSerializerBase extends Recipe {

    private static final String NON_TYPED = "org.codehaus.jackson.map.ser.std.NonTypedScalarSerializerBase";

    @Getter
    final String displayName = "Keep the serializers of Jackson 1's `NonTypedScalarSerializerBase` from writing type information";

    @Getter
    final String description = "Jackson 2 deprecated `NonTypedScalarSerializerBase`, whose only difference from " +
                               "`StdScalarSerializer` is that it never writes type information. Gives each subclass of " +
                               "Jackson 1's `NonTypedScalarSerializerBase` the `serializeWithType` override that writes the value " +
                               "without type information, so that it behaves the same once the migration moves it to extend " +
                               "`StdScalarSerializer`.";

    @Override
    public TreeVisitor<?, ExecutionContext> getVisitor() {
        return Preconditions.check(new UsesType<>(NON_TYPED, false), new JavaIsoVisitor<ExecutionContext>() {
            @Override
            public J.ClassDeclaration visitClassDeclaration(J.ClassDeclaration classDecl, ExecutionContext ctx) {
                J.ClassDeclaration c = super.visitClassDeclaration(classDecl, ctx);
                if (c.getExtends() != null && TypeUtils.isOfClassType(c.getExtends().getType(), NON_TYPED)) {
                    J.Block body = addSerializeWithType(c.getBody(), c.getExtends(), ctx);
                    c = c.withBody(body);
                }
                return c;
            }

            @Override
            public J.NewClass visitNewClass(J.NewClass newClass, ExecutionContext ctx) {
                J.NewClass n = super.visitNewClass(newClass, ctx);
                if (n.getBody() != null && n.getClazz() != null && TypeUtils.isOfClassType(n.getClazz().getType(), NON_TYPED)) {
                    n = n.withBody(addSerializeWithType(n.getBody(), n.getClazz(), ctx));
                }
                return n;
            }

            private J.Block addSerializeWithType(J.Block body, TypeTree supertype, ExecutionContext ctx) {
                String valueType = "Object";
                if (supertype instanceof J.ParameterizedType && ((J.ParameterizedType) supertype).getTypeParameters() != null &&
                    ((J.ParameterizedType) supertype).getTypeParameters().size() == 1) {
                    valueType = ((J.ParameterizedType) supertype).getTypeParameters().get(0).printTrimmed(getCursor());
                }
                maybeAddImport("org.codehaus.jackson.JsonGenerator");
                maybeAddImport("org.codehaus.jackson.map.SerializerProvider");
                maybeAddImport("org.codehaus.jackson.map.TypeSerializer");
                maybeAddImport("java.io.IOException");
                Set<String> imports = new LinkedHashSet<>(Arrays.asList("org.codehaus.jackson.JsonGenerator",
                        "org.codehaus.jackson.map.SerializerProvider", "org.codehaus.jackson.map.TypeSerializer", "java.io.IOException"));
                if (supertype instanceof J.ParameterizedType && ((J.ParameterizedType) supertype).getTypeParameters() != null) {
                    for (Expression typeArgument : ((J.ParameterizedType) supertype).getTypeParameters()) {
                        addClassNames(typeArgument.getType(), imports);
                    }
                }
                J.Block b = JavaTemplate.builder(
                                "@Override\n" +
                                "public void serializeWithType(" + valueType + " value, JsonGenerator jgen, SerializerProvider provider, TypeSerializer typeSer) throws IOException {\n" +
                                "    serialize(value, jgen, provider);\n" +
                                "}")
                        .contextSensitive()
                        .javaParser(JavaParser.fromJavaVersion().classpathFromResources(ctx, "jackson-core-asl", "jackson-mapper-asl"))
                        .imports(imports.toArray(new String[0]))
                        .build()
                        .apply(new Cursor(getCursor(), body), body.getCoordinates().lastStatement());
                return b;
            }
        });
    }

    /**
     * Adds the names of the classes a type argument names, for the template to import, since the value parameter it
     * declares has the type argument's type.
     */
    private static void addClassNames(@Nullable JavaType type, Set<String> names) {
        if (type instanceof JavaType.Parameterized) {
            for (JavaType typeParameter : ((JavaType.Parameterized) type).getTypeParameters()) {
                addClassNames(typeParameter, names);
            }
        }
        if (type instanceof JavaType.Array) {
            addClassNames(((JavaType.Array) type).getElemType(), names);
        } else if (type instanceof JavaType.GenericTypeVariable) {
            for (JavaType bound : ((JavaType.GenericTypeVariable) type).getBounds()) {
                addClassNames(bound, names);
            }
        } else {
            JavaType.FullyQualified fq = TypeUtils.asFullyQualified(type);
            // The template needs no import of a class of java.lang or of the default package
            if (fq != null && !fq.getPackageName().isEmpty() && !"java.lang".equals(fq.getPackageName())) {
                names.add(fq.getFullyQualifiedName().replace('$', '.'));
            }
        }
    }
}
