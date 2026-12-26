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

class CastResultsOfReadsOfRawTypeReferencesTest implements RewriteTest {

    @Override
    public void defaults(RecipeSpec spec) {
        spec.recipe(new CastResultsOfReadsOfRawTypeReferences())
                .parser(JavaParser.fromJavaVersion().classpathFromResources(new InMemoryExecutionContext(),
                        "jackson-core-asl", "jackson-mapper-asl"));
    }

    @DocumentExample
    @Test
    void rawTypeReferenceReturnedAsTypeVariable() {
        rewriteRun(
                //language=java
                java(
                        """
                                import org.codehaus.jackson.map.ObjectMapper;
                                import org.codehaus.jackson.type.TypeReference;

                                import java.io.IOException;

                                class PublicUtil {
                                    private static final ObjectMapper objectMapper = new ObjectMapper();

                                    public static <T> T strToObject(String str, TypeReference valueTypeRef) throws IOException {
                                        if (str == null) {
                                            return null;
                                        }
                                        return objectMapper.readValue(str, valueTypeRef);
                                    }
                                }
                                """,
                        """
                                import org.codehaus.jackson.map.ObjectMapper;
                                import org.codehaus.jackson.type.TypeReference;

                                import java.io.IOException;

                                class PublicUtil {
                                    private static final ObjectMapper objectMapper = new ObjectMapper();

                                    public static <T> T strToObject(String str, TypeReference valueTypeRef) throws IOException {
                                        if (str == null) {
                                            return null;
                                        }
                                        return (T) objectMapper.readValue(str, valueTypeRef);
                                    }
                                }
                                """
                )
        );
    }

    @Test
    void wildcardTypeReferenceAssignedToParameterizedType() {
        rewriteRun(
                //language=java
                java(
                        """
                                import org.codehaus.jackson.map.ObjectMapper;
                                import org.codehaus.jackson.type.TypeReference;

                                import java.util.List;
                                import java.util.Map;

                                class Reads {
                                    Map<String, List<Integer>> read(ObjectMapper mapper, Object value, TypeReference<?> type) {
                                        Map<String, List<Integer>> map = mapper.convertValue(value, type);
                                        return map;
                                    }
                                }
                                """,
                        """
                                import org.codehaus.jackson.map.ObjectMapper;
                                import org.codehaus.jackson.type.TypeReference;

                                import java.util.List;
                                import java.util.Map;

                                class Reads {
                                    Map<String, List<Integer>> read(ObjectMapper mapper, Object value, TypeReference<?> type) {
                                        Map<String, List<Integer>> map = (Map<String, List<Integer>>) mapper.convertValue(value, type);
                                        return map;
                                    }
                                }
                                """
                )
        );
    }

    @Test
    void typedTypeReferencesAndUnusedResultsAreLeftAlone() {
        rewriteRun(
                //language=java
                java(
                        """
                                import org.codehaus.jackson.map.ObjectMapper;
                                import org.codehaus.jackson.type.TypeReference;

                                import java.io.IOException;
                                import java.util.List;

                                class Reads {
                                    List<String> read(ObjectMapper mapper, String json, TypeReference raw) throws IOException {
                                        mapper.readValue(json, raw);
                                        Object any = mapper.readValue(json, raw);
                                        String cast = (String) mapper.readValue(json, raw);
                                        List<String> explicit = mapper.<List<String>>readValue(json, raw);
                                        return mapper.readValue(json, new TypeReference<List<String>>() {});
                                    }

                                    <T> T typed(ObjectMapper mapper, String json, TypeReference<T> type) throws IOException {
                                        return mapper.readValue(json, type);
                                    }
                                }
                                """
                )
        );
    }
}
