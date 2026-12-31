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

import lombok.EqualsAndHashCode;
import lombok.Value;
import org.jspecify.annotations.Nullable;
import org.openrewrite.*;
import org.openrewrite.java.JavaParser;
import org.openrewrite.java.JavaTemplate;
import org.openrewrite.java.JavaVisitor;
import org.openrewrite.java.search.UsesType;
import org.openrewrite.java.tree.*;
import org.openrewrite.marker.SearchResult;
import org.openrewrite.trait.Comments;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static java.util.Collections.emptyList;
import static java.util.Collections.singleton;
import static org.openrewrite.java.jackson.JacksonMappers.isBareConstruction;
import static org.openrewrite.java.jackson.JacksonMappers.withOriginalSelect;

@Value
@EqualsAndHashCode(callSuper = false)
public class UseJackson2Defaults extends ScanningRecipe<Set<UUID>> {

    private static final String OBJECT_MAPPER = "tools.jackson.databind.ObjectMapper";
    private static final String JSON_MAPPER = "tools.jackson.databind.json.JsonMapper";
    private static final String JSON_FACTORY = "tools.jackson.core.json.JsonFactory";
    private static final String XML_MAPPER = "tools.jackson.dataformat.xml.XmlMapper";
    private static final String DATAFORMAT_PACKAGE = "tools.jackson.dataformat.";
    private static final String MAPPER_BUILDER = "tools.jackson.databind.cfg.MapperBuilder";
    private static final String CONFIGURE_FOR_JACKSON_2 = "configureForJackson2";
    private static final String BUILDER_WITH_JACKSON_2_DEFAULTS = "builderWithJackson2Defaults";

    private static final String KOTLIN_PACKAGE = "tools.jackson.module.kotlin";
    private static final String KOTLIN_EXTENSIONS = KOTLIN_PACKAGE + ".ExtensionsKt";
    private static final String JACKSON_OBJECT_MAPPER = "jacksonObjectMapper";
    private static final String JACKSON_MAPPER_BUILDER = "jacksonMapperBuilder";

    private static final String XML_FACTORY_COMMENT = " TODO configureForJackson2() also resets the XML features set on the factory. " +
            "Set those on this builder instead, after that call.";

    @Option(displayName = "Only migrated files",
            description = "Only change mappers in files that used Jackson 1 or 2 when the recipe run started, so that code already " +
                    "written for Jackson 3 keeps its defaults. Defaults to `false`.",
            required = false,
            example = "true")
    @Nullable
    Boolean onlyMigratedFiles;

    String displayName = "Keep the Jackson 2 defaults on Jackson 3 mappers";

    String description = "Jackson 3 changed the defaults of many features, such as sorting properties " +
            "alphabetically, writing enums with `toString()`, writing dates as ISO-8601 strings and no longer failing " +
            "on unknown properties. This recipe creates JSON and XML mappers with `builderWithJackson2Defaults()`, which " +
            "also keeps the defaults of their streams, and calls `configureForJackson2()` on other builders created in " +
            "the source, such as `CBORMapper.builder()`, `JsonMapper.builder(factory)` or the Kotlin module's `jacksonMapperBuilder()`. " +
            "Features the code configures on the mapper still take precedence. " +
            "Mappers created with a constructor, such as `new ObjectMapper()`, `new JsonMapper(factory)` or `ObjectMapper::new`, " +
            "are built with such a builder instead. Subclasses of mappers, `rebuild()`, and builders received from elsewhere, such as " +
            "the one Spring Boot customizes, are left alone. Jackson does not restore every default: `MapperFeature.DEFAULT_VIEW_INCLUSION` " +
            "and the CBOR encoding of large negative integers stay as in Jackson 3.";

    Set<String> tags = singleton("jackson-3");

    @Override
    public Set<UUID> getInitialValue(ExecutionContext ctx) {
        return new HashSet<>();
    }

    @Override
    public TreeVisitor<?, ExecutionContext> getScanner(Set<UUID> migrated) {
        if (!Boolean.TRUE.equals(onlyMigratedFiles)) {
            return TreeVisitor.noop();
        }
        return Preconditions.check(
                Preconditions.or(
                        new UsesType<>("com.fasterxml.jackson..*Mapper", true),
                        new UsesType<>("com.fasterxml.jackson.module.kotlin..*", true),
                        new UsesType<>("org.codehaus.jackson..*Mapper", true)),
                new TreeVisitor<Tree, ExecutionContext>() {
                    @Override
                    public @Nullable Tree visit(@Nullable Tree tree, ExecutionContext ctx) {
                        if (tree != null) {
                            migrated.add(tree.getId());
                        }
                        return tree;
                    }
                });
    }

