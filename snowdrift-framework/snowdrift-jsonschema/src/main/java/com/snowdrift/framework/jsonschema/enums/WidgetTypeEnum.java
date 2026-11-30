package com.snowdrift.framework.jsonschema.enums;

import com.snowdrift.framework.base.enums.IEnum;
import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * 节点配置字段对应的前端控件类型。
 *
 * @author 83674
 * @date 2026/7/24
 * @description 用于 Schema 构建时告知前端使用何种控件渲染配置表单
 * @since 1.0.0
 */
@Getter
@AllArgsConstructor
public enum WidgetTypeEnum implements IEnum<String> {

    /** 文本输入框 */
    TEXT("text", "文本输入框"),
    NUMBER("number", "数字输入"),
    TEXTAREA("textarea", "多行文本域"),
    SELECT("select", "下拉选择"),
    SWITCH("switch", "开关"),
    RADIO("radio", "单选框"),
    CHECKBOX("checkbox", "复选框"),
    SLIDER("slider", "滑块"),
    PASSWORD("password", "密码输入框"),
    UPLOAD("upload", "文件上传"),
    CODE("code", "代码编辑器"),
    JSON("json", "JSON 编辑器"),
    PROMPT("prompt", "提示词编辑器");

    private final String code;
    private final String note;
}
