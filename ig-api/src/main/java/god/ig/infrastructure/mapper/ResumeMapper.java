package god.ig.infrastructure.mapper;

import god.ig.modules.interview.model.ResumeAnalysisResponse;
import god.ig.modules.resume.model.ResumeAnalysisEntity;
import god.ig.modules.resume.model.ResumeDetailVO;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.Named;
import org.mapstruct.ReportingPolicy;

import java.util.List;
import java.util.function.Function;

/**
 * 简历相关的对象映射器
 * 使用MapStruct自动生成转换代码
 * <p>
 * 注意：JSON字段(strengthsJson, suggestionsJson)需要在Service层手动处理
 */
@Mapper(componentModel = "spring", unmappedTargetPolicy = ReportingPolicy.IGNORE)
public interface ResumeMapper {

    @Named("nullToZero")
    default int nullToZero(Integer value) {
        return value == null ? 0 : value;
    }

    /**
     * 批量转换（需要在 Service 层处理 JSON）
     */
    default List<ResumeDetailVO.AnalysisHistoryVO> toAnalysisHistoryVOList(
            List<ResumeAnalysisEntity>  entities,
            Function<ResumeAnalysisEntity, List<String>> strengthExtractor,
            Function<ResumeAnalysisEntity, List<Object>> suggestionsExtractor
    ) {
        return entities.stream()
                .map(e -> toAnalysisHistoryVO(e, strengthExtractor.apply(e), suggestionsExtractor.apply(e)))
                .toList();
    }

    // ========== AnalysisHistoryDTO 映射 ==========

    /**
     * ResumeAnalysisEntity 转换为 AnalysisHistoryDTO
     * 注意：strengths 和 suggestions 需要在 Service 层从 JSON 解析后传入
     */
    @Mapping(target = "strengths", source = "strengths")
    @Mapping(target = "suggestions", source = "suggestions")
    ResumeDetailVO.AnalysisHistoryVO toAnalysisHistoryVO(
            ResumeAnalysisEntity entity,
            List<String> strengths,
            List<Object> suggestions
    );

    // ========== ScoreDetail 映射 ==========

    /**
     * 将实体基础字段映射到DTO的ScoreDetail
     */
    @Mapping(target = "contentScore", source = "contentScore", qualifiedByName = "nullToZero")
    @Mapping(target = "structureScore", source = "structureScore", qualifiedByName = "nullToZero")
    @Mapping(target = "skillMatchScore", source = "skillMatchScore", qualifiedByName = "nullToZero")
    @Mapping(target = "expressionScore", source = "expressionScore", qualifiedByName = "nullToZero")
    @Mapping(target = "projectScore", source = "projectScore", qualifiedByName = "nullToZero")
    ResumeAnalysisResponse.ScoreDetail toScoreDetail(ResumeAnalysisEntity entity);


    // ========== ResumeAnalysisEntity 创建映射 ==========

    /**
     * 从 ResumeAnalysisResponse 创建 ResumeAnalysisEntity
     * 注意：JSON 字段和 Resume 关联需要在 Service 层设置
     */
    @Mapping(target = "id", ignore = true)
    @Mapping(target = "resume", ignore = true)
    @Mapping(target = "strengthsJson", ignore = true)
    @Mapping(target = "suggestionsJson", ignore = true)
    @Mapping(target = "analyzedAt", ignore = true)
    @Mapping(target = "contentScore", source = "scoreDetail.contentScore")
    @Mapping(target = "structureScore", source = "scoreDetail.structureScore")
    @Mapping(target = "skillMatchScore", source = "scoreDetail.skillMatchScore")
    @Mapping(target = "expressionScore", source = "scoreDetail.expressionScore")
    @Mapping(target = "projectScore", source = "scoreDetail.projectScore")
    ResumeAnalysisEntity toAnalysisEntity(ResumeAnalysisResponse response);
}
