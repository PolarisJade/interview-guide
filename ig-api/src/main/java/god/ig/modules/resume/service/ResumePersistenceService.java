package god.ig.modules.resume.service;

import god.ig.common.exception.BusinessException;
import god.ig.common.exception.ErrorCode;
import god.ig.infrastructure.mapper.ResumeMapper;
import god.ig.modules.interview.model.ResumeAnalysisResponse;
import god.ig.modules.resume.model.ResumeAnalysisEntity;
import god.ig.modules.resume.model.ResumeEntity;
import god.ig.modules.resume.repository.ResumeAnalysisRepository;
import god.ig.modules.resume.repository.ResumeRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.util.List;
import java.util.Optional;

/**
 * 简历历史服务
 * 简历历史和导出简历分析报告
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ResumePersistenceService {

    private final ObjectMapper objectMapper;
    private final ResumeMapper resumeMapper;

    private final ResumeRepository resumeRepository;
    private final ResumeAnalysisRepository resumeAnalysisRepository;

    /**
     * 获取所有简历列表
     */
    public List<ResumeEntity> getAllResumes() {
        return resumeRepository.findAll();
    }

    public Optional<ResumeEntity> findById(Long id) {
        return resumeRepository.findById(id);
    }

    /**
     * 删除简历及其所有关联数据
     * 包括：简历分析记录、面试会话（会自动删除面试答案）
     */
    @Transactional(rollbackFor = Exception.class)
    public void deleteResume(Long id) {
        Optional<ResumeEntity> resumeOpt = resumeRepository.findById(id);
        if (resumeOpt.isEmpty()) {
            throw new BusinessException(ErrorCode.RESUME_NOT_FOUND);
        }

        ResumeEntity resume = resumeOpt.get();
        //1. 删除所有的简历分析记录
        resumeAnalysisRepository.deleteAnalysesByResumeId(resume.getId());

        //2. 删除简历实体
        resumeRepository.delete(resume);
        log.info("简历删除成功: id={}， filename={}", id, resume.getOriginalFilename());
    }

    /**
     * 获取简历的所有评测记录
     */
    public List<ResumeAnalysisEntity> findAnalysesByResumeId(Long resumeId) {
        return resumeAnalysisRepository.findByResumeIdOrderByAnalyzedAtDesc(resumeId);
    }

    /**
     * 获取简历的最新评测结果（返回VO）
     */
    public Optional<ResumeAnalysisResponse> getLatestAnalysisAsVO(Long resumeId) {
        return getLastAnalysis(resumeId).map(this::entityToVO);
    }

    /**
     * 获取简历的最新评测结果
     */
    public Optional<ResumeAnalysisEntity> getLastAnalysis(Long resumeId) {
        return Optional.ofNullable(resumeAnalysisRepository.findFirstByResumeIdOrderByAnalyzedAtDesc(resumeId));
    }

    /**
     * 将实体转换为DTO
     */
    public ResumeAnalysisResponse entityToVO(ResumeAnalysisEntity entity) {
        try {
            List<String> strengths = objectMapper.readValue(
                    entity.getStrengthsJson() != null ? entity.getStrengthsJson() : "[]",
                    new TypeReference<>() {
                    }
            );
            List<ResumeAnalysisResponse.Suggestion> suggestions = objectMapper.readValue(
                    entity.getSuggestionsJson() != null ? entity.getSuggestionsJson() : "[]",
                    new TypeReference<>() {}
            );

            return new ResumeAnalysisResponse(
                    entity.getOverallScore(),
                    resumeMapper.toScoreDetail(entity),
                    entity.getSummary(),
                    strengths,
                    suggestions,
                    entity.getResume().getResumeText()
            );
        } catch (JacksonException e) {
            log.error("反序列化评测结果失败：{}", e.getMessage());
            throw new BusinessException(ErrorCode.RESUME_ANALYSIS_FAILED, "获取测评结果失败");
        }
    }
}
