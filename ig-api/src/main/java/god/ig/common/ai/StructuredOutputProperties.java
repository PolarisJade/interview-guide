package god.ig.common.ai;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

@Data
@Component
@ConfigurationProperties(prefix = "app.ai.structured-output")
public class StructuredOutputProperties {

    private int structuredMaxAttempts = 2;
    private boolean structuredIncludeLastError = true;
    private boolean structuredRetryUseRepairPrompt = true;   // 结构化重试使用修复提示
    private boolean structuredRetryAppendStrictJsonInstruction = true;  // 结构化重试追加严格 JSON 指令
    private int structuredErrorMessageMaxLength = 200;
    private boolean structuredMetricsEnabled = true;    // 启用结构化指标
    private boolean structuredSchemaValidationEnabled = true;  // 启用结构化模式验证
}