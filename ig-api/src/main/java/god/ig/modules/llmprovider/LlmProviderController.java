package god.ig.modules.llmprovider;

import god.ig.common.result.Result;
import god.ig.modules.llmprovider.dto.UpdateProviderRequest;
import god.ig.modules.llmprovider.service.LlmProviderConfigService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.*;

@Slf4j
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/llm-provider")
public class LlmProviderController {

    private final LlmProviderConfigService llmProviderConfigService;

    @PutMapping("/{id}")
    public Result<Void> updateProvider(@PathVariable String id,
                                       @RequestBody UpdateProviderRequest request) {
        llmProviderConfigService.updateProvider(id, request);
        return Result.success();
    }
}
