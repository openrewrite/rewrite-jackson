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

import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.openrewrite.DocumentExample;
import org.openrewrite.java.JavaParser;
import org.openrewrite.test.RecipeSpec;
import org.openrewrite.test.RewriteTest;

import static org.openrewrite.java.Assertions.java;

class KeepDatesAsTimestampsTest implements RewriteTest {

    @Override
    public void defaults(RecipeSpec spec) {
        spec.recipe(new KeepDatesAsTimestamps())
          .parser(JavaParser.fromJavaVersion().classpath(
            "jackson-annotations",
            "jackson-core",
            "jackson-databind",
            "jackson-datatype-jsr310"));
    }

    @DocumentExample
    @Test
    void enableOnFieldConfiguredInStaticInitializer() {
        rewriteRun(
          //language=java
          java(
            """
              import com.fasterxml.jackson.databind.ObjectMapper;
              import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;

              class Test {
                  private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

                  static {
                      OBJECT_MAPPER.registerModule(new JavaTimeModule());
                  }
              }
              """,
            """
              import com.fasterxml.jackson.databind.ObjectMapper;
              import com.fasterxml.jackson.databind.SerializationFeature;
              import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;

              class Test {
                  private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

                  static {
                      OBJECT_MAPPER.registerModule(new JavaTimeModule()).enable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS, SerializationFeature.WRITE_DURATIONS_AS_TIMESTAMPS);
                  }
              }
              """
          )
        );
    }

    @Test
    void enableOnLocalVariable() {
        rewriteRun(
          //language=java
          java(
            """
              import com.fasterxml.jackson.databind.ObjectMapper;
              import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;

              class Test {
                  ObjectMapper objectMapper() {
                      ObjectMapper mapper = new ObjectMapper();
                      mapper.registerModule(new JavaTimeModule());
                      return mapper;
                  }
              }
              """,
            """
              import com.fasterxml.jackson.databind.ObjectMapper;
              import com.fasterxml.jackson.databind.SerializationFeature;
              import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;

              class Test {
                  ObjectMapper objectMapper() {
                      ObjectMapper mapper = new ObjectMapper();
                      mapper.registerModule(new JavaTimeModule()).enable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS, SerializationFeature.WRITE_DURATIONS_AS_TIMESTAMPS);
                      return mapper;
                  }
              }
              """
          )
        );
    }

    @Test
    void enableInChain() {
        rewriteRun(
          //language=java
          java(
            """
              import com.fasterxml.jackson.databind.ObjectMapper;
              import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;

              class Test {
                  ObjectMapper objectMapper() {
                      return new ObjectMapper().registerModule(new JavaTimeModule());
                  }
              }
              """,
            """
              import com.fasterxml.jackson.databind.ObjectMapper;
              import com.fasterxml.jackson.databind.SerializationFeature;
              import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;

              class Test {
                  ObjectMapper objectMapper() {
                      return new ObjectMapper().registerModule(new JavaTimeModule()).enable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS, SerializationFeature.WRITE_DURATIONS_AS_TIMESTAMPS);
                  }
              }
              """
          )
        );
    }

    @Test
    void keepConfiguredDatesFeature() {
        rewriteRun(
          //language=java
          java(
            """
              import com.fasterxml.jackson.databind.ObjectMapper;
              import com.fasterxml.jackson.databind.SerializationFeature;
              import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;

              class Test {
                  ObjectMapper objectMapper() {
                      ObjectMapper mapper = new ObjectMapper();
                      mapper.registerModule(new JavaTimeModule());
                      mapper.disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
                      return mapper;
                  }
              }
              """,
            """
              import com.fasterxml.jackson.databind.ObjectMapper;
              import com.fasterxml.jackson.databind.SerializationFeature;
              import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;

              class Test {
                  ObjectMapper objectMapper() {
                      ObjectMapper mapper = new ObjectMapper();
                      mapper.registerModule(new JavaTimeModule()).enable(SerializationFeature.WRITE_DURATIONS_AS_TIMESTAMPS);
                      mapper.disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
                      return mapper;
                  }
              }
              """
          )
        );
    }

    @Test
    void keepDatesOfConfiguredDateFormat() {
        rewriteRun(
          //language=java
          java(
            """
              import com.fasterxml.jackson.databind.ObjectMapper;
              import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;

              import java.text.SimpleDateFormat;

              class Test {
                  ObjectMapper objectMapper() {
                      ObjectMapper mapper = new ObjectMapper();
                      mapper.registerModule(new JavaTimeModule());
                      mapper.setDateFormat(new SimpleDateFormat("yyyy-MM-dd"));
                      return mapper;
                  }
              }
              """,
            """
              import com.fasterxml.jackson.databind.ObjectMapper;
              import com.fasterxml.jackson.databind.SerializationFeature;
              import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;

              import java.text.SimpleDateFormat;

              class Test {
                  ObjectMapper objectMapper() {
                      ObjectMapper mapper = new ObjectMapper();
                      mapper.registerModule(new JavaTimeModule()).enable(SerializationFeature.WRITE_DURATIONS_AS_TIMESTAMPS);
                      mapper.setDateFormat(new SimpleDateFormat("yyyy-MM-dd"));
                      return mapper;
                  }
              }
              """
          )
        );
    }

    @Nested
    class NoChange {

        @Test
        void featuresConfigured() {
            rewriteRun(
              //language=java
              java(
                """
                  import com.fasterxml.jackson.databind.ObjectMapper;
                  import com.fasterxml.jackson.databind.SerializationFeature;
                  import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;

                  class Test {
                      ObjectMapper objectMapper() {
                          ObjectMapper mapper = new ObjectMapper();
                          mapper.registerModule(new JavaTimeModule());
                          mapper.disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
                          mapper.disable(SerializationFeature.WRITE_DURATIONS_AS_TIMESTAMPS);
                          return mapper;
                      }
                  }
                  """
              )
            );
        }

        @Test
        void mapperFromElsewhere() {
            rewriteRun(
              //language=java
              java(
                """
                  import com.fasterxml.jackson.databind.ObjectMapper;
                  import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;

                  class Test {
                      void configure(ObjectMapper mapper) {
                          mapper.registerModule(new JavaTimeModule());
                      }
                  }
                  """
              )
            );
        }
    }
}
