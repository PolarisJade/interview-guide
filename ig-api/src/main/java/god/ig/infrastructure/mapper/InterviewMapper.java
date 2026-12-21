package god.ig.infrastructure.mapper;

import god.ig.modules.interview.model.InterviewAnswerEntity;
import god.ig.modules.interview.model.InterviewSessionEntity;
import god.ig.modules.interview.vo.InterviewDetailVO;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.ReportingPolicy;

import java.util.List;
import java.util.function.Function;

@Mapper(componentModel = "spring", unmappedTargetPolicy = ReportingPolicy.IGNORE)
public interface InterviewMapper {

    // ========== InterviewDetailDTO 映射 ==========

    /**
     * InterviewSessionEntity 转换为 InterviewDetailDTO
     * 注意：questions, strengths, improvements, referenceAnswers, answers 需要在 Service 层处理
     */
    @Mapping(target = "status", expression = "java(session.getStatus().toString())")
    @Mapping(target = "evaluateStatus", expression = "java(session.getEvaluateStatus() != null ? session.getEvaluateStatus().name() : null)")
    @Mapping(target = "evaluateError", source = "session.evaluateError")
    @Mapping(target = "questions", source = "questions")
    @Mapping(target = "strengths", source = "strengths")
    @Mapping(target = "improvements", source = "improvements")
    @Mapping(target = "referenceAnswers", source = "referenceAnswers")
    @Mapping(target = "answers", source = "answers")
    InterviewDetailVO toDetailVO(
            InterviewSessionEntity session,
            List<Object> questions,
            List<String> strengths,
            List<String> improvements,
            List<Object> referenceAnswers,
            List<InterviewDetailVO.AnswerDetailVO> answers
    );


    // ========== AnswerDetailDTO 映射 ==========

    /**
     * InterviewAnswerEntity 转换为 AnswerDetailDTO
     * 注意：keyPoints 需要从 JSON 解析后传入
     */
    @Mapping(target = "keyPoints", source = "keyPoints")
    InterviewDetailVO.AnswerDetailVO toAnswerDetailVO(
            InterviewAnswerEntity entity,
            List<String> keyPoints
    );

    /**
     * 批量转换（需要在 Service 层处理 JSON）
     */
    default List<InterviewDetailVO.AnswerDetailVO> toAnswerDetailDTOList(
            List<InterviewAnswerEntity> entities,
            Function<InterviewAnswerEntity, List<String>> keyPointsExtractor
    ) {
        return entities.stream()
                .map(e -> toAnswerDetailVO(e, keyPointsExtractor.apply(e)))
                .toList();
    }
}
