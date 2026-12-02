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

class MigrateMapperConfigMutatorsTest implements RewriteTest {

    @Override
    public void defaults(RecipeSpec spec) {
        spec
          .recipe(new MigrateMapperConfigMutators())
          .parser(JavaParser.fromJavaVersion().classpathFromResources(new InMemoryExecutionContext(),
            "jackson-core-asl", "jackson-mapper-asl"));
    }

    @DocumentExample
    @Test
    void mutatorsOnMapperConfigBecomeMapperMethods() {
        rewriteRun(
          //language=java
          java(
            """
              import org.codehaus.jackson.map.DeserializationConfig;
              import org.codehaus.jackson.map.ObjectMapper;
              import org.codehaus.jackson.map.SerializationConfig;

              import java.text.SimpleDateFormat;

              class Sink {
                  void configure(ObjectMapper mapper) {
                      mapper.getSerializationConfig().setDateFormat(new SimpleDateFormat("yyyy-MM-dd"));
                      mapper.getSerializationConfig().disable( SerializationConfig.Feature.FLUSH_AFTER_WRITE_VALUE );
                      mapper.getSerializationConfig().enable(SerializationConfig.Feature.INDENT_OUTPUT);
                      mapper.getSerializationConfig().set(SerializationConfig.Feature.WRAP_ROOT_VALUE, false);
                      mapper.getDeserializationConfig().set(DeserializationConfig.Feature.FAIL_ON_UNKNOWN_PROPERTIES, false);
                      mapper.getDeserializationConfig().enable(DeserializationConfig.Feature.ACCEPT_SINGLE_VALUE_AS_ARRAY);
                      mapper.getDeserializationConfig().disable(DeserializationConfig.Feature.AUTO_DETECT_SETTERS);
                  }
              }
              """,
            """
              import org.codehaus.jackson.map.DeserializationConfig;
              import org.codehaus.jackson.map.ObjectMapper;
              import org.codehaus.jackson.map.SerializationConfig;

              import java.text.SimpleDateFormat;

              class Sink {
                  void configure(ObjectMapper mapper) {
                      mapper.setDateFormat(new SimpleDateFormat("yyyy-MM-dd"));
                      mapper.disable( SerializationConfig.Feature.FLUSH_AFTER_WRITE_VALUE );
                      mapper.enable(SerializationConfig.Feature.INDENT_OUTPUT);
                      mapper.configure(SerializationConfig.Feature.WRAP_ROOT_VALUE, false);
                      mapper.configure(DeserializationConfig.Feature.FAIL_ON_UNKNOWN_PROPERTIES, false);
                      mapper.enable(DeserializationConfig.Feature.ACCEPT_SINGLE_VALUE_AS_ARRAY);
                      mapper.disable(DeserializationConfig.Feature.AUTO_DETECT_SETTERS);
                  }
              }
              """
          )
        );
    }

    @Test
    void localConfigSetBackOnTheSameMapper() {
        rewriteRun(
          //language=java
          java(
            """
              import org.codehaus.jackson.map.ObjectMapper;
              import org.codehaus.jackson.map.SerializationConfig;

              import java.io.OutputStream;

              class Sink {
                  void write(OutputStream out, Object value) throws Exception {
                      ObjectMapper mapper = new ObjectMapper();
                      SerializationConfig serializationConfig = mapper.getSerializationConfig();
                      serializationConfig.enable(SerializationConfig.Feature.WRITE_DATES_AS_TIMESTAMPS);
                      mapper.setSerializationConfig(serializationConfig);
                      mapper.writeValue(out, value);
                  }
              }
              """,
            """
              import org.codehaus.jackson.map.ObjectMapper;
              import org.codehaus.jackson.map.SerializationConfig;

              import java.io.OutputStream;

              class Sink {
                  void write(OutputStream out, Object value) throws Exception {
                      ObjectMapper mapper = new ObjectMapper();
                      mapper.enable(SerializationConfig.Feature.WRITE_DATES_AS_TIMESTAMPS);
                      mapper.writeValue(out, value);
                  }
              }
              """
          )
        );
    }

