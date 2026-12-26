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
import org.openrewrite.InMemoryExecutionContext;
import org.openrewrite.java.JavaParser;
import org.openrewrite.kotlin.KotlinParser;
import org.openrewrite.test.RecipeSpec;
import org.openrewrite.test.RewriteTest;

import static org.openrewrite.java.Assertions.java;
import static org.openrewrite.kotlin.Assertions.kotlin;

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
                                import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;

                                import static com.fasterxml.jackson.databind.SerializationFeature.WRITE_DATES_AS_TIMESTAMPS;
                                import static com.fasterxml.jackson.databind.SerializationFeature.WRITE_DURATIONS_AS_TIMESTAMPS;

                                class Test {
                                    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

                                    static {
                                        OBJECT_MAPPER.registerModule(new JavaTimeModule()).enable(WRITE_DATES_AS_TIMESTAMPS, WRITE_DURATIONS_AS_TIMESTAMPS);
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
                                import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;

                                import static com.fasterxml.jackson.databind.SerializationFeature.WRITE_DATES_AS_TIMESTAMPS;
                                import static com.fasterxml.jackson.databind.SerializationFeature.WRITE_DURATIONS_AS_TIMESTAMPS;

                                class Test {
                                    ObjectMapper objectMapper() {
                                        ObjectMapper mapper = new ObjectMapper();
                                        mapper.registerModule(new JavaTimeModule()).enable(WRITE_DATES_AS_TIMESTAMPS, WRITE_DURATIONS_AS_TIMESTAMPS);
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
                                import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;

                                import static com.fasterxml.jackson.databind.SerializationFeature.WRITE_DATES_AS_TIMESTAMPS;
                                import static com.fasterxml.jackson.databind.SerializationFeature.WRITE_DURATIONS_AS_TIMESTAMPS;

                                class Test {
                                    ObjectMapper objectMapper() {
                                        return new ObjectMapper().registerModule(new JavaTimeModule()).enable(WRITE_DATES_AS_TIMESTAMPS, WRITE_DURATIONS_AS_TIMESTAMPS);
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

                                import static com.fasterxml.jackson.databind.SerializationFeature.WRITE_DURATIONS_AS_TIMESTAMPS;

                                class Test {
                                    ObjectMapper objectMapper() {
                                        ObjectMapper mapper = new ObjectMapper();
                                        mapper.registerModule(new JavaTimeModule()).enable(WRITE_DURATIONS_AS_TIMESTAMPS);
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
                                import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;

                                import java.text.SimpleDateFormat;

                                import static com.fasterxml.jackson.databind.SerializationFeature.WRITE_DURATIONS_AS_TIMESTAMPS;

                                class Test {
                                    ObjectMapper objectMapper() {
                                        ObjectMapper mapper = new ObjectMapper();
                                        mapper.registerModule(new JavaTimeModule()).enable(WRITE_DURATIONS_AS_TIMESTAMPS);
                                        mapper.setDateFormat(new SimpleDateFormat("yyyy-MM-dd"));
                                        return mapper;
                                    }
                                }
                                """
                )
        );
    }

    @Test
    void enableWhenRegisteringSeveralModules() {
        rewriteRun(
                //language=java
                java(
                        """
                                import com.fasterxml.jackson.databind.ObjectMapper;
                                import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;

                                class Test {
                                    ObjectMapper objectMapper() {
                                        ObjectMapper mapper = new ObjectMapper();
                                        mapper.registerModules(new JavaTimeModule());
                                        return mapper;
                                    }
                                }
                                """,
                        """
                                import com.fasterxml.jackson.databind.ObjectMapper;
                                import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;

                                import static com.fasterxml.jackson.databind.SerializationFeature.WRITE_DATES_AS_TIMESTAMPS;
                                import static com.fasterxml.jackson.databind.SerializationFeature.WRITE_DURATIONS_AS_TIMESTAMPS;

                                class Test {
                                    ObjectMapper objectMapper() {
                                        ObjectMapper mapper = new ObjectMapper();
                                        mapper.registerModules(new JavaTimeModule()).enable(WRITE_DATES_AS_TIMESTAMPS, WRITE_DURATIONS_AS_TIMESTAMPS);
                                        return mapper;
                                    }
                                }
                                """
                )
        );
    }

    @Test
    void enableWhenFindingModules() {
        rewriteRun(
                //language=java
                java(
                        """
                                import com.fasterxml.jackson.databind.ObjectMapper;

                                class Test {
                                    ObjectMapper objectMapper() {
                                        return new ObjectMapper().findAndRegisterModules();
                                    }
                                }
                                """,
                        """
                                import com.fasterxml.jackson.databind.ObjectMapper;

                                import static com.fasterxml.jackson.databind.SerializationFeature.WRITE_DATES_AS_TIMESTAMPS;
                                import static com.fasterxml.jackson.databind.SerializationFeature.WRITE_DURATIONS_AS_TIMESTAMPS;

                                class Test {
                                    ObjectMapper objectMapper() {
                                        return new ObjectMapper().findAndRegisterModules().enable(WRITE_DATES_AS_TIMESTAMPS, WRITE_DURATIONS_AS_TIMESTAMPS);
                                    }
                                }
                                """
                )
        );
    }

    @Test
    void enableWhenRegisteringJsr310Module() {
        rewriteRun(
                //language=java
                java(
                        """
                                import com.fasterxml.jackson.databind.ObjectMapper;
                                import com.fasterxml.jackson.datatype.jsr310.JSR310Module;

                                class Test {
                                    ObjectMapper objectMapper() {
                                        return new ObjectMapper().registerModule(new JSR310Module());
                                    }
                                }
                                """,
                        """
                                import com.fasterxml.jackson.databind.ObjectMapper;
                                import com.fasterxml.jackson.datatype.jsr310.JSR310Module;

                                import static com.fasterxml.jackson.databind.SerializationFeature.WRITE_DATES_AS_TIMESTAMPS;
                                import static com.fasterxml.jackson.databind.SerializationFeature.WRITE_DURATIONS_AS_TIMESTAMPS;

                                class Test {
                                    ObjectMapper objectMapper() {
                                        return new ObjectMapper().registerModule(new JSR310Module()).enable(WRITE_DATES_AS_TIMESTAMPS, WRITE_DURATIONS_AS_TIMESTAMPS);
                                    }
                                }
                                """
                )
        );
    }

    @Test
    void enableOnBuilder() {
        rewriteRun(
                //language=java
                java(
                        """
                                import com.fasterxml.jackson.databind.ObjectMapper;
                                import com.fasterxml.jackson.databind.json.JsonMapper;
                                import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;

                                class Test {
                                    ObjectMapper objectMapper() {
                                        return JsonMapper.builder()
                                                .addModule(new JavaTimeModule())
                                                .build();
                                    }
                                }
                                """,
                        """
                                import com.fasterxml.jackson.databind.ObjectMapper;
                                import com.fasterxml.jackson.databind.json.JsonMapper;
                                import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;

                                import static com.fasterxml.jackson.databind.SerializationFeature.WRITE_DATES_AS_TIMESTAMPS;
                                import static com.fasterxml.jackson.databind.SerializationFeature.WRITE_DURATIONS_AS_TIMESTAMPS;

                                class Test {
                                    ObjectMapper objectMapper() {
                                        return JsonMapper.builder()
                                                .addModule(new JavaTimeModule())
                                                .enable(WRITE_DATES_AS_TIMESTAMPS, WRITE_DURATIONS_AS_TIMESTAMPS)
                                                .build();
                                    }
                                }
                                """
                )
        );
    }

    @Test
    void enableOnFormatModuleBuilder() {
        rewriteRun(
                spec -> spec.parser(JavaParser.fromJavaVersion().classpathFromResources(new InMemoryExecutionContext(),
                        "jackson-annotations-2",
                        "jackson-core-2",
                        "jackson-databind-2",
                        "jackson-dataformat-xml-2")),
                //language=java
                java(
                        """
                                import com.fasterxml.jackson.databind.ObjectMapper;
                                import com.fasterxml.jackson.dataformat.xml.XmlMapper;

                                class Test {
                                    ObjectMapper objectMapper() {
                                        return XmlMapper.builder()
                                                .findAndAddModules()
                                                .build();
                                    }
                                }
                                """,
                        """
                                import com.fasterxml.jackson.databind.ObjectMapper;
                                import com.fasterxml.jackson.dataformat.xml.XmlMapper;

                                import static com.fasterxml.jackson.databind.SerializationFeature.WRITE_DATES_AS_TIMESTAMPS;
                                import static com.fasterxml.jackson.databind.SerializationFeature.WRITE_DURATIONS_AS_TIMESTAMPS;

                                class Test {
                                    ObjectMapper objectMapper() {
                                        return XmlMapper.builder()
                                                .findAndAddModules()
                                                .enable(WRITE_DATES_AS_TIMESTAMPS, WRITE_DURATIONS_AS_TIMESTAMPS)
                                                .build();
                                    }
                                }
                                """
                )
        );
    }

    @Test
    void enableOnPublicField() {
        rewriteRun(
                //language=java
                java(
                        """
                                import com.fasterxml.jackson.databind.ObjectMapper;
                                import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;

                                public class Test {
                                    public static final ObjectMapper MAPPER = new ObjectMapper();

                                    static {
                                        MAPPER.registerModule(new JavaTimeModule());
                                    }
                                }
                                """,
                        """
                                import com.fasterxml.jackson.databind.ObjectMapper;
                                import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;

                                import static com.fasterxml.jackson.databind.SerializationFeature.WRITE_DATES_AS_TIMESTAMPS;
                                import static com.fasterxml.jackson.databind.SerializationFeature.WRITE_DURATIONS_AS_TIMESTAMPS;

                                public class Test {
                                    public static final ObjectMapper MAPPER = new ObjectMapper();

                                    static {
                                        MAPPER.registerModule(new JavaTimeModule()).enable(WRITE_DATES_AS_TIMESTAMPS, WRITE_DURATIONS_AS_TIMESTAMPS);
                                    }
                                }
                                """
                )
        );
    }

    @Test
    void ignoreFeatureConfiguredOnAnotherMapper() {
        rewriteRun(
                //language=java
                java(
                        """
                                import com.fasterxml.jackson.databind.ObjectMapper;
                                import com.fasterxml.jackson.databind.SerializationFeature;
                                import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;

                                class Test {
                                    ObjectMapper objectMapper(ObjectMapper injected) {
                                        injected.disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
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

                                import static com.fasterxml.jackson.databind.SerializationFeature.WRITE_DATES_AS_TIMESTAMPS;
                                import static com.fasterxml.jackson.databind.SerializationFeature.WRITE_DURATIONS_AS_TIMESTAMPS;

                                class Test {
                                    ObjectMapper objectMapper(ObjectMapper injected) {
                                        injected.disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
                                        ObjectMapper mapper = new ObjectMapper();
                                        mapper.registerModule(new JavaTimeModule()).enable(WRITE_DATES_AS_TIMESTAMPS, WRITE_DURATIONS_AS_TIMESTAMPS);
                                        return mapper;
                                    }
                                }
                                """
                )
        );
    }

    @Test
    void keepDatesDisabledByHelper() {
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
                                        configure(mapper);
                                        mapper.registerModule(new JavaTimeModule());
                                        return mapper;
                                    }

                                    void configure(ObjectMapper m) {
                                        m.disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
                                    }
                                }
                                """,
                        """
                                import com.fasterxml.jackson.databind.ObjectMapper;
                                import com.fasterxml.jackson.databind.SerializationFeature;
                                import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;

                                import static com.fasterxml.jackson.databind.SerializationFeature.WRITE_DURATIONS_AS_TIMESTAMPS;

                                class Test {
                                    ObjectMapper objectMapper() {
                                        ObjectMapper mapper = new ObjectMapper();
                                        configure(mapper);
                                        mapper.registerModule(new JavaTimeModule()).enable(WRITE_DURATIONS_AS_TIMESTAMPS);
                                        return mapper;
                                    }

                                    void configure(ObjectMapper m) {
                                        m.disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
                                    }
                                }
                                """
                )
        );
    }

    @Test
    void keepDatesDisabledByHelperForField() {
        rewriteRun(
                //language=java
                java(
                        """
                                import com.fasterxml.jackson.databind.ObjectMapper;
                                import com.fasterxml.jackson.databind.SerializationFeature;
                                import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;

                                class Test {
                                    private final ObjectMapper mapper = new ObjectMapper();

                                    Test() {
                                        configure(this.mapper);
                                        this.mapper.registerModule(new JavaTimeModule());
                                    }

                                    void configure(ObjectMapper m) {
                                        m.disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
                                    }
                                }
                                """,
                        """
                                import com.fasterxml.jackson.databind.ObjectMapper;
                                import com.fasterxml.jackson.databind.SerializationFeature;
                                import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;

                                import static com.fasterxml.jackson.databind.SerializationFeature.WRITE_DURATIONS_AS_TIMESTAMPS;

                                class Test {
                                    private final ObjectMapper mapper = new ObjectMapper();

                                    Test() {
                                        configure(this.mapper);
                                        this.mapper.registerModule(new JavaTimeModule()).enable(WRITE_DURATIONS_AS_TIMESTAMPS);
                                    }

                                    void configure(ObjectMapper m) {
                                        m.disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
                                    }
                                }
                                """
                )
        );
    }

    @Test
    void keepDatesDisabledThroughAlias() {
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
                                        ObjectMapper alias = mapper;
                                        alias.disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
                                        mapper.registerModule(new JavaTimeModule());
                                        return mapper;
                                    }
                                }
                                """,
                        """
                                import com.fasterxml.jackson.databind.ObjectMapper;
                                import com.fasterxml.jackson.databind.SerializationFeature;
                                import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;

                                import static com.fasterxml.jackson.databind.SerializationFeature.WRITE_DURATIONS_AS_TIMESTAMPS;

                                class Test {
                                    ObjectMapper objectMapper() {
                                        ObjectMapper mapper = new ObjectMapper();
                                        ObjectMapper alias = mapper;
                                        alias.disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
                                        mapper.registerModule(new JavaTimeModule()).enable(WRITE_DURATIONS_AS_TIMESTAMPS);
                                        return mapper;
                                    }
                                }
                                """
                )
        );
    }

    @Test
    void enableOnBuilderWithFurtherConfiguration() {
        rewriteRun(
                //language=java
                java(
                        """
                                import com.fasterxml.jackson.databind.ObjectMapper;
                                import com.fasterxml.jackson.databind.SerializationFeature;
                                import com.fasterxml.jackson.databind.json.JsonMapper;
                                import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;

                                class Test {
                                    ObjectMapper objectMapper() {
                                        return JsonMapper.builder()
                                                .addModule(new JavaTimeModule())
                                                .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
                                                .build();
                                    }
                                }
                                """,
                        """
                                import com.fasterxml.jackson.databind.ObjectMapper;
                                import com.fasterxml.jackson.databind.SerializationFeature;
                                import com.fasterxml.jackson.databind.json.JsonMapper;
                                import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;

                                import static com.fasterxml.jackson.databind.SerializationFeature.WRITE_DURATIONS_AS_TIMESTAMPS;

                                class Test {
                                    ObjectMapper objectMapper() {
                                        return JsonMapper.builder()
                                                .addModule(new JavaTimeModule())
                                                .enable(WRITE_DURATIONS_AS_TIMESTAMPS)
                                                .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
                                                .build();
                                    }
                                }
                                """
                )
        );
    }

    @Test
    void enableOnceWhenRegisteringModulesTwice() {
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
                                        mapper.findAndRegisterModules();
                                        return mapper;
                                    }
                                }
                                """,
                        """
                                import com.fasterxml.jackson.databind.ObjectMapper;
                                import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;

                                import static com.fasterxml.jackson.databind.SerializationFeature.WRITE_DATES_AS_TIMESTAMPS;
                                import static com.fasterxml.jackson.databind.SerializationFeature.WRITE_DURATIONS_AS_TIMESTAMPS;

                                class Test {
                                    ObjectMapper objectMapper() {
                                        ObjectMapper mapper = new ObjectMapper();
                                        mapper.registerModule(new JavaTimeModule()).enable(WRITE_DATES_AS_TIMESTAMPS, WRITE_DURATIONS_AS_TIMESTAMPS);
                                        mapper.findAndRegisterModules();
                                        return mapper;
                                    }
                                }
                                """
                )
        );
    }

    @Test
    void enableOnceInChainRegisteringModulesTwice() {
        rewriteRun(
                //language=java
                java(
                        """
                                import com.fasterxml.jackson.databind.ObjectMapper;
                                import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;

                                class Test {
                                    ObjectMapper objectMapper() {
                                        return new ObjectMapper().findAndRegisterModules().registerModule(new JavaTimeModule());
                                    }
                                }
                                """,
                        """
                                import com.fasterxml.jackson.databind.ObjectMapper;
                                import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;

                                import static com.fasterxml.jackson.databind.SerializationFeature.WRITE_DATES_AS_TIMESTAMPS;
                                import static com.fasterxml.jackson.databind.SerializationFeature.WRITE_DURATIONS_AS_TIMESTAMPS;

                                class Test {
                                    ObjectMapper objectMapper() {
                                        return new ObjectMapper().findAndRegisterModules().enable(WRITE_DATES_AS_TIMESTAMPS, WRITE_DURATIONS_AS_TIMESTAMPS).registerModule(new JavaTimeModule());
                                    }
                                }
                                """
                )
        );
    }

    @Test
    void enableInKotlin() {
        rewriteRun(
                spec -> spec.parser(KotlinParser.builder().classpath(
                        "jackson-annotations",
                        "jackson-core",
                        "jackson-databind",
                        "jackson-datatype-jsr310")),
                //language=kotlin
                kotlin(
                        """
                                import com.fasterxml.jackson.databind.ObjectMapper
                                import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule

                                class Test {
                                    val mapper: ObjectMapper = ObjectMapper().registerModule(JavaTimeModule())
                                }
                                """,
                        """
                                import com.fasterxml.jackson.databind.ObjectMapper
                                import com.fasterxml.jackson.databind.SerializationFeature.WRITE_DATES_AS_TIMESTAMPS
                                import com.fasterxml.jackson.databind.SerializationFeature.WRITE_DURATIONS_AS_TIMESTAMPS
                                import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule

                                class Test {
                                    val mapper: ObjectMapper = ObjectMapper().registerModule(JavaTimeModule()).enable(WRITE_DATES_AS_TIMESTAMPS, WRITE_DURATIONS_AS_TIMESTAMPS)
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
        void featureConfiguredInAnotherCall() {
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
                                            configure(mapper, SerializationFeature.WRITE_DATES_AS_TIMESTAMPS, SerializationFeature.WRITE_DURATIONS_AS_TIMESTAMPS);
                                            return mapper;
                                        }

                                        void configure(ObjectMapper mapper, SerializationFeature... features) {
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

        @Test
        void featuresDisabledThroughStaticImports() {
            rewriteRun(
                    //language=java
                    java(
                            """
                                    import com.fasterxml.jackson.databind.ObjectMapper;
                                    import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;

                                    import static com.fasterxml.jackson.databind.SerializationFeature.WRITE_DATES_AS_TIMESTAMPS;
                                    import static com.fasterxml.jackson.databind.SerializationFeature.WRITE_DURATIONS_AS_TIMESTAMPS;

                                    class Test {
                                        ObjectMapper objectMapper() {
                                            ObjectMapper mapper = new ObjectMapper();
                                            mapper.registerModule(new JavaTimeModule());
                                            mapper.disable(WRITE_DATES_AS_TIMESTAMPS, WRITE_DURATIONS_AS_TIMESTAMPS);
                                            return mapper;
                                        }
                                    }
                                    """
                    )
            );
        }

        @Test
        void fieldReassignedFromElsewhere() {
            rewriteRun(
                    //language=java
                    java(
                            """
                                    import com.fasterxml.jackson.databind.ObjectMapper;
                                    import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;

                                    class Test {
                                        private ObjectMapper mapper = new ObjectMapper();

                                        void set(ObjectMapper injected) {
                                            mapper = injected;
                                        }

                                        void init() {
                                            mapper.registerModule(new JavaTimeModule());
                                        }
                                    }
                                    """
                    )
            );
        }
    }
}
