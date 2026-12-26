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

import org.junit.jupiter.api.Test;
import org.openrewrite.DocumentExample;
import org.openrewrite.InMemoryExecutionContext;
import org.openrewrite.kotlin.KotlinParser;
import org.openrewrite.test.RecipeSpec;
import org.openrewrite.test.RewriteTest;

import static org.openrewrite.kotlin.Assertions.kotlin;

class MigrateRegisterKotlinModuleTest implements RewriteTest {

    @Override
    public void defaults(RecipeSpec spec) {
        spec.recipe(new MigrateRegisterKotlinModule())
                .parser(KotlinParser.builder()
                        .classpathFromResources(new InMemoryExecutionContext(),
                                "jackson-annotations-2", "jackson-core-2", "jackson-databind-2", "jackson-module-kotlin-2"));
    }

    @DocumentExample
    @Test
    void registerModuleOnUpgradeToJackson3() {
        rewriteRun(
                spec -> spec.recipeFromResources("org.openrewrite.java.jackson.UpgradeJackson_2_3"),
                //language=kotlin
                kotlin(
                        """
                                import com.fasterxml.jackson.databind.ObjectMapper
                                import com.fasterxml.jackson.databind.json.JsonMapper
                                import com.fasterxml.jackson.module.kotlin.registerKotlinModule

                                class JacksonConfig {
                                    fun objectMapper(): ObjectMapper = JsonMapper().registerKotlinModule()
                                }
                                """,
                        """
                                import tools.jackson.databind.ObjectMapper
                                import tools.jackson.databind.json.JsonMapper
                                import tools.jackson.module.kotlin.kotlinModule

                                class JacksonConfig {
                                    fun objectMapper(): ObjectMapper = JsonMapper.builder()
                                        .addModule(kotlinModule())
                                        .build()
                                }
                                """
                )
        );
    }

    @Test
    void foldRegistrationOnVariableIntoBuilder() {
        rewriteRun(
                spec -> spec.recipeFromResources("org.openrewrite.java.jackson.UpgradeJackson_2_3"),
                //language=kotlin
                kotlin(
                        """
                                import com.fasterxml.jackson.databind.ObjectMapper
                                import com.fasterxml.jackson.databind.json.JsonMapper
                                import com.fasterxml.jackson.module.kotlin.registerKotlinModule

                                class JacksonConfig {
                                    fun objectMapper(): ObjectMapper {
                                        val mapper = JsonMapper()
                                        mapper.registerKotlinModule()
                                        return mapper
                                    }
                                }
                                """,
                        """
                                import tools.jackson.databind.ObjectMapper
                                import tools.jackson.databind.json.JsonMapper
                                import tools.jackson.module.kotlin.kotlinModule

                                class JacksonConfig {
                                    fun objectMapper(): ObjectMapper {
                                        return JsonMapper.builder()
                                            .addModule(kotlinModule())
                                            .build()
                                    }
                                }
                                """
                )
        );
    }

    @Test
    void registerKotlinModule() {
        rewriteRun(
                //language=kotlin
                kotlin(
                        """
                                import com.fasterxml.jackson.databind.ObjectMapper
                                import com.fasterxml.jackson.module.kotlin.registerKotlinModule

                                fun configure(mapper: ObjectMapper) {
                                    mapper.registerKotlinModule()
                                }
                                """,
                        """
                                import com.fasterxml.jackson.databind.ObjectMapper
                                import com.fasterxml.jackson.module.kotlin.kotlinModule

                                fun configure(mapper: ObjectMapper) {
                                    mapper.registerModule(kotlinModule())
                                }
                                """
                )
        );
    }

    @Test
    void dropRegistrationRepeatingJacksonObjectMapper() {
        rewriteRun(
                //language=kotlin
                kotlin(
                        """
                                import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
                                import com.fasterxml.jackson.module.kotlin.registerKotlinModule

                                class OrderTest {
                                    private val objectMapper = jacksonObjectMapper().registerKotlinModule()
                                }
                                """,
                        """
                                import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper

                                class OrderTest {
                                    private val objectMapper = jacksonObjectMapper()
                                }
                                """
                )
        );
    }

    @Test
    void keepInitializer() {
        rewriteRun(
                //language=kotlin
                kotlin(
                        """
                                import com.fasterxml.jackson.databind.ObjectMapper
                                import com.fasterxml.jackson.module.kotlin.KotlinFeature
                                import com.fasterxml.jackson.module.kotlin.registerKotlinModule

                                fun configure(mapper: ObjectMapper) {
                                    mapper.registerKotlinModule { enable(KotlinFeature.NullIsSameAsDefault) }
                                }
                                """,
                        """
                                import com.fasterxml.jackson.databind.ObjectMapper
                                import com.fasterxml.jackson.module.kotlin.KotlinFeature
                                import com.fasterxml.jackson.module.kotlin.kotlinModule

                                fun configure(mapper: ObjectMapper) {
                                    mapper.registerModule(kotlinModule { enable(KotlinFeature.NullIsSameAsDefault) })
                                }
                                """
                )
        );
    }
}