    @Override
    public TreeVisitor<?, ExecutionContext> getVisitor(Set<UUID> migrated) {
        TreeVisitor<?, ExecutionContext> usesMapper = Preconditions.or(
                new UsesType<>("tools.jackson..*Mapper", true),
                new UsesType<>(KOTLIN_EXTENSIONS, true));
        return Preconditions.check(
                Boolean.TRUE.equals(onlyMigratedFiles) ? Preconditions.and(isIn(migrated), usesMapper) : usesMapper,
                new JavaVisitor<ExecutionContext>() {
                    @Override
                    public J visitMethodInvocation(J.MethodInvocation method, ExecutionContext ctx) {
                        J j = super.visitMethodInvocation(method, ctx);
                        if (!(j instanceof J.MethodInvocation)) {
                            return j;
                        }
                        J.MethodInvocation m = (J.MethodInvocation) j;
                        if (isKotlinFactory(m, JACKSON_OBJECT_MAPPER)) {
                            return buildKotlinMapper(m, ctx);
                        }
                        JavaType.FullyQualified builder = mapperBuilderCreatedBy(m);
                        if (builder == null || isConfiguredForJackson2(getCursor())) {
                            return m;
                        }
                        JavaType.Method factory = m.getMethodType();
                        if (factory != null && "builder".equals(factory.getName()) && factory.getParameterTypes().isEmpty() &&
                            hasBuilderWithJackson2Defaults(factory.getDeclaringType().getFullyQualifiedName())) {
                            if (m.getSelect() == null) {
                                String mapper = factory.getDeclaringType().getFullyQualifiedName();
                                maybeRemoveImport(mapper + ".builder");
                                maybeAddImport(mapper, BUILDER_WITH_JACKSON_2_DEFAULTS);
                            }
                            return rename(m, BUILDER_WITH_JACKSON_2_DEFAULTS, factory.getReturnType());
                        }
                        // In a chain spread over several lines, put the new call on a line of its own
                        Object parent = getCursor().getParentTreeCursor().getValue();
                        Space beforeCall = parent instanceof J.MethodInvocation && ((J.MethodInvocation) parent).getSelect() == method ?
                                Space.build(((J.MethodInvocation) parent).getPadding().getSelect().getAfter().getLastWhitespace(), emptyList()) :
                                Space.EMPTY;
                        if (factory != null) {
                            commentOnXmlFactory(factory.getDeclaringType(), m.getArguments());
                        }
                        return configureForJackson2(m, beforeCall, builder, ctx);
                    }

                    @Override
                    public J visitNewClass(J.NewClass newClass, ExecutionContext ctx) {
                        J j = super.visitNewClass(newClass, ctx);
                        if (!(j instanceof J.NewClass)) {
                            return j;
                        }
                        J.NewClass nc = (J.NewClass) j;
                        JavaType.FullyQualified mapper = TypeUtils.asFullyQualified(nc.getType());
                        if (mapper == null || nc.getClazz() == null || nc.getBody() != null || nc.getEnclosing() != null || !isMapper(mapper)) {
                            return nc;
                        }
                        if (isBareConstruction(nc)) {
                            return mapperTemplate("", mapper, nc.getClazz(), null, ctx).build()
                                    .apply(getCursor(), nc.getCoordinates().replace());
                        }
                        String factory = formatFactory(mapper, nc.getArguments());
                        if (factory == null) {
                            return nc;
                        }
                        commentOnXmlFactory(mapper, nc.getArguments());
                        return mapperTemplate("", mapper, nc.getClazz(), factory, ctx).build()
                                .apply(getCursor(), nc.getCoordinates().replace(), nc.getArguments().get(0));
                    }

                    @Override
                    public J visitMemberReference(J.MemberReference memberRef, ExecutionContext ctx) {
                        J.MemberReference ref = (J.MemberReference) super.visitMemberReference(memberRef, ctx);
                        JavaType.FullyQualified mapper = TypeUtils.asFullyQualified(ref.getContaining().getType());
                        if (mapper == null || !isMapper(mapper) || !"new".equals(ref.getReference().getSimpleName()) ||
                            ref.getMethodType() == null || !ref.getMethodType().getParameterTypes().isEmpty()) {
                            return ref;
                        }
                        J lambda = mapperTemplate("() -> ", mapper, ref.getContaining(), null, ctx)
                                .bindType("java.util.function.Supplier<" + OBJECT_MAPPER + ">")
                                .build()
                                .apply(getCursor(), ref.getCoordinates().replace());
                        return lambda instanceof J.Lambda ? ((J.Lambda) lambda).withType(ref.getType()) : lambda;
                    }

                    private JavaTemplate.Builder mapperTemplate(String prefix, JavaType.FullyQualified mapper, J reference,
                                                                @Nullable String factory, ExecutionContext ctx) {
                        String fqn = mapper.getFullyQualifiedName();
                        String name = reference.printTrimmed(getCursor());
                        JavaParser.Builder<?, ?> parser = jackson3Parser(ctx);
                        if (fqn.startsWith(DATAFORMAT_PACKAGE)) {
                            parser = parser.dependsOn(formatStubs(mapper, factory));
                        } else {
                            fqn = JSON_MAPPER;
                            name = "JsonMapper";
                            maybeRemoveImport(OBJECT_MAPPER);
                            maybeAddImport(JSON_MAPPER);
                        }
                        String builder = factory != null ? "builder(#{any(" + factory + ")})." + CONFIGURE_FOR_JACKSON_2 :
                                hasBuilderWithJackson2Defaults(fqn) ? BUILDER_WITH_JACKSON_2_DEFAULTS :
                                "builder()." + CONFIGURE_FOR_JACKSON_2;
                        return JavaTemplate.builder(prefix + name + "." + builder + "().build()")
                                .imports(fqn)
                                .javaParser(parser);
                    }

                    private J buildKotlinMapper(J.MethodInvocation m, ExecutionContext ctx) {
                        maybeRemoveImport(KOTLIN_PACKAGE + "." + JACKSON_OBJECT_MAPPER);
                        maybeAddImport(KOTLIN_PACKAGE + "." + JACKSON_MAPPER_BUILDER, false);
                        return JavaTemplate.builder("#{any(" + JSON_MAPPER + ".Builder)}." + CONFIGURE_FOR_JACKSON_2 + "().build()")
                                .javaParser(jackson3Parser(ctx))
                                .build()
                                .apply(getCursor(), m.getCoordinates().replace(),
                                        rename(m, JACKSON_MAPPER_BUILDER, JavaType.ShallowClass.build(JSON_MAPPER + "$Builder")));
                    }

                    private J.MethodInvocation configureForJackson2(J.MethodInvocation create, Space beforeCall,
                                                                    JavaType.FullyQualified builder, ExecutionContext ctx) {
                        J.MethodInvocation configured = JavaTemplate.builder("#{any(" + JSON_MAPPER + ".Builder)}." + CONFIGURE_FOR_JACKSON_2 + "()")
                                .javaParser(jackson3Parser(ctx))
                                .build()
                                .apply(getCursor(), create.getCoordinates().replace(), create);
                        JavaType.Method type = configured.getMethodType();
                        return withOriginalSelect(configured, create, beforeCall)
                                .withMethodType(type == null ? null : type.withReturnType(builder));
                    }

                    private void commentOnXmlFactory(JavaType.FullyQualified mapper, List<Expression> arguments) {
                        Expression factory = arguments.get(0);
                        if (!XML_MAPPER.equals(mapper.getFullyQualifiedName()) || factory instanceof J.Empty || isUnconfiguredFactory(factory)) {
                            return;
                        }
                        Cursor statement = getCursor();
                        while (!isInBlock(statement)) {
                            statement = statement.getParentTreeCursor();
                        }
                        statement.putMessage(XML_FACTORY_COMMENT, true);
                    }

                    private boolean isInBlock(Cursor cursor) {
                        Object parent = cursor.getParentTreeCursor().getValue();
                        return parent instanceof J.Block || parent instanceof JavaSourceFile;
                    }

                    @Override
                    public @Nullable J postVisit(J tree, ExecutionContext ctx) {
                        J j = super.postVisit(tree, ctx);
                        return j != null && getCursor().pollMessage(XML_FACTORY_COMMENT) != null ?
                                Comments.of(new Cursor(getCursor().getParentOrThrow(), j)).comment(XML_FACTORY_COMMENT) : j;
                    }
                });
    }

