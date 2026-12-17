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
import org.openrewrite.ExecutionContext;
import org.openrewrite.Preconditions;
import org.openrewrite.Recipe;
import org.openrewrite.TreeVisitor;
import org.openrewrite.java.JavaIsoVisitor;
import org.openrewrite.java.MethodMatcher;
import org.openrewrite.java.search.UsesType;
import org.openrewrite.java.tree.J;
import org.openrewrite.java.tree.JavaType;
import org.openrewrite.java.tree.TypeUtils;
import org.openrewrite.marker.SearchResult;

import java.util.HashMap;
import java.util.Map;

import static org.openrewrite.java.jackson.codehaus.ReplaceBeanPropertyFilter.BEAN_PROPERTY_FILTER;

public class FindJackson1TypesDeprecatedInJackson2 extends Recipe {

    private static final String JSON_SCHEMA = "Jackson 2 deprecated its JSON Schema support in com.fasterxml.jackson.databind.jsonschema, " +
                                              "along with ObjectMapper.generateJsonSchema and the getSchema methods of its serializers: " +
                                              "generate the schema with com.fasterxml.jackson.module.jsonSchema.JsonSchemaGenerator of " +
                                              "jackson-module-jsonSchema, which reads each serializer's acceptJsonFormatVisitor, and check " +
                                              "what reads the schema, since it writes a different one";

    private static final String KEY_SERIALIZER = "Jackson 2 deprecated StdKeySerializer, and its counterpart writes each key with " +
                                                 "toString(), also a Date, which this one wrote in the mapper's date format: leave the " +
                                                 "key serializer to Jackson 2, which picks one for each key type, or write a " +
                                                 "com.fasterxml.jackson.databind.JsonSerializer of your own";

    private static final Map<String, String> ADVICE = new HashMap<>();

    static {
        ADVICE.put("org.codehaus.jackson.schema.JsonSchema", JSON_SCHEMA);
        ADVICE.put("org.codehaus.jackson.schema.JsonSerializableSchema", JSON_SCHEMA);
        ADVICE.put("org.codehaus.jackson.schema.SchemaAware", JSON_SCHEMA);
        ADVICE.put("org.codehaus.jackson.map.ser.StdKeySerializer", KEY_SERIALIZER);
        ADVICE.put("org.codehaus.jackson.map.ser.std.StdKeySerializer", KEY_SERIALIZER);
        ADVICE.put("org.codehaus.jackson.map.util.ISO8601Utils",
                "Jackson 2 deprecated ISO8601Utils: format the date with java.time, as date.toInstant().toString() " +
                "does in UTC, and parse it with com.fasterxml.jackson.databind.util.StdDateFormat or java.time, which " +
                "throw other exceptions than the IllegalArgumentException of ISO8601Utils.parse");
        ADVICE.put(BEAN_PROPERTY_FILTER,
                "Jackson 2 deprecated BeanPropertyFilter: extend com.fasterxml.jackson.databind.ser.impl.SimpleBeanPropertyFilter " +
                "and override its serializeAsField(Object, JsonGenerator, SerializerProvider, PropertyWriter) instead");
    }

    private static final MethodMatcher GENERATE_JSON_SCHEMA = new MethodMatcher("org.codehaus.jackson.map.ObjectMapper generateJsonSchema(..)", true);
    private static final MethodMatcher GET_SCHEMA = new MethodMatcher("org.codehaus.jackson.schema.SchemaAware getSchema(..)", true);
    private static final String ISO8601_DATE_FORMAT = "org.codehaus.jackson.map.util.ISO8601DateFormat";

    @Getter
    final String displayName = "Find Jackson 1 types whose Jackson 2 counterparts are deprecated";

    @Getter
    final String description = "Marks each reference to a Jackson 1 type whose Jackson 2 counterpart is deprecated and has " +
                               "no replacement that behaves the same, which the migration to Jackson 2 leaves in place rather " +
                               "than moving the code to a deprecated API: the JSON Schema types, `StdKeySerializer`, the " +
                               "`ISO8601Utils` methods that `ReplaceISO8601UtilsFormat` leaves, and the classes that implement " +
                               "`BeanPropertyFilter`. Also marks each `ISO8601DateFormat` created, which the migration " +
                               "replaces by `StdDateFormat`, since that writes dates in another form.";

