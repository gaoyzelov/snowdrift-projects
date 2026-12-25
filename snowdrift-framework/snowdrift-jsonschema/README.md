# 动态配置 JSON Schema

导入 Snowdrift BOM 后添加 `com.snowdrift:snowdrift-jsonschema`。模块默认启用，分别提供可被同类型 Bean 替换的 `JsonSchemaGenerator` 和 `JsonSchemaValidator`。

```java
public class MailSettings {
    @NotNull
    @SchemaField(label = "发件人", order = 1)
    public String sender;
}
```

注入上述两个 Bean 后，用 `generator.generate(MailSettings.class)` 获取 Draft 2020-12 Schema，用 `validator.validate(json, MailSettings.class)` 校验单个 JSON 对象。校验失败会抛出 `BizException`。请确保字段对生成器可见，例如提供 getter，并用测试核对生成的 `properties` 和 `required`。

| 配置项 | 默认值 | 作用 |
| --- | --- | --- |
| `snowdrift.jsonschema.enabled` | true | 关闭时不注册上述两个默认 Bean |
| `snowdrift.jsonschema.cache-max-size` | 256 | 生成缓存和编译缓存各自的条目上限 |
| `snowdrift.jsonschema.cache-expire-after-access` | 1h | 条目最后一次访问后的空闲过期时间 |

单值字段可通过 `@SchemaField(selectProvider = Options.class, label = "选项")` 引用实现了 `SelectOptionProvider` 的 Spring Bean。没有可用选项时不会生成 `oneOf` 约束。

生成结果按配置类共享。热数据可能持续命中缓存，选项更新没有固定生效期限。仅使用可全局共享的选项，租户权限和实时可用性由业务在提交时另行校验。