    @Test
    void localDeserializationConfigWithSeveralMutators() {
        rewriteRun(
          //language=java
          java(
            """
              import org.codehaus.jackson.map.DeserializationConfig;
              import org.codehaus.jackson.map.ObjectMapper;

              class Sink {
                  private final ObjectMapper m = new ObjectMapper();

                  void configure() {
                      DeserializationConfig dc = m.getDeserializationConfig();
                      dc.set(DeserializationConfig.Feature.FAIL_ON_UNKNOWN_PROPERTIES, false);
                      dc.set(DeserializationConfig.Feature.ACCEPT_SINGLE_VALUE_AS_ARRAY, true);
                      m.setDeserializationConfig(dc);
                  }
              }
              """,
            """
              import org.codehaus.jackson.map.DeserializationConfig;
              import org.codehaus.jackson.map.ObjectMapper;

              class Sink {
                  private final ObjectMapper m = new ObjectMapper();

                  void configure() {
                      m.configure(DeserializationConfig.Feature.FAIL_ON_UNKNOWN_PROPERTIES, false);
                      m.configure(DeserializationConfig.Feature.ACCEPT_SINGLE_VALUE_AS_ARRAY, true);
                  }
              }
              """
          )
        );
    }

    @Test
    void localConfigWithInclusionAndFeature() {
        rewriteRun(
          //language=java
          java(
            """
              import org.codehaus.jackson.map.ObjectMapper;
              import org.codehaus.jackson.map.SerializationConfig;
              import org.codehaus.jackson.map.annotate.JsonSerialize.Inclusion;

              class Sink {
                  void configure(ObjectMapper m) {
                      SerializationConfig sc = m.getSerializationConfig();
                      sc.set(SerializationConfig.Feature.WRITE_DATES_AS_TIMESTAMPS, false);
                      sc.setSerializationInclusion(Inclusion.NON_NULL);
                      m.setSerializationConfig(sc);
                  }
              }
              """,
            """
              import org.codehaus.jackson.map.ObjectMapper;
              import org.codehaus.jackson.map.SerializationConfig;
              import org.codehaus.jackson.map.annotate.JsonSerialize.Inclusion;

              class Sink {
                  void configure(ObjectMapper m) {
                      m.configure(SerializationConfig.Feature.WRITE_DATES_AS_TIMESTAMPS, false);
                      m.setSerializationInclusion(Inclusion.NON_NULL);
                  }
              }
              """
          )
        );
    }

    @Test
    void implicitThisInObjectMapperSubclass() {
        rewriteRun(
          //language=java
          java(
            """
              import org.codehaus.jackson.map.ObjectMapper;
              import org.codehaus.jackson.map.SerializationConfig;

              class Codec extends ObjectMapper {
                  Codec() {
                      getSerializationConfig().disable(SerializationConfig.Feature.FLUSH_AFTER_WRITE_VALUE);
                  }
              }
              """,
            """
              import org.codehaus.jackson.map.ObjectMapper;
              import org.codehaus.jackson.map.SerializationConfig;

              class Codec extends ObjectMapper {
                  Codec() {
                      disable(SerializationConfig.Feature.FLUSH_AFTER_WRITE_VALUE);
                  }
              }
              """
          )
        );
    }

    @Test
    void localConfigUsedOtherwiseIsMarked() {
        rewriteRun(
          //language=java
          java(
            """
              import org.codehaus.jackson.map.ObjectMapper;
              import org.codehaus.jackson.map.SerializationConfig;

              class Sink {
                  SerializationConfig configure(ObjectMapper mapper) {
                      SerializationConfig config = mapper.getSerializationConfig();
                      config.enable(SerializationConfig.Feature.INDENT_OUTPUT);
                      return config;
                  }
              }
              """,
            """
              import org.codehaus.jackson.map.ObjectMapper;
              import org.codehaus.jackson.map.SerializationConfig;

              class Sink {
                  SerializationConfig configure(ObjectMapper mapper) {
                      SerializationConfig config = mapper.getSerializationConfig();
                      /*~~(Jackson 2's SerializationConfig is immutable and has no enable: call ObjectMapper.enable(SerializationFeature) on the mapper)~~>*/config.enable(SerializationConfig.Feature.INDENT_OUTPUT);
                      return config;
                  }
              }
              """
          )
        );
    }

