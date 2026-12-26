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

class RemoveCatchesOfJackson1ExceptionsCaughtByJackson2Test implements RewriteTest {

    @Override
    public void defaults(RecipeSpec spec) {
        spec
                .recipe(new RemoveCatchesOfJackson1ExceptionsCaughtByJackson2())
                .parser(JavaParser.fromJavaVersion().classpathFromResources(new InMemoryExecutionContext(),
                        "jackson-core-asl",
                        "jackson-mapper-asl",
                        "jackson-core-2",
                        "jackson-databind-2"));
    }

    @DocumentExample
    @Test
    void catchesCoveredByAnEarlierJackson2CatchAreRemoved() {
        rewriteRun(
                //language=java
                java(
                        """
                                import com.fasterxml.jackson.core.JsonProcessingException;
                                import com.fasterxml.jackson.databind.ObjectMapper;
                                import org.codehaus.jackson.JsonGenerationException;
                                import org.codehaus.jackson.map.JsonMappingException;

                                import java.io.IOException;

                                class Writer {
                                    void write(ObjectMapper mapper, Object value) {
                                        try {
                                            System.out.println(mapper.writeValueAsString(value));
                                            new org.codehaus.jackson.map.ObjectMapper().writeValueAsString(value);
                                        } catch (JsonProcessingException e) {
                                            e.printStackTrace();
                                        } catch (JsonMappingException e) {
                                            e.printStackTrace();
                                        } catch (JsonGenerationException e) {
                                            e.printStackTrace();
                                        } catch (IOException e) {
                                            e.printStackTrace();
                                        }
                                    }
                                }
                                """,
                        """
                                import com.fasterxml.jackson.core.JsonProcessingException;
                                import com.fasterxml.jackson.databind.ObjectMapper;

                                import java.io.IOException;

                                class Writer {
                                    void write(ObjectMapper mapper, Object value) {
                                        try {
                                            System.out.println(mapper.writeValueAsString(value));
                                            new org.codehaus.jackson.map.ObjectMapper().writeValueAsString(value);
                                        } catch (JsonProcessingException e) {
                                            e.printStackTrace();
                                        } catch (IOException e) {
                                            e.printStackTrace();
                                        }
                                    }
                                }
                                """
                )
        );
    }

    @Test
    void coveredCatchThatHandlesDifferentlyIsMarkedNotRemoved() {
        rewriteRun(
                //language=java
                java(
                        """
                                import com.fasterxml.jackson.core.JsonProcessingException;
                                import com.fasterxml.jackson.databind.ObjectMapper;
                                import org.codehaus.jackson.map.JsonMappingException;

                                import java.io.IOException;

                                class Writer {
                                    void write(ObjectMapper mapper, Object value) {
                                        try {
                                            System.out.println(mapper.writeValueAsString(value));
                                            new org.codehaus.jackson.map.ObjectMapper().writeValueAsString(value);
                                        } catch (JsonProcessingException e) {
                                            e.printStackTrace();
                                        } catch (JsonMappingException e) {
                                            throw new IllegalArgumentException(e);
                                        } catch (IOException e) {
                                            e.printStackTrace();
                                        }
                                    }
                                }
                                """,
                        """
                                import com.fasterxml.jackson.core.JsonProcessingException;
                                import com.fasterxml.jackson.databind.ObjectMapper;
                                import org.codehaus.jackson.map.JsonMappingException;

                                import java.io.IOException;

                                class Writer {
                                    void write(ObjectMapper mapper, Object value) {
                                        try {
                                            System.out.println(mapper.writeValueAsString(value));
                                            new org.codehaus.jackson.map.ObjectMapper().writeValueAsString(value);
                                        } catch (JsonProcessingException e) {
                                            e.printStackTrace();
                                        } /*~~(An earlier catch of a Jackson 2 exception covers this once the Jackson 1 exception moves to Jackson 2, but handles it differently; merge this handling into that catch by hand)~~>*/catch (JsonMappingException e) {
                                            throw new IllegalArgumentException(e);
                                        } catch (IOException e) {
                                            e.printStackTrace();
                                        }
                                    }
                                }
                                """
                )
        );
    }

    @Test
    void alternativeOfMultiCatchCoveredByJackson2IsRemoved() {
        rewriteRun(
                //language=java
                java(
                        """
                                import com.fasterxml.jackson.databind.JsonMappingException;
                                import org.codehaus.jackson.map.ObjectMapper;

                                import java.io.IOException;

                                class Reader {
                                    Object read(ObjectMapper mapper, String json) throws IOException {
                                        try {
                                            return mapper.readValue(json, Object.class);
                                        } catch (JsonMappingException | org.codehaus.jackson.map.JsonMappingException | IllegalStateException e) {
                                            return null;
                                        }
                                    }
                                }
                                """,
                        """
                                import com.fasterxml.jackson.databind.JsonMappingException;
                                import org.codehaus.jackson.map.ObjectMapper;

                                import java.io.IOException;

                                class Reader {
                                    Object read(ObjectMapper mapper, String json) throws IOException {
                                        try {
                                            return mapper.readValue(json, Object.class);
                                        } catch (JsonMappingException | IllegalStateException e) {
                                            return null;
                                        }
                                    }
                                }
                                """
                )
        );
    }

    @Test
    void catchOfJackson1SupertypeAfterJackson2SubtypeIsKept() {
        rewriteRun(
                //language=java
                java(
                        """
                                import com.fasterxml.jackson.databind.JsonMappingException;
                                import org.codehaus.jackson.JsonProcessingException;
                                import org.codehaus.jackson.map.ObjectMapper;

                                import java.io.IOException;

                                class Reader {
                                    Object read(ObjectMapper mapper, String json) throws IOException {
                                        try {
                                            return mapper.readValue(json, Object.class);
                                        } catch (JsonMappingException e) {
                                            return null;
                                        } catch (JsonProcessingException e) {
                                            return json;
                                        }
                                    }
                                }
                                """
                )
        );
    }

    @Test
    void jackson1CatchesAloneAreKept() {
        rewriteRun(
                //language=java
                java(
                        """
                                import org.codehaus.jackson.JsonParseException;
                                import org.codehaus.jackson.map.JsonMappingException;
                                import org.codehaus.jackson.map.ObjectMapper;

                                import java.io.IOException;

                                class Reader {
                                    Object read(ObjectMapper mapper, String json) {
                                        try {
                                            return mapper.readValue(json, Object.class);
                                        } catch (JsonParseException e) {
                                            return null;
                                        } catch (JsonMappingException e) {
                                            return json;
                                        } catch (IOException e) {
                                            throw new RuntimeException(e);
                                        }
                                    }
                                }
                                """
                )
        );
    }
}