    @Override
    public TreeVisitor<?, ExecutionContext> getVisitor() {
        TreeVisitor<?, ExecutionContext> uses = Preconditions.or(
                new UsesType<>("org.codehaus.jackson.schema.*", false),
                new UsesType<>("org.codehaus.jackson.map.ser.StdKeySerializer", false),
                new UsesType<>("org.codehaus.jackson.map.ser.std.StdKeySerializer", false),
                new UsesType<>("org.codehaus.jackson.map.util.ISO8601*", false),
                new UsesType<>(BEAN_PROPERTY_FILTER, false));
        return Preconditions.check(uses, new JavaIsoVisitor<ExecutionContext>() {
            @Override
            public J.Import visitImport(J.Import _import, ExecutionContext ctx) {
                return _import;
            }

            @Override
            public J.Package visitPackage(J.Package pkg, ExecutionContext ctx) {
                return pkg;
            }

            @Override
            public J.MethodInvocation visitMethodInvocation(J.MethodInvocation method, ExecutionContext ctx) {
                J.MethodInvocation m = super.visitMethodInvocation(method, ctx);
                if (GENERATE_JSON_SCHEMA.matches(m)) {
                    return SearchResult.found(m, JSON_SCHEMA);
                }
                if (m.getSelect() == null && m.getMethodType() != null) {
                    // A statically imported method has no type name to mark
                    String advice = ADVICE.get(m.getMethodType().getDeclaringType().getFullyQualifiedName());
                    if (advice != null) {
                        return SearchResult.found(m, advice);
                    }
                }
                return m;
            }

            @Override
            public J.MethodDeclaration visitMethodDeclaration(J.MethodDeclaration method, ExecutionContext ctx) {
                J.MethodDeclaration m = super.visitMethodDeclaration(method, ctx);
                if (GET_SCHEMA.matches(m.getMethodType()) && !TypeUtils.isOfClassType(m.getMethodType().getDeclaringType(), "org.codehaus.jackson.schema.SchemaAware")) {
                    return m.withName(SearchResult.found(m.getName(), JSON_SCHEMA));
                }
                return m;
            }

            @Override
            public J.NewClass visitNewClass(J.NewClass newClass, ExecutionContext ctx) {
                J.NewClass n = super.visitNewClass(newClass, ctx);
                if (n.getClazz() != null && TypeUtils.isOfClassType(n.getClazz().getType(), ISO8601_DATE_FORMAT)) {
                    return SearchResult.found(n, "The migration replaces ISO8601DateFormat by StdDateFormat, which Jackson 2 " +
                                                 "deprecated it for: StdDateFormat writes milliseconds and a +00:00 offset, as in " +
                                                 "2001-07-04T12:08:56.000+00:00, where ISO8601DateFormat wrote 2001-07-04T12:08:56Z, " +
                                                 "and parses both: check what reads the dates it writes");
                }
                return n;
            }

            @Override
            public J.FieldAccess visitFieldAccess(J.FieldAccess fieldAccess, ExecutionContext ctx) {
                String advice = advice(fieldAccess.getType(), fieldAccess.getSimpleName());
                if (advice != null) {
                    return SearchResult.found(fieldAccess, advice);
                }
                return super.visitFieldAccess(fieldAccess, ctx);
            }

            @Override
            public J.Identifier visitIdentifier(J.Identifier identifier, ExecutionContext ctx) {
                if (identifier.getFieldType() == null) {
                    String advice = advice(identifier.getType(), identifier.getSimpleName());
                    if (advice != null) {
                        return SearchResult.found(identifier, advice);
                    }
                }
                return identifier;
            }
        });
    }

    /**
     * The advice for a name that refers to one of the Jackson 1 types, rather than to a variable or method of it.
     */
    private static @Nullable String advice(@Nullable JavaType type, String simpleName) {
        JavaType.FullyQualified fq = TypeUtils.asFullyQualified(type);
        if (fq == null || type instanceof JavaType.Parameterized ||
            !simpleName.equals(fq.getClassName().substring(fq.getClassName().lastIndexOf('.') + 1))) {
            return null;
        }
        return ADVICE.get(fq.getFullyQualifiedName());
    }
}
