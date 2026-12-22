package god.ig.modules.resume.service;

import god.ig.common.exception.BusinessException;
import god.ig.common.exception.ErrorCode;
import god.ig.infrastructure.export.PdfExportService;
import god.ig.infrastructure.mapper.InterviewMapper;
import god.ig.infrastructure.mapper.ResumeMapper;
import god.ig.modules.interview.service.InterviewPersistenceService;
import god.ig.modules.interview.vo.InterviewHistoryItemVO;
import god.ig.modules.resume.vo.ResumeAnalysisResponse;
import god.ig.modules.resume.model.ResumeAnalysisEntity;
import god.ig.modules.resume.vo.ResumeDetailVO;
import god.ig.modules.resume.model.ResumeEntity;
import god.ig.modules.resume.vo.ResumeListItemVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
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
public class ResumeHistoryService {

    private final ResumePersistenceService resumePersistenceService;
    private final PdfExportService pdfExportService;
    private final InterviewPersistenceService interviewPersistenceService;

    private final ResumeMapper resumeMapper;
    private final InterviewMapper interviewMapper;
    private final ObjectMapper objectMapper;


    /**
     * PDF导出结果
     */
    public record ExportResult(byte[] pdfBytes, String filename) {}


    /**
     * 获取所有简历列表
     */
    public List<ResumeListItemVO> getAllResumes() {
        List<ResumeEntity> resumes = resumePersistenceService.getAllResumes();

        return resumes.stream().map(resume -> {

            //使用MapStruct 映射
            return new ResumeListItemVO(
                    resume.getId(),
                    resume.getOriginalFilename(),
                    resume.getFileSize(),
                    resume.getUploadedAt(),
                    resume.getAccessCount(),
                    null,
                    null,
                    null,
                    resume.getAnalyzeStatus(),
                    resume.getAnalyzeError()
            );
        }).toList();
    }

    /**
     * 获取简历详情（包含分析历史）
     */
    public ResumeDetailVO getResumeDetail(Long id) {
        Optional<ResumeEntity> resumeOpt = resumePersistenceService.findById(id);
        if (resumeOpt.isEmpty()){
            throw new BusinessException(ErrorCode.RESUME_NOT_FOUND);
        }
        ResumeEntity resume = resumeOpt.get();

        //获取所有分析记录，使用 MapStruct 批量转换
        List<ResumeAnalysisEntity> analyses = resumePersistenceService.findAnalysesByResumeId(id);
        List<ResumeDetailVO.AnalysisHistoryVO> analysisHistory = resumeMapper.toAnalysisHistoryVOList(analyses, this::extractStrengths, this::extractSuggestions);

        // 使用 InterviewMapper 转换面试历史
        List<InterviewHistoryItemVO> interviewHistory = interviewMapper.toInterviewHistoryList(
                interviewPersistenceService.findByResumeId(id)
        );

        return new ResumeDetailVO(
                resume.getId(),
                resume.getOriginalFilename(),
                resume.getFileSize(),
                resume.getContentType(),
                resume.getStorageUrl(),
                resume.getUploadedAt(),
                resume.getAccessCount(),
                resume.getResumeText(),
                resume.getAnalyzeStatus(),
                resume.getAnalyzeError(),
                analysisHistory,
                interviewHistory
        );
    }

    /**
     * 导出简历分析报告为PDF
     */
    public ExportResult exportAnalysisPdf(Long resumeId) {
        Optional<ResumeEntity> resumeOpt = resumePersistenceService.findById(resumeId);
        if (resumeOpt.isEmpty()) {
            throw new BusinessException(ErrorCode.RESUME_NOT_FOUND);
        }

        ResumeEntity resume = resumeOpt.get();
        Optional<ResumeAnalysisResponse> analysisOpt = resumePersistenceService.getLatestAnalysisAsVO(resumeId);
        if (analysisOpt.isEmpty()) {
            throw new BusinessException(ErrorCode.RESUME_NOT_FOUND);
        }

        try {
            byte[] pdfBytes = pdfExportService.exportResumeAnalysis(resume, analysisOpt.get());
            String filename = "简历分析报告_" + resume.getOriginalFilename() + ".pdf";
            return new ExportResult(pdfBytes, filename);
        } catch (Exception e) {
            log.error("导出PDF失败：resumeId={}", resumeId, e);
            throw new BusinessException(ErrorCode.EXPORT_PDF_FAILED, "导出PDF失败：" + e.getMessage());
        }
    }

    /**
     * 从 JSON 提取 suggestions
     */
    private List<Object> extractSuggestions(ResumeAnalysisEntity entity) {
        try{
            if (entity.getSuggestionsJson() != null) {
                return objectMapper.readValue(entity.getSuggestionsJson(), new TypeReference<>() {});
            }
        }catch (JacksonException e) {
            log.error("解析 suggestions JSON 失败", e);
        }
        return List.of();
    }

    /**
     * 从 JSON 提取 strengths
     */
    private List<String> extractStrengths(ResumeAnalysisEntity entity) {
        try{
            if (entity.getStrengthsJson() != null) {
                return objectMapper.readValue(entity.getStrengthsJson(), new TypeReference<>() {});
            }
        }catch (JacksonException e) {
            log.error("解析 strengths JSON 失败", e);
        }
        return List.of();
    }
}
