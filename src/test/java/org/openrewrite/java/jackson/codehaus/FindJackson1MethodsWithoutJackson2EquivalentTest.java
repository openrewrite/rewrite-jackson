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

import org.junit.jupiter.api.Test;
import org.openrewrite.DocumentExample;
import org.openrewrite.ExecutionContext;
import org.openrewrite.InMemoryExecutionContext;
import org.openrewrite.java.JavaIsoVisitor;
import org.openrewrite.java.JavaParser;
import org.openrewrite.java.tree.J;
import org.openrewrite.test.RecipeSpec;
import org.openrewrite.test.RewriteTest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.openrewrite.java.Assertions.java;
import static org.openrewrite.scala.Assertions.scala;

class FindJackson1MethodsWithoutJackson2EquivalentTest implements RewriteTest {

    @Override
    public void defaults(RecipeSpec spec) {
        spec
                // the migration, which ends with this recipe
                .recipeFromResources("org.openrewrite.java.jackson.CodehausToFasterXML")
                .parser(JavaParser.fromJavaVersion().classpathFromResources(new InMemoryExecutionContext(),
                        "jackson-core-asl", "jackson-mapper-asl"));
    }

    @DocumentExample
    @Test
    void marksCallOfMethodJackson2DeclaresWithOtherParameters() {
        rewriteRun(
                //language=java
                java(
                        """
                                import org.codehaus.jackson.map.JsonSerializer;
                                import org.codehaus.jackson.map.ObjectMapper;
                                import org.codehaus.jackson.map.SerializationConfig;
                                import org.codehaus.jackson.map.ser.BeanSerializerFactory;
                                import org.codehaus.jackson.type.JavaType;

                                class Test {
                                    static final ObjectMapper MAPPER = new ObjectMapper();

                                    boolean isBean(Class<?> beanClass) throws Exception {
                                        SerializationConfig config = MAPPER.getSerializationConfig();
                                        JavaType type = MAPPER.constructType(beanClass);
                                        JsonSerializer<?> serializer = BeanSerializerFactory.instance.createSerializer(config, type, null);
                                        return serializer != null;
                                    }
                                }
                                """,
                        """
                                import com.fasterxml.jackson.databind.JavaType;
                                import com.fasterxml.jackson.databind.JsonSerializer;
                                import com.fasterxml.jackson.databind.ObjectMapper;
                                import com.fasterxml.jackson.databind.SerializationConfig;
                                import com.fasterxml.jackson.databind.ser.BeanSerializerFactory;

                                class Test {
                                    static final ObjectMapper MAPPER = new ObjectMapper();

                                    boolean isBean(Class<?> beanClass) throws Exception {
                                        SerializationConfig config = MAPPER.getSerializationConfig();
                                        JavaType type = MAPPER.constructType(beanClass);
                                        JsonSerializer<?> serializer = /*~~(Jackson 2's BeanSerializerFactory has no createSerializer taking 3 arguments: call the Jackson 2 method that took over this purpose, or replace it with a com.fasterxml.jackson.databind.Module)~~>*/BeanSerializerFactory.instance.createSerializer(config, type, null);
                                        return serializer != null;
                                    }
                                }
                                """
                )
        );
    }

    @Test
    void callsJackson2HasAreLeftAlone() {
        rewriteRun(
                //language=java
                java(
                        """
                                import java.io.StringWriter;

                                import org.codehaus.jackson.JsonGenerator;
                                import org.codehaus.jackson.JsonNode;
                                import org.codehaus.jackson.map.ObjectMapper;
                                import org.codehaus.jackson.node.ObjectNode;

                                class Test {
                                    String write(String json) throws Exception {
                                        ObjectMapper mapper = new ObjectMapper();
                                        JsonNode node = mapper.readTree(json);
                                        ObjectNode object = mapper.createObjectNode();
                                        object.put("name", node.get("name").asText());
                                        StringWriter writer = new StringWriter();
                                        JsonGenerator generator = mapper.getJsonFactory().createJsonGenerator(writer);
                                        mapper.writeTree(generator, object);
                                        return writer.toString() + node.toString() + node.size();
                                    }
                                }
                                """,
                        """
                                import java.io.StringWriter;

                                import com.fasterxml.jackson.core.JsonGenerator;
                                import com.fasterxml.jackson.databind.JsonNode;
                                import com.fasterxml.jackson.databind.ObjectMapper;
                                import com.fasterxml.jackson.databind.node.ObjectNode;

                                class Test {
                                    String write(String json) throws Exception {
                                        ObjectMapper mapper = new ObjectMapper();
                                        JsonNode node = mapper.readTree(json);
                                        ObjectNode object = mapper.createObjectNode();
                                        object.put("name", node.get("name").asText());
                                        StringWriter writer = new StringWriter();
                                        JsonGenerator generator = mapper.getFactory().createGenerator(writer);
                                        mapper.writeTree(generator, object);
                                        return writer.toString() + node.toString() + node.size();
                                    }
                                }
                                """
                )
        );
    }

