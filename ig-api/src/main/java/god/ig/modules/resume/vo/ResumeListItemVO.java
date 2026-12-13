package god.ig.modules.resume.vo;

import god.ig.common.model.AsyncTaskStatus;

import java.time.LocalDateTime;

/**
 * 简历列表项DTO
 */
public record ResumeListItemVO(
        Long id,
        String filename,
        Long fileSize,
        LocalDateTime uploadedAt,
        Integer accessCount,
        Integer latestScore,
        LocalDateTime lastAnalyzedAt,
        Integer interviewCount,
        AsyncTaskStatus analyzeStatus,
        String analyzeError
) {}
