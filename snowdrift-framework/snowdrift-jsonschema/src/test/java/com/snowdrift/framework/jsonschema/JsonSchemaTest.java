package com.snowdrift.framework.jsonschema;

import com.snowdrift.framework.base.exception.BizException;
import com.snowdrift.framework.base.result.ResultCode;
import com.snowdrift.framework.jsonschema.annotation.SchemaField;
import com.snowdrift.framework.jsonschema.config.JsonSchemaConfiguration;
import com.snowdrift.framework.jsonschema.model.SelectOption;
import com.snowdrift.framework.jsonschema.properties.JsonSchemaProperties;
import com.snowdrift.framework.jsonschema.support.JsonSchemaGenerator;
import com.snowdrift.framework.jsonschema.support.JsonSchemaValidator;
import com.snowdrift.framework.jsonschema.support.SelectOptionProvider;
import jakarta.validation.constraints.NotNull;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

class JsonSchemaTest {
    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(JsonSchemaConfiguration.class);

    static class Settings {
        @NotNull
        @SchemaField(label = "名称")
        public String name;
    }

    static class Choice {
        @SchemaField(label = "选项", selectProvider = Options.class)
        public Object value;
    }

    static class Options implements SelectOptionProvider {
        public List<SelectOption> getOptions() {
            return List.of(SelectOption.of("整数", 1), SelectOption.of("文本", "1"),
                    SelectOption.of("重复", 1));
        }
    }

    @Test
    void switchDisablesBothBeans() {
        runner.withPropertyValues("snowdrift.jsonschema.enabled=false").run(context ->
                assertThat(context).doesNotHaveBean(JsonSchemaGenerator.class)
                        .doesNotHaveBean(JsonSchemaValidator.class));
    }

    @Test
    void optionsKeepJsonTypesAndRemoveDuplicates() {
        runner.withBean(Options.class).run(context -> {
            var validator = context.getBean(JsonSchemaValidator.class);
            validator.validate("{\"value\":1}", Choice.class);
            validator.validate("{\"value\":\"1\"}", Choice.class);
            assertThrows(BizException.class, () -> validator.validate("{\"value\":2}", Choice.class));
        });
    }

    @Test
    void customGeneratorTakesPrecedence() {
        var generator = new JsonSchemaGenerator(new JsonSchemaProperties(), ignored -> List.of());
        runner.withBean(JsonSchemaGenerator.class, () -> generator).run(context -> {
            assertThat(context).hasSingleBean(JsonSchemaGenerator.class);
            assertThat(context.getBean(JsonSchemaGenerator.class)).isSameAs(generator);
            var validator = context.getBean(JsonSchemaValidator.class);
            validator.validate("{\"name\":\"ok\"}", Settings.class);
            assertThat(assertThrows(BizException.class, () -> validator.validate("{}", Settings.class)))
                    .hasMessageContaining("name");
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"null", "[]", "{", "{'name':'x'}", "{\"name\":1}", "{\"name\":\"ok\"} {}"})
    void invalidInputIsClientError(String json) {
        var properties = new JsonSchemaProperties();
        var validator = new JsonSchemaValidator(properties, new JsonSchemaGenerator(properties, ignored -> List.of()));
        var error = assertThrows(BizException.class, () -> validator.validate(json, Settings.class));
        assertThat(error.getCode()).isEqualTo(ResultCode.BAD_REQUEST.code());
    }
}
