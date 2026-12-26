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

import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.openrewrite.DocumentExample;
import org.openrewrite.InMemoryExecutionContext;
import org.openrewrite.java.JavaParser;
import org.openrewrite.test.RecipeSpec;
import org.openrewrite.test.RewriteTest;

import static org.openrewrite.java.Assertions.java;

class FindJackson1TypesInOtherLibraryApisTest implements RewriteTest {

    /// A library built on Jackson 1, as Avro 1.7 is, that is a dependency rather than a source of the project.
    //language=java
    private static final String SCHEMA = """
            package org.apache.avro;

            import org.codehaus.jackson.JsonNode;

            public class Schema {
                public JsonNode getJsonProp(String name) { return null; }
                public void addProp(String name, JsonNode value) {}
                public void addProp(String name, String value) {}
                public String getName() { return null; }
            }
            """;

    //language=java
    private static final String VISITOR = """
            package org.apache.avro;

            import org.codehaus.jackson.JsonNode;

            public abstract class PropVisitor {
                public abstract void visit(JsonNode value);
            }
            """;

    /// A library that declares a generic method a subclass inherits, as Mockito's `ArgumentMatchers.any` is.
    //language=java
    private static final String MATCHERS = """
            package org.mockito;

            public class ArgumentMatchers {
                public static <T> T any(Class<T> type) { return null; }
            }
            """;

    //language=java
    private static final String MOCKITO = """
            package org.mockito;

            public class Mockito extends ArgumentMatchers {
            }
            """;

    /// Avro 1.7's `JsonProperties`, which declares `getJsonProp` for its subclasses, such as `Schema.Field`,
    /// whose constructor takes the default value as a Jackson 1 `JsonNode`.
    //language=java
    private static final String JSON_PROPERTIES = """
            package org.apache.avro.seventeen;

            import org.codehaus.jackson.JsonNode;

            public abstract class JsonProperties {
                public JsonNode getJsonProp(String name) { return null; }
            }
            """;

    //language=java
    private static final String RECORD_SCHEMA = """
            package org.apache.avro.seventeen;

            import org.codehaus.jackson.JsonNode;

            public class RecordSchema extends JsonProperties {
                public static class Field extends JsonProperties {
                    public Field(String name, RecordSchema schema, String doc, JsonNode defaultValue) {}
                }
            }
            """;

    @Override
    public void defaults(RecipeSpec spec) {
        spec
                .recipe(new FindJackson1TypesInOtherLibraryApis())
                .parser(JavaParser.fromJavaVersion()
                        .classpathFromResources(new InMemoryExecutionContext(), "jackson-core-asl", "jackson-mapper-asl")
                        .dependsOn(SCHEMA, VISITOR, MATCHERS, MOCKITO, JSON_PROPERTIES, RECORD_SCHEMA));
    }

    @DocumentExample
    @Test
    void callsOfAnotherLibrarysJackson1Api() {
        rewriteRun(
                //language=java
                java(
                        """
                                import org.apache.avro.PropVisitor;
                                import org.apache.avro.Schema;
                                import org.codehaus.jackson.JsonNode;
                                import org.codehaus.jackson.node.TextNode;

                                class Props extends PropVisitor {
                                    void copy(Schema schema) {
                                        JsonNode value = schema.getJsonProp("x");
                                        schema.addProp("y", TextNode.valueOf("z"));
                                        schema.addProp("y", "z");
                                        schema.getName();
                                    }

                                    @Override
                                    public void visit(JsonNode value) {
                                    }
                                }
                                """,
                        """
                                import org.apache.avro.PropVisitor;
                                import org.apache.avro.Schema;
                                import org.codehaus.jackson.JsonNode;
                                import org.codehaus.jackson.node.TextNode;

                                class Props extends PropVisitor {
                                    void copy(Schema schema) {
                                        JsonNode value = /*~~(org.apache.avro.Schema.getJsonProp is declared with the Jackson 1 type org.codehaus.jackson.JsonNode, which stays Jackson 1 while the code around it moves to Jackson 2, so this code no longer compiles after the migration: upgrade the library that declares it to a version built on Jackson 2, or convert between the Jackson 1 and Jackson 2 types here, such as through their JSON text)~~>*/schema.getJsonProp("x");
                                        /*~~(org.apache.avro.Schema.addProp is declared with the Jackson 1 type org.codehaus.jackson.JsonNode, which stays Jackson 1 while the code around it moves to Jackson 2, so this code no longer compiles after the migration: upgrade the library that declares it to a version built on Jackson 2, or convert between the Jackson 1 and Jackson 2 types here, such as through their JSON text)~~>*/schema.addProp("y", TextNode.valueOf("z"));
                                        schema.addProp("y", "z");
                                        schema.getName();
                                    }

                                    @Override
                                    public void /*~~(org.apache.avro.PropVisitor.visit is declared with the Jackson 1 type org.codehaus.jackson.JsonNode, which stays Jackson 1 while the code around it moves to Jackson 2, so this code no longer compiles after the migration: upgrade the library that declares it to a version built on Jackson 2, or convert between the Jackson 1 and Jackson 2 types here, such as through their JSON text)~~>*/visit(JsonNode value) {
                                    }
                                }
                                """
                )
        );
    }

