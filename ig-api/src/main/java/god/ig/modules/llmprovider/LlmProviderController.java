package god.ig.modules.llmprovider;

import god.ig.common.result.Result;
import god.ig.modules.llmprovider.dto.CreateProviderRequest;
import god.ig.modules.llmprovider.dto.DefaultProviderDTO;
import god.ig.modules.llmprovider.vo.ProviderTestResult;
import god.ig.modules.llmprovider.dto.UpdateProviderRequest;
import god.ig.modules.llmprovider.service.LlmProviderConfigService;
import god.ig.modules.llmprovider.vo.DefaultProviderVO;
import god.ig.modules.llmprovider.vo.ProviderVO;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@Slf4j
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/llm-provider")
public class LlmProviderController {

    private final LlmProviderConfigService llmProviderConfigService;

    @GetMapping("/list")
    public Result<List<ProviderVO>> listProviders() {
        return Result.success(llmProviderConfigService.listProviders());
    }

    @PutMapping("/{id}")
    public Result<Void> updateProvider(@PathVariable String id, @RequestBody UpdateProviderRequest request) {
        llmProviderConfigService.updateProvider(id, request);
        return Result.success();
    }

    @PostMapping
    public Result<Void> createProvider(@RequestBody @Valid CreateProviderRequest request) {
        llmProviderConfigService.createProvider(request);
        return Result.success();
    }

    @GetMapping("/default-provider")
    public Result<DefaultProviderVO> getDefaultProvider() {
        return Result.success(llmProviderConfigService.getDefaultProvider());
    }

    @PutMapping("/default-provider")
    public Result<Void> updateDefaultProvider(@RequestBody DefaultProviderVO request) {
        llmProviderConfigService.updateDefaultProvider(request);
        return Result.success();
    }

    @PostMapping("/{id}/test")
    public Result<ProviderTestResult> testProvider(@PathVariable String id) {
        return Result.success(llmProviderConfigService.testProvider(id));
    }

    @DeleteMapping("/{id}")
    public Result<Void> deleteProvider(@PathVariable String id) {
        llmProviderConfigService.deleteProvider(id);
        return Result.success();
    }

    @GetMapping("/{id}")
    public Result<ProviderVO> getProvider(@PathVariable String id) {
        return Result.success(llmProviderConfigService.getProvider(id));
    }

    @PostMapping("/reload")
    public Result<Void> reloadProviders() {
        llmProviderConfigService.reloadProviders();
        return Result.success();
    }

    @PutMapping("/default-embedding-provider")
    public Result<Void> updateDefaultEmbeddingProvider(@RequestBody DefaultProviderDTO request) {
        llmProviderConfigService.updateDefaultEmbeddingProvider(request);
        return Result.success();
    }
}
