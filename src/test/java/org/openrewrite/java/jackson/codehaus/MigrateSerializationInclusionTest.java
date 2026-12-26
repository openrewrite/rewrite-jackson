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

class MigrateSerializationInclusionTest implements RewriteTest {

    @Override
    public void defaults(RecipeSpec spec) {
        spec
                .recipe(new MigrateSerializationInclusion())
                .parser(JavaParser.fromJavaVersion().classpathFromResources(new InMemoryExecutionContext(),
                        "jackson-core-asl", "jackson-mapper-asl"));
    }

    @DocumentExample
    @Test
    void configSetBackOnTheSameMapperBecomesMapperSetting() {
        rewriteRun(
                //language=java
                java(
                        """
                                import org.codehaus.jackson.map.ObjectMapper;
                                import org.codehaus.jackson.map.annotate.JsonSerialize;

                                class Sink {
                                    void configure(ObjectMapper mapper) {
                                        mapper.setSerializationConfig(mapper.getSerializationConfig().withSerializationInclusion(JsonSerialize.Inclusion.NON_NULL));
                                    }
                                }
                                """,
                        """
                                import org.codehaus.jackson.map.ObjectMapper;
                                import org.codehaus.jackson.map.annotate.JsonSerialize;

                                class Sink {
                                    void configure(ObjectMapper mapper) {
                                        mapper.setSerializationInclusion(JsonSerialize.Inclusion.NON_NULL);
                                    }
                                }
                                """
                )
        );
    }

    @Test
    void discardedWithSerializationInclusionIsRemoved() {
        rewriteRun(
                //language=java
                java(
                        """
                                import org.codehaus.jackson.map.ObjectMapper;
                                import org.codehaus.jackson.map.annotate.JsonSerialize;

                                class Sink {
                                    void configure(ObjectMapper mapper) throws Exception {
                                        mapper.getSerializationConfig()
                                          .withSerializationInclusion(JsonSerialize.Inclusion.NON_NULL);
                                        mapper.writeValueAsString("x");
                                    }
                                }
                                """,
                        """
                                import org.codehaus.jackson.map.ObjectMapper;

                                class Sink {
                                    void configure(ObjectMapper mapper) throws Exception {
                                        mapper.writeValueAsString("x");
                                    }
                                }
                                """
                )
        );
    }

    @Test
    void discardedWithSerializationInclusionOnACallIsMarked() {
        rewriteRun(
                //language=java
                java(
                        """
                                import org.codehaus.jackson.map.ObjectMapper;
                                import org.codehaus.jackson.map.annotate.JsonSerialize;

                                class Sink {
                                    ObjectMapper mapper() {
                                        return new ObjectMapper();
                                    }

                                    void configure() {
                                        mapper().getSerializationConfig().withSerializationInclusion(JsonSerialize.Inclusion.NON_NULL);
                                    }
                                }
                                """,
                        """
                                import org.codehaus.jackson.map.ObjectMapper;
                                import org.codehaus.jackson.map.annotate.JsonSerialize;

                                class Sink {
                                    ObjectMapper mapper() {
                                        return new ObjectMapper();
                                    }

                                    void configure() {
                                        /*~~(Jackson 2's SerializationConfig has no withSerializationInclusion: call ObjectMapper.setSerializationInclusion(JsonInclude.Include) on the mapper, or ObjectMapper.setDefaultPropertyInclusion(JsonInclude.Value))~~>*/mapper().getSerializationConfig().withSerializationInclusion(JsonSerialize.Inclusion.NON_NULL);
                                    }
                                }
                                """
                )
        );
    }

    @Test
    void setSerializationInclusionOnMapperConfigBecomesMapperSetting() {
        rewriteRun(
                //language=java
                java(
                        """
                                import org.codehaus.jackson.map.ObjectMapper;
                                import org.codehaus.jackson.map.annotate.JsonSerialize.Inclusion;

                                class Sink {
                                    private final ObjectMapper mapper = new ObjectMapper();

                                    void configure() {
                                        mapper.getSerializationConfig().setSerializationInclusion(Inclusion.NON_EMPTY);
                                    }
                                }
                                """,
                        """
                                import org.codehaus.jackson.map.ObjectMapper;
                                import org.codehaus.jackson.map.annotate.JsonSerialize.Inclusion;

                                class Sink {
                                    private final ObjectMapper mapper = new ObjectMapper();

                                    void configure() {
                                        mapper.setSerializationInclusion(Inclusion.NON_EMPTY);
                                    }
                                }
                                """
                )
        );
    }

    @Test
    void otherUsesAreMarked() {
        rewriteRun(
                //language=java
                java(
                        """
                                import org.codehaus.jackson.map.ObjectMapper;
                                import org.codehaus.jackson.map.SerializationConfig;
                                import org.codehaus.jackson.map.annotate.JsonSerialize;

                                class Sink {
                                    SerializationConfig configure(ObjectMapper mapper) {
                                        return mapper.getSerializationConfig().withSerializationInclusion(JsonSerialize.Inclusion.NON_NULL);
                                    }
                                }
                                """,
                        """
                                import org.codehaus.jackson.map.ObjectMapper;
                                import org.codehaus.jackson.map.SerializationConfig;
                                import org.codehaus.jackson.map.annotate.JsonSerialize;

                                class Sink {
                                    SerializationConfig configure(ObjectMapper mapper) {
                                        return /*~~(Jackson 2's SerializationConfig has no withSerializationInclusion: call ObjectMapper.setSerializationInclusion(JsonInclude.Include) on the mapper, or ObjectMapper.setDefaultPropertyInclusion(JsonInclude.Value))~~>*/mapper.getSerializationConfig().withSerializationInclusion(JsonSerialize.Inclusion.NON_NULL);
                                    }
                                }
                                """
                )
        );
    }

    @Test
    void configOfAnotherMapperIsMarked() {
        rewriteRun(
                //language=java
                java(
                        """
                                import org.codehaus.jackson.map.ObjectMapper;
                                import org.codehaus.jackson.map.annotate.JsonSerialize;

                                class Sink {
                                    void configure(ObjectMapper first, ObjectMapper second) {
                                        second.setSerializationConfig(first.getSerializationConfig().withSerializationInclusion(JsonSerialize.Inclusion.NON_NULL));
                                    }
                                }
                                """,
                        """
                                import org.codehaus.jackson.map.ObjectMapper;
                                import org.codehaus.jackson.map.annotate.JsonSerialize;

                                class Sink {
                                    void configure(ObjectMapper first, ObjectMapper second) {
                                        second.setSerializationConfig(/*~~(Jackson 2's SerializationConfig has no withSerializationInclusion: call ObjectMapper.setSerializationInclusion(JsonInclude.Include) on the mapper, or ObjectMapper.setDefaultPropertyInclusion(JsonInclude.Value))~~>*/first.getSerializationConfig().withSerializationInclusion(JsonSerialize.Inclusion.NON_NULL));
                                    }
                                }
                                """
                )
        );
    }

    @Test
    void mapperSettingIsLeftAlone() {
        rewriteRun(
                //language=java
                java(
                        """
                                import org.codehaus.jackson.map.ObjectMapper;
                                import org.codehaus.jackson.map.annotate.JsonSerialize;

                                class Sink {
                                    void configure(ObjectMapper mapper) {
                                        mapper.setSerializationInclusion(JsonSerialize.Inclusion.NON_NULL);
                                    }
                                }
                                """
                )
        );
    }
}