    @Test
    void configParameterIsMarked() {
        rewriteRun(
          //language=java
          java(
            """
              import org.codehaus.jackson.map.DeserializationConfig;
              import org.codehaus.jackson.map.DeserializationProblemHandler;

              class Sink {
                  void configure(DeserializationConfig config, DeserializationProblemHandler handler) {
                      config.set(DeserializationConfig.Feature.FAIL_ON_UNKNOWN_PROPERTIES, false);
                      config.addHandler(handler);
                  }
              }
              """,
            """
              import org.codehaus.jackson.map.DeserializationConfig;
              import org.codehaus.jackson.map.DeserializationProblemHandler;

              class Sink {
                  void configure(DeserializationConfig config, DeserializationProblemHandler handler) {
                      /*~~(Jackson 2's DeserializationConfig is immutable and has no set: call ObjectMapper.configure(DeserializationFeature, boolean) on the mapper)~~>*/config.set(DeserializationConfig.Feature.FAIL_ON_UNKNOWN_PROPERTIES, false);
                      /*~~(Jackson 2's DeserializationConfig is immutable and has no addHandler: call ObjectMapper.addHandler(DeserializationProblemHandler) on the mapper)~~>*/config.addHandler(handler);
                  }
              }
              """
          )
        );
    }

    @Test
    void addHandlerOnMapperConfigIsMarked() {
        rewriteRun(
          //language=java
          java(
            """
              import org.codehaus.jackson.map.DeserializationProblemHandler;
              import org.codehaus.jackson.map.ObjectMapper;

              class Sink {
                  void configure(ObjectMapper mapper, DeserializationProblemHandler handler) {
                      mapper.getDeserializationConfig().addHandler(handler);
                  }
              }
              """,
            """
              import org.codehaus.jackson.map.DeserializationProblemHandler;
              import org.codehaus.jackson.map.ObjectMapper;

              class Sink {
                  void configure(ObjectMapper mapper, DeserializationProblemHandler handler) {
                      /*~~(Jackson 2's DeserializationConfig is immutable and has no addHandler: call ObjectMapper.addHandler(DeserializationProblemHandler) on the mapper)~~>*/mapper.getDeserializationConfig().addHandler(handler);
                  }
              }
              """
          )
        );
    }

    @Test
    void mixInsOnMapperConfigBecomeMapperMixIns() {
        rewriteRun(
          //language=java
          java(
            """
              import org.codehaus.jackson.map.AnnotationIntrospector;
              import org.codehaus.jackson.map.ObjectMapper;

              import java.util.HashMap;
              import java.util.Map;

              class JsonMetadataParser {
                  private final ObjectMapper objectMapper = new ObjectMapper();

                  JsonMetadataParser(AnnotationIntrospector introspector) {
                      objectMapper.getDeserializationConfig().addMixInAnnotations(MetadataType.class, MetadataTypeMixin.class);
                      objectMapper.getDeserializationConfig().addMixInAnnotations(ListMetadataType.class, ListMetadataTypeMixin.class);
                      Map<Class<?>, Class<?>> mixIns = new HashMap<>();
                      objectMapper.getSerializationConfig().setMixInAnnotations(mixIns);
                      objectMapper.getSerializationConfig().setAnnotationIntrospector(introspector);
                  }

                  static class MetadataType {}
                  static class MetadataTypeMixin {}
                  static class ListMetadataType {}
                  static class ListMetadataTypeMixin {}
              }
              """,
            """
              import org.codehaus.jackson.map.AnnotationIntrospector;
              import org.codehaus.jackson.map.ObjectMapper;

              import java.util.HashMap;
              import java.util.Map;

              class JsonMetadataParser {
                  private final ObjectMapper objectMapper = new ObjectMapper();

                  JsonMetadataParser(AnnotationIntrospector introspector) {
                      objectMapper.addMixIn(MetadataType.class, MetadataTypeMixin.class);
                      objectMapper.addMixIn(ListMetadataType.class, ListMetadataTypeMixin.class);
                      Map<Class<?>, Class<?>> mixIns = new HashMap<>();
                      objectMapper.setMixIns(mixIns);
                      objectMapper.setAnnotationIntrospector(introspector);
                  }

                  static class MetadataType {}
                  static class MetadataTypeMixin {}
                  static class ListMetadataType {}
                  static class ListMetadataTypeMixin {}
              }
              """
          )
        );
    }