    private static TreeVisitor<?, ExecutionContext> isIn(Set<UUID> migrated) {
        return new TreeVisitor<Tree, ExecutionContext>() {
            @Override
            public @Nullable Tree visit(@Nullable Tree tree, ExecutionContext ctx) {
                return tree != null && migrated.contains(tree.getId()) ? SearchResult.found(tree) : tree;
            }
        };
    }

    private static J.MethodInvocation rename(J.MethodInvocation m, String name, JavaType returnType) {
        JavaType.Method type = m.getMethodType() == null ? null : m.getMethodType().withName(name).withReturnType(returnType);
        return m.withName(m.getName().withSimpleName(name).withType(type)).withMethodType(type);
    }

    private static JavaParser.Builder<?, ?> jackson3Parser(ExecutionContext ctx) {
        return JavaParser.fromJavaVersion().classpathFromResources(ctx, "jackson-core-3", "jackson-databind-3");
    }

    // The template parser has no Jackson 3 jars of other formats, whose mappers all have the same factories
    private static String[] formatStubs(JavaType.FullyQualified mapper, @Nullable String factory) {
        String mapperStub = String.format(
                "package %1$s;" +
                "public class %2$s extends " + OBJECT_MAPPER + " {" +
                "  public static Builder builder() { return null; }" +
                (factory == null ? "" : "  public static Builder builder(" + factory + " factory) { return null; }") +
                "  public static Builder " + BUILDER_WITH_JACKSON_2_DEFAULTS + "() { return null; }" +
                "  public static abstract class Builder extends " + MAPPER_BUILDER + "<%2$s, Builder> {" +
                "    protected Builder() { super((tools.jackson.databind.cfg.MapperBuilderState) null); }" +
                "    public %2$s build() { return null; }" +
                "  }" +
                "}", mapper.getPackageName(), mapper.getClassName());
        if (factory == null) {
            return new String[]{mapperStub};
        }
        int name = factory.lastIndexOf('.') + 1;
        return new String[]{mapperStub, "package " + factory.substring(0, name - 1) + "; public class " + factory.substring(name) + " {}"};
    }

