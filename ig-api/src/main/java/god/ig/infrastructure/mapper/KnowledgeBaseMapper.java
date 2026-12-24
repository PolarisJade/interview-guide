package god.ig.infrastructure.mapper;

import god.ig.modules.knowledgebase.model.KnowledgeBaseEntity;
import god.ig.modules.knowledgebase.vo.KnowledgeBaseListItemVO;
import org.mapstruct.Mapper;
import org.mapstruct.MappingConstants;
import org.mapstruct.ReportingPolicy;

import java.util.List;

/**
 * 知识库实体到DTO的映射器
 * 使用MapStruct自动生成转换代码
 */
@Mapper(
        componentModel = MappingConstants.ComponentModel.SPRING,
        unmappedTargetPolicy = ReportingPolicy.IGNORE
)
public interface KnowledgeBaseMapper {

    /**
     * 将知识库实体转换为列表项DTO
     */
    KnowledgeBaseListItemVO toListItemVO(KnowledgeBaseEntity entity);

    /**
     * 将知识库实体列表转换为列表项DTO列表
     */
    List<KnowledgeBaseListItemVO> toListItemVOList(List<KnowledgeBaseEntity> entities);
}
