package god.ig.modules.llmprovider.service;

import god.ig.common.ai.LlmProviderRegistry;
import god.ig.common.exception.BusinessException;
import god.ig.common.exception.ErrorCode;
import god.ig.common.transaction.TransactionalExecutor;
import god.ig.modules.llmprovider.dto.UpdateProviderRequest;
import god.ig.modules.llmprovider.model.LlmProviderEntity;
import god.ig.modules.llmprovider.repository.LlmProviderRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

@Slf4j
@Service
@RequiredArgsConstructor
public class LlmProviderConfigService {

    private final LlmProviderRepository llmProviderRepository;
    private final LlmProviderRegistry llmProviderRegistry;
    private final TransactionalExecutor transactionalExecutor;

    public void updateProvider(String id, UpdateProviderRequest request) {
        if (!StringUtils.hasText(request.model())) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "模型名不能为空");
        }

        transactionalExecutor.run(() -> {
            LlmProviderEntity provider = llmProviderRepository.findById(id)
                    .orElseThrow(() -> new BusinessException(
                            ErrorCode.PROVIDER_NOT_FOUND, "Provider 不存在：" + id));

            provider.setModel(request.model().trim());
            llmProviderRepository.save(provider);
        });

        llmProviderRegistry.reload();
    }
}
