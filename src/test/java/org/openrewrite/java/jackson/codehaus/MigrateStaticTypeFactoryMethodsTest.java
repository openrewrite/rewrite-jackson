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
import org.openrewrite.InMemoryExecutionContext;
import org.openrewrite.java.JavaParser;
import org.openrewrite.test.RecipeSpec;
import org.openrewrite.test.RewriteTest;

import static org.openrewrite.java.Assertions.java;

class MigrateStaticTypeFactoryMethodsTest implements RewriteTest {

    @Override
    public void defaults(RecipeSpec spec) {
        spec
                .recipe(new MigrateStaticTypeFactoryMethods())
                .parser(JavaParser.fromJavaVersion().classpathFromResources(new InMemoryExecutionContext(),
                        "jackson-core-asl", "jackson-mapper-asl"));
    }

    @DocumentExample
    @Test
    void staticMethodsBecomeInstanceMethods() {
        rewriteRun(
                //language=java
                java(
                        """
                                import org.codehaus.jackson.map.type.TypeFactory;
                                import org.codehaus.jackson.type.JavaType;
                                import org.codehaus.jackson.type.TypeReference;

                                import java.util.List;
                                import java.util.Map;

                                class Types {
                                    JavaType list = TypeFactory.collectionType(List.class, String.class);
                                    JavaType map = TypeFactory.mapType(Map.class, String.class, Integer.class);
                                    JavaType array = TypeFactory.arrayType(String.class);
                                    JavaType parametric = TypeFactory.parametricType(Map.class, String.class, Integer.class);
                                    JavaType reference = TypeFactory.type(new TypeReference<List<String>>() {});
                                    JavaType simple = TypeFactory.fromClass(String.class);
                                    JavaType special = TypeFactory.specialize(list, java.util.ArrayList.class);
                                }
                                """,
                        """
                                import org.codehaus.jackson.map.type.TypeFactory;
                                import org.codehaus.jackson.type.JavaType;
                                import org.codehaus.jackson.type.TypeReference;

                                import java.util.List;
                                import java.util.Map;

                                class Types {
                                    JavaType list = TypeFactory.defaultInstance().constructCollectionType(List.class, String.class);
                                    JavaType map = TypeFactory.defaultInstance().constructMapType(Map.class, String.class, Integer.class);
                                    JavaType array = TypeFactory.defaultInstance().constructArrayType(String.class);
                                    JavaType parametric = TypeFactory.defaultInstance().constructParametricType(Map.class, String.class, Integer.class);
                                    JavaType reference = TypeFactory.defaultInstance().constructType(new TypeReference<List<String>>() {});
                                    JavaType simple = TypeFactory.defaultInstance().constructType(String.class);
                                    JavaType special = TypeFactory.defaultInstance().constructSpecializedType(list, java.util.ArrayList.class);
                                }
                                """
                )
        );
    }

    @Test
    void staticImport() {
        rewriteRun(
                //language=java
                java(
                        """
                                import org.codehaus.jackson.type.JavaType;

                                import java.util.List;

                                import static org.codehaus.jackson.map.type.TypeFactory.collectionType;

                                class Types {
                                    JavaType list = collectionType(List.class, String.class);
                                }
                                """,
                        """
                                import org.codehaus.jackson.map.type.TypeFactory;
                                import org.codehaus.jackson.type.JavaType;

                                import java.util.List;

                                class Types {
                                    JavaType list = TypeFactory.defaultInstance().constructCollectionType(List.class, String.class);
                                }
                                """
                )
        );
    }

    @Test
    void withoutCounterpartIsMarked() {
        rewriteRun(
                //language=java
                java(
                        """
                                import org.codehaus.jackson.map.type.TypeFactory;
                                import org.codehaus.jackson.type.JavaType;

                                class Types {
                                    JavaType simple = TypeFactory.fastSimpleType(String.class);
                                    JavaType withContext = TypeFactory.type(String.class, Types.class);
                                }
                                """,
                        """
                                import org.codehaus.jackson.map.type.TypeFactory;
                                import org.codehaus.jackson.type.JavaType;

                                class Types {
                                    JavaType simple = /*~~(Jackson 2 has no static TypeFactory.fastSimpleType: construct the type with TypeFactory.defaultInstance().constructType or constructParametricType)~~>*/TypeFactory.fastSimpleType(String.class);
                                    JavaType withContext = /*~~(Jackson 2 has no static TypeFactory.type: construct the type with TypeFactory.defaultInstance().constructType or constructParametricType)~~>*/TypeFactory.type(String.class, Types.class);
                                }
                                """
                )
        );
    }

    @Test
    void staticMethodsJackson2KeepsAreLeftAlone() {
        rewriteRun(
                //language=java
                java(
                        """
                                import org.codehaus.jackson.map.type.TypeFactory;
                                import org.codehaus.jackson.type.JavaType;

                                import java.util.List;

                                class Types {
                                    JavaType unknown = TypeFactory.unknownType();
                                    Class<?> raw = TypeFactory.rawClass(String.class);
                                    JavaType list = TypeFactory.defaultInstance().constructCollectionType(List.class, String.class);
                                }
                                """
                )
        );
    }
}