    @Test
    void localConfigWithMixIn() {
        rewriteRun(
          //language=java
          java(
            """
              import org.codehaus.jackson.map.DeserializationConfig;
              import org.codehaus.jackson.map.ObjectMapper;

              class Sink {
                  void configure(ObjectMapper m) {
                      DeserializationConfig dc = m.getDeserializationConfig();
                      dc.addMixInAnnotations(String.class, Object.class);
                      dc.disable(DeserializationConfig.Feature.FAIL_ON_UNKNOWN_PROPERTIES);
                      m.setDeserializationConfig(dc);
                  }
              }
              """,
            """
              import org.codehaus.jackson.map.DeserializationConfig;
              import org.codehaus.jackson.map.ObjectMapper;

              class Sink {
                  void configure(ObjectMapper m) {
                      m.addMixIn(String.class, Object.class);
                      m.disable(DeserializationConfig.Feature.FAIL_ON_UNKNOWN_PROPERTIES);
                  }
              }
              """
          )
        );
    }

    @Test
    void otherMapperConfigMutatorsAreMarked() {
        rewriteRun(
          //language=java
          java(
            """
              import org.codehaus.jackson.map.AnnotationIntrospector;
              import org.codehaus.jackson.map.DeserializationConfig;
              import org.codehaus.jackson.map.ObjectMapper;

              class Sink {
                  void configure(ObjectMapper mapper, DeserializationConfig config, AnnotationIntrospector introspector) {
                      mapper.getSerializationConfig().insertAnnotationIntrospector(introspector);
                      mapper.getDeserializationConfig().appendAnnotationIntrospector(introspector);
                      mapper.getSerializationConfig().setSerializationView(String.class);
                      config.addMixInAnnotations(String.class, Object.class);
                  }
              }
              """,
            """
              import org.codehaus.jackson.map.AnnotationIntrospector;
              import org.codehaus.jackson.map.DeserializationConfig;
              import org.codehaus.jackson.map.ObjectMapper;

              class Sink {
                  void configure(ObjectMapper mapper, DeserializationConfig config, AnnotationIntrospector introspector) {
                      /*~~(Jackson 2's SerializationConfig is immutable and has no insertAnnotationIntrospector: call ObjectMapper.setAnnotationIntrospector(AnnotationIntrospectorPair.pair(introspector, mapper.getSerializationConfig().getAnnotationIntrospector())) on the mapper, or setAnnotationIntrospectors to keep the configs apart)~~>*/mapper.getSerializationConfig().insertAnnotationIntrospector(introspector);
                      /*~~(Jackson 2's DeserializationConfig is immutable and has no appendAnnotationIntrospector: call ObjectMapper.setAnnotationIntrospector(AnnotationIntrospectorPair.pair(mapper.getSerializationConfig().getAnnotationIntrospector(), introspector)) on the mapper, or setAnnotationIntrospectors to keep the configs apart)~~>*/mapper.getDeserializationConfig().appendAnnotationIntrospector(introspector);
                      /*~~(Jackson 2's SerializationConfig is immutable and has no setSerializationView: call ObjectMapper.setConfig(mapper.getSerializationConfig().withView(view)) on the mapper, or write with mapper.writerWithView(view))~~>*/mapper.getSerializationConfig().setSerializationView(String.class);
                      /*~~(Jackson 2's DeserializationConfig is immutable and has no addMixInAnnotations: call ObjectMapper.addMixIn(Class<?>, Class<?>) on the mapper)~~>*/config.addMixInAnnotations(String.class, Object.class);
                  }
              }
              """
          )
        );
    }

    @Test
    void mapperMethodsAndImmutableCopiesAreLeftAlone() {
        rewriteRun(
          //language=java
          java(
            """
              import org.codehaus.jackson.map.DeserializationConfig;
              import org.codehaus.jackson.map.ObjectMapper;
              import org.codehaus.jackson.map.SerializationConfig;

              class Sink {
                  void configure(ObjectMapper mapper) {
                      mapper.enable(SerializationConfig.Feature.INDENT_OUTPUT);
                      mapper.configure(DeserializationConfig.Feature.FAIL_ON_UNKNOWN_PROPERTIES, false);
                      mapper.setDeserializationConfig(mapper.getDeserializationConfig().without(DeserializationConfig.Feature.FAIL_ON_UNKNOWN_PROPERTIES));
                  }
              }
              """
          )
        );
    }
}
