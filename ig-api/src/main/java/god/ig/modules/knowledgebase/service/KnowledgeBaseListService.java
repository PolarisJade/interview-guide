package god.ig.modules.knowledgebase.service;

import god.ig.infrastructure.mapper.KnowledgeBaseMapper;
import god.ig.modules.knowledgebase.enums.VectorStatus;
import god.ig.modules.knowledgebase.model.KnowledgeBaseEntity;
import god.ig.modules.knowledgebase.repository.KnowledgeBaseRepository;
import god.ig.modules.knowledgebase.vo.KnowledgeBaseListItemVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * 知识库查询服务
 * 负责知识库列表和详情的查询
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class KnowledgeBaseListService {

    private final KnowledgeBaseRepository knowledgeBaseRepository;

    private final KnowledgeBaseMapper knowledgeBaseMapper;



    /**
     * 获取知识库列表（支持状态过滤和排序）
     *
     * @param vectorStatus 向量化状态，null 表示不过滤
     * @param sortBy 排序字段，null 或 "time" 表示按时间排序
     * @return 知识库列表
     */
    public List<KnowledgeBaseListItemVO> listKnowledgeBases(VectorStatus vectorStatus, String sortBy) {
        List<KnowledgeBaseEntity> entities;

        // 如果指定了状态，按状态过滤
        if (vectorStatus != null) {
            entities = knowledgeBaseRepository.findByVectorStatusOrderByUploadedAtDesc(vectorStatus);
        } else {
            // 否则获取所有知识库
            entities = knowledgeBaseRepository.findAllByOrderByUploadedAtDesc();
        }

        // 如果指定了排序字段，在内存中排序
        if (sortBy != null && !sortBy.isBlank() && !sortBy.equalsIgnoreCase("time")) {
            entities = sortEntities(entities, sortBy);
        }

        return knowledgeBaseMapper.toListItemVOList(entities);
    }


    /**
     * 在内存中对实体列表排序
     */
    private List<KnowledgeBaseEntity> sortEntities(List<KnowledgeBaseEntity> entities, String sortBy) {
        return switch (sortBy.toLowerCase()) {
            case "size" -> entities.stream()
                    .sorted((a, b) -> Long.compare(b.getFileSize(), a.getFileSize()))
                    .toList();
            case "access" -> entities.stream()
                    .sorted((a, b) -> Integer.compare(b.getAccessCount(), a.getAccessCount()))
                    .toList();
            case "question" -> entities.stream()
                    .sorted((a, b) -> Integer.compare(b.getQuestionCount(), a.getQuestionCount()))
                    .toList();
            default -> entities; // time 已经在数据库层面排序了
        };
    }
}