    @Test
    void javadocReferenceIsLeftAlone() {
        rewriteRun(
                //language=java
                java(
                        """
                                import org.codehaus.jackson.map.ObjectMapper;
                                import org.codehaus.jackson.map.type.TypeFactory;

                                class Test {
                                    /**
                                     * Reads the value, as {@link TypeFactory#type(java.lang.reflect.Type)} names its type.
                                     */
                                    ObjectMapper mapper = new ObjectMapper();
                                }
                                """,
                        """
                                import com.fasterxml.jackson.databind.ObjectMapper;
                                import com.fasterxml.jackson.databind.type.TypeFactory;

                                class Test {
                                    /**
                                     * Reads the value, as {@link TypeFactory#type(java.lang.reflect.Type)} names its type.
                                     */
                                    ObjectMapper mapper = new ObjectMapper();
                                }
                                """
                )
        );
    }

    @Test
    void sourcesOtherThanJavaAreLeftAlone() {
        rewriteRun(
                //language=scala
                scala(
                        """
                                import java.util.ArrayList

                                object Points {
                                  val points = new ArrayList[String]
                                  val size = points.size
                                }
                                """
                )
        );
    }

    /// The Scala parser leaves out the arguments of `new Point` and `points.size`, which have no parentheses.
    @Test
    void callsWithoutArgumentListAreLeftAlone() {
        ExecutionContext ctx = new InMemoryExecutionContext(t -> {
            throw new AssertionError(t);
        });
        J.CompilationUnit cu = JavaParser.fromJavaVersion()
                .classpathFromResources(ctx, "jackson-core-asl", "jackson-mapper-asl")
                .build()
                .parse(ctx,
                        //language=java
                        """
                                import java.util.ArrayList;
                                import org.codehaus.jackson.map.ObjectMapper;

                                class Test {
                                    ObjectMapper mapper = new ObjectMapper();
                                    ArrayList<String> points = new ArrayList<String>();
                                    int size = points.size();
                                }
                                """)
                .map(J.CompilationUnit.class::cast)
                .findFirst()
                .orElseThrow();
        var withoutArguments = (J.CompilationUnit) new JavaIsoVisitor<Integer>() {
            @Override
            public J.NewClass visitNewClass(J.NewClass newClass, Integer p) {
                return super.visitNewClass(newClass, p).getPadding().withArguments(null);
            }

            @Override
            public J.MethodInvocation visitMethodInvocation(J.MethodInvocation method, Integer p) {
                return super.visitMethodInvocation(method, p).getPadding().withArguments(null);
            }
        }.visitNonNull(cu, 0);

        var recipe = new FindJackson1MethodsWithoutJackson2Equivalent();
        FindJackson1MethodsWithoutJackson2Equivalent.Accumulator jackson1Sources = recipe.getInitialValue(ctx);
        recipe.getScanner(jackson1Sources).visit(cu, ctx);
        assertThat(jackson1Sources.jackson1Sources).containsExactly(cu.getSourcePath());
        assertThat(recipe.getVisitor(jackson1Sources).visit(withoutArguments, ctx)).isSameAs(withoutArguments);
    }

    @Test
    void marksOverrideOfMethodJackson2Renamed() {
        rewriteRun(
                //language=java
                java(
                        """
                                import org.codehaus.jackson.JsonFactory;
                                import org.codehaus.jackson.JsonGenerator;
                                import org.codehaus.jackson.impl.Utf8Generator;
                                import org.codehaus.jackson.io.IOContext;

                                import java.io.IOException;
                                import java.io.OutputStream;

                                class Test {
                                    JsonFactory factory = new JsonFactory() {
                                        @Override
                                        protected JsonGenerator _createUTF8JsonGenerator(OutputStream out, IOContext ctxt) throws IOException {
                                            return new Utf8Generator(ctxt, _generatorFeatures, _objectCodec, out, new byte[8192], 0, true);
                                        }
                                    };
                                }
                                """,
                        spec -> spec.after(actual -> assertThat(actual)
                                .contains("import com.fasterxml.jackson.core.JsonFactory;")
                                .contains("/*~~(Jackson 2's JsonFactory has no _createUTF8JsonGenerator taking 2 arguments to " +
                                        "override: override the Jackson 2 method that took over this purpose)~~>*/@Override").actual())
                )
        );
    }

    @Test
    void overridesJackson2HasAreLeftAlone() {
        rewriteRun(
                //language=java
                java(
                        """
                                import org.codehaus.jackson.JsonGenerator;
                                import org.codehaus.jackson.map.JsonSerializer;
                                import org.codehaus.jackson.map.SerializerProvider;

                                import java.io.IOException;

                                class Test extends JsonSerializer<String> {
                                    @Override
                                    public void serialize(String value, JsonGenerator gen, SerializerProvider provider) throws IOException {
                                        gen.writeString(value);
                                    }

                                    void helper(String value) {
                                    }
                                }
                                """,
                        """
                                import com.fasterxml.jackson.core.JsonGenerator;
                                import com.fasterxml.jackson.databind.JsonSerializer;
                                import com.fasterxml.jackson.databind.SerializerProvider;

                                import java.io.IOException;

                                class Test extends JsonSerializer<String> {
                                    @Override
                                    public void serialize(String value, JsonGenerator gen, SerializerProvider provider) throws IOException {
                                        gen.writeString(value);
                                    }

                                    void helper(String value) {
                                    }
                                }
                                """
                )
        );
    }
}
