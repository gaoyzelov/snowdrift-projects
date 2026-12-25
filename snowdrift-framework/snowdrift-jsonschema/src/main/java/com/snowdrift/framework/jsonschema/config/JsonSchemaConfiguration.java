package com.snowdrift.framework.jsonschema.config;

import com.snowdrift.framework.base.exception.BizException;
import com.snowdrift.framework.jsonschema.model.SelectOption;
import com.snowdrift.framework.jsonschema.properties.JsonSchemaProperties;
import com.snowdrift.framework.jsonschema.support.JsonSchemaGenerator;
import com.snowdrift.framework.jsonschema.support.JsonSchemaValidator;
import com.snowdrift.framework.jsonschema.support.SelectOptionProvider;
import org.springframework.beans.BeansException;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;

import java.util.List;

/**
 * 动态配置 Schema 自动配置。
 *
 * <p>{@code snowdrift.jsonschema.enabled=false} 时整个模块不装配，业务注入
 * {@link JsonSchemaGenerator} 会直接失败，而不是拿到一个「永远报错」的空壳 Bean。
 *
 * <p>动态枚举以 {@link SelectOptionProvider} 的 Class 为键、在<b>每次生成 Schema 时</b>从容器取 Bean：
 * 提供者拿到的是单例，取用成本可以忽略，换来的是「选项跟着数据源实时变化」——
 * 预热到启动期的代价是新增的选项要等重启才可见。
 *
 * @author 83674
 * @since 1.0.0
 */
@AutoConfiguration
@ConditionalOnProperty(prefix = "snowdrift.jsonschema", name = "enabled", havingValue = "true", matchIfMissing = true)
@EnableConfigurationProperties(JsonSchemaProperties.class)
public class JsonSchemaConfiguration {

    /**
     * Schema 生成器
     *
     * @param properties 配置项
     * @param context    容器，用于解析 {@link SelectOptionProvider}
     * @return 生成器
     */
    @Bean
    @ConditionalOnMissingBean
    public JsonSchemaGenerator jsonSchemaGenerator(JsonSchemaProperties properties, ApplicationContext context) {
        return new JsonSchemaGenerator(properties, providerClass -> optionsOf(context, providerClass));
    }

    /**
     * Schema 校验器
     *
     * @param properties      配置项
     * @param schemaGenerator Schema 生成器
     * @return 校验器
     */
    @Bean
    @ConditionalOnMissingBean
    public JsonSchemaValidator jsonSchemaValidator(JsonSchemaProperties properties,
                                                   JsonSchemaGenerator schemaGenerator) {
        return new JsonSchemaValidator(properties, schemaGenerator);
    }

    /**
     * 从容器取枚举选项
     *
     * <p>提供者不是 Bean 时给出可定位的提示：注解上只写了 Class，编译器无法校验它是否被注册，
     * 容器抛出的 {@code NoSuchBeanDefinitionException} 会带一大段英文上下文，直接透传对使用者没有帮助。
     *
     * @param context       容器
     * @param providerClass 提供者类型
     * @return 选项列表，提供者返回 null 时按空列表处理
     */
    private static List<SelectOption> optionsOf(ApplicationContext context,
                                                Class<? extends SelectOptionProvider> providerClass) {
        SelectOptionProvider provider;
        try {
            provider = context.getBean(providerClass);
        } catch (BeansException e) {
            throw new BizException("未找到枚举提供者 " + providerClass.getName()
                    + "，请将其注册为 Spring Bean 后再使用 @SchemaField(selectProvider = ...)", e);
        }
        List<SelectOption> options = provider.getOptions();
        return options == null ? List.of() : options;
    }
}