    @Test
    void avroFieldConstructorAndInheritedJsonProp() {
        rewriteRun(
                //language=java
                java(
                        """
                                import org.apache.avro.seventeen.RecordSchema;
                                import org.codehaus.jackson.JsonNode;
                                import org.codehaus.jackson.node.IntNode;

                                class Fields {
                                    RecordSchema.Field field(RecordSchema schema) {
                                        return new RecordSchema.Field("count", schema, "a count", IntNode.valueOf(0));
                                    }

                                    JsonNode defaultOf(RecordSchema.Field field) {
                                        return field.getJsonProp("default");
                                    }
                                }
                                """,
                        """
                                import org.apache.avro.seventeen.RecordSchema;
                                import org.codehaus.jackson.JsonNode;
                                import org.codehaus.jackson.node.IntNode;

                                class Fields {
                                    RecordSchema.Field field(RecordSchema schema) {
                                        return /*~~(org.apache.avro.seventeen.RecordSchema$Field.<constructor> is declared with the Jackson 1 type org.codehaus.jackson.JsonNode, which stays Jackson 1 while the code around it moves to Jackson 2, so this code no longer compiles after the migration: upgrade the library that declares it to a version built on Jackson 2, or convert between the Jackson 1 and Jackson 2 types here, such as through their JSON text)~~>*/new RecordSchema.Field("count", schema, "a count", IntNode.valueOf(0));
                                    }

                                    JsonNode defaultOf(RecordSchema.Field field) {
                                        return /*~~(org.apache.avro.seventeen.JsonProperties.getJsonProp is declared with the Jackson 1 type org.codehaus.jackson.JsonNode, which stays Jackson 1 while the code around it moves to Jackson 2, so this code no longer compiles after the migration: upgrade the library that declares it to a version built on Jackson 2, or convert between the Jackson 1 and Jackson 2 types here, such as through their JSON text)~~>*/field.getJsonProp("default");
                                    }
                                }
                                """
                )
        );
    }

    @Nested
    class NoChange {

        @Test
        void jackson1TypesAsTypeArgumentsOfOtherLibrariesAreLeftAlone() {
            rewriteRun(
                    //language=java
                    java(
                            """
                                    import org.codehaus.jackson.JsonNode;
                                    import org.codehaus.jackson.map.ObjectMapper;

                                    import java.util.ArrayList;
                                    import java.util.List;
                                    import java.util.Optional;

                                    class Nodes {
                                        JsonNode first(ObjectMapper mapper, List<JsonNode> nodes) throws Exception {
                                            List<JsonNode> copy = new ArrayList<>(nodes);
                                            copy.add(mapper.readTree("{}"));
                                            return Optional.ofNullable(copy.get(0)).orElse(null);
                                        }
                                    }
                                    """
                    )
            );
        }

        @Test
        void genericMethodsInheritedFromAnotherClassAreLeftAlone() {
            rewriteRun(
                    //language=java
                    java(
                            """
                                    import org.codehaus.jackson.JsonNode;
                                    import org.mockito.Mockito;

                                    import static org.mockito.Mockito.any;

                                    class Matching {
                                        JsonNode match() {
                                            JsonNode node = Mockito.any(JsonNode.class);
                                            return node == null ? any(JsonNode.class) : node;
                                        }
                                    }
                                    """
                    )
            );
        }

        @Test
        void anonymousSubclassesOfJackson1TypesAreLeftAlone() {
            rewriteRun(
                    //language=java
                    java(
                            """
                                    import org.codehaus.jackson.JsonFactory;
                                    import org.codehaus.jackson.JsonParser;
                                    import org.codehaus.jackson.map.ObjectMapper;
                                    import org.codehaus.jackson.util.JsonParserDelegate;

                                    class Anonymous {
                                        JsonParser wrap(JsonParser parser, ObjectMapper mapper) {
                                            JsonFactory factory = new JsonFactory(mapper) {
                                            };
                                            return new JsonParserDelegate(parser) {
                                                @Override
                                                public String getText() throws java.io.IOException {
                                                    return super.getText().trim();
                                                }
                                            };
                                        }
                                    }
                                    """
                    )
            );
        }

        @Test
        void classesOfTheSourcesAreLeftAlone() {
            rewriteRun(
                    //language=java
                    java(
                            """
                                    import org.codehaus.jackson.JsonNode;

                                    class Holder {
                                        JsonNode value;

                                        JsonNode get() {
                                            return value;
                                        }
                                    }
                                    """
                    ),
                    //language=java
                    java(
                            """
                                    import org.codehaus.jackson.JsonNode;

                                    class User {
                                        JsonNode read(Holder holder) {
                                            return holder.get();
                                        }
                                    }
                                    """
                    )
            );
        }

        @Test
        void nullForEachJackson1ParameterIsLeftAlone() {
            rewriteRun(
                    //language=java
                    java(
                            """
                                    import org.apache.avro.seventeen.RecordSchema;

                                    class Fields {
                                        RecordSchema.Field field(RecordSchema schema) {
                                            return new RecordSchema.Field("count", schema, null, null);
                                        }
                                    }
                                    """
                    )
            );
        }
    }
}