    // The type of the only argument, where that is a factory the builder of the mapper takes too
    private static @Nullable String formatFactory(JavaType.FullyQualified mapper, List<Expression> arguments) {
        JavaType.FullyQualified type = arguments.size() == 1 ? TypeUtils.asFullyQualified(arguments.get(0).getType()) : null;
        if (type == null) {
            return null;
        }
        String fqn = type.getFullyQualifiedName();
        boolean matches = mapper.getFullyQualifiedName().startsWith(DATAFORMAT_PACKAGE) ?
                type.getPackageName().equals(mapper.getPackageName()) && fqn.endsWith("Factory") :
                JSON_FACTORY.equals(fqn);
        return matches ? fqn : null;
    }

    private static boolean isUnconfiguredFactory(Expression factory) {
        if (factory instanceof J.MethodInvocation && "build".equals(((J.MethodInvocation) factory).getSimpleName())) {
            Expression builder = ((J.MethodInvocation) factory).getSelect();
            return builder instanceof J.MethodInvocation && "builder".equals(((J.MethodInvocation) builder).getSimpleName()) &&
                   ((J.MethodInvocation) builder).getArguments().get(0) instanceof J.Empty;
        }
        return isBareConstruction(factory);
    }

    private static boolean isKotlinFactory(J.MethodInvocation method, String name) {
        JavaType.Method type = method.getMethodType();
        return type != null && name.equals(type.getName()) && TypeUtils.isOfClassType(type.getDeclaringType(), KOTLIN_EXTENSIONS);
    }

    // The builder a static factory of a Jackson 3 mapper, such as `JsonMapper.builder()`, creates
    private static JavaType.@Nullable FullyQualified mapperBuilderCreatedBy(J.MethodInvocation method) {
        JavaType.Method type = method.getMethodType();
        if (type == null) {
            return null;
        }
        JavaType.FullyQualified builder = TypeUtils.asFullyQualified(type.getReturnType());
        if (isKotlinFactory(method, JACKSON_MAPPER_BUILDER)) {
            return builder;
        }
        return type.hasFlags(Flag.Static) && !BUILDER_WITH_JACKSON_2_DEFAULTS.equals(type.getName()) &&
               isMapper(type.getDeclaringType()) && builder != null && isBuilderOf(builder, type.getDeclaringType()) ? builder : null;
    }

    // The types the migration renames from Jackson 2 have no supertypes, so their names tell what they are
    private static boolean isMapper(JavaType.FullyQualified type) {
        String fqn = type.getFullyQualifiedName();
        return OBJECT_MAPPER.equals(fqn) || JSON_MAPPER.equals(fqn) ||
               fqn.startsWith(DATAFORMAT_PACKAGE) && fqn.endsWith("Mapper");
    }

    private static boolean isBuilderOf(JavaType.FullyQualified builder, JavaType.FullyQualified mapper) {
        return builder.getFullyQualifiedName().replace('$', '.').equals(mapper.getFullyQualifiedName() + ".Builder");
    }

    // Only these have this factory, which also resets the defaults of the stream they write
    private static boolean hasBuilderWithJackson2Defaults(String mapper) {
        return JSON_MAPPER.equals(mapper) || XML_MAPPER.equals(mapper);
    }

    private static boolean isConfiguredForJackson2(Cursor cursor) {
        Cursor call = cursor;
        Cursor parent = call.getParentTreeCursor();
        while (parent.getValue() instanceof J.MethodInvocation &&
               ((J.MethodInvocation) parent.getValue()).getSelect() == call.getValue()) {
            if (CONFIGURE_FOR_JACKSON_2.equals(((J.MethodInvocation) parent.getValue()).getSimpleName())) {
                return true;
            }
            call = parent;
            parent = call.getParentTreeCursor();
        }
        return false;
    }
}
