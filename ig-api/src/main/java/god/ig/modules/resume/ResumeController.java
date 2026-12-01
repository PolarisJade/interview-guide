package god.ig.modules.resume;

import god.ig.common.result.Result;
import god.ig.modules.resume.model.ResumeDetailVO;
import god.ig.modules.resume.model.ResumeListItemVO;
import god.ig.modules.resume.service.ResumeDeleteService;
import god.ig.modules.resume.service.ResumeHistoryService;
import god.ig.modules.resume.service.ResumeUploadService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ContentDisposition;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.NoSuchAlgorithmException;
import java.util.List;
import java.util.Map;

@Slf4j
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/resumes")
public class ResumeController {

    private final ResumeUploadService resumeUploadService;
    private final ResumeHistoryService resumeHistoryService;
    private final ResumeDeleteService resumeDeleteService;

    @PostMapping("upload")
    public Result<Map<String, Object>> upload(@RequestParam("file")MultipartFile file) throws NoSuchAlgorithmException, IOException {
        Map<String, Object> result = resumeUploadService.uploadAndAnalyze(file);
        boolean duplicate = (Boolean) result.get("duplicate");
        if (duplicate) {
            return Result.success("检测到相同简历，已返回历史分析结果",result);
        }
        return Result.success(result);
    }

    /**
     * 获取所有简历列表
     */
    @GetMapping
    public Result<List<ResumeListItemVO>> getAllResumes() {
        List<ResumeListItemVO> resumes = resumeHistoryService.getAllResumes();
        return Result.success(resumes);
    }

    /**
     * 获取简历详情（包含分析历史）
     */
    @GetMapping("/{id}/detail")
    public Result<ResumeDetailVO> getResumeDetail(@PathVariable Long id){
        return Result.success(resumeHistoryService.getResumeDetail(id));
    }

    /**
     * 删除简历
     *
     * @param id 简历ID
     * @return 删除结果
     */
    @DeleteMapping("/{id}")
    public Result<Void> deleteResume(@PathVariable Long id) {
        resumeDeleteService.deleteResume(id);
        return Result.success();
    }

    /**
     * 导出简历分析报告为PDF
     */
    @GetMapping("/{id}/export")
    public ResponseEntity<byte[]> exportAnalysisPdf(@PathVariable Long id) {
        try {
            ResumeHistoryService.ExportResult result = resumeHistoryService.exportAnalysisPdf(id);
            ContentDisposition disposition = ContentDisposition.attachment()
                    .filename(result.filename(), StandardCharsets.UTF_8)
                    .build();

            return ResponseEntity.ok()
                    .headers(headers -> headers.setContentDisposition(disposition))
                    .contentType(MediaType.APPLICATION_PDF)
                    .body(result.pdfBytes());
        } catch (Exception e) {
            log.error("导出PDF失败：resumeId={}", id, e);
            return ResponseEntity.internalServerError().build();
        }
    }

    /**
     * 重新分析简历（手动重试）
     * 用于分析失败后的重试
     *
     * @param id 简历ID
     * @return 结果
     */
    @PostMapping("/{id}/reanalyze")
    public Result<Void> reanalyze(@PathVariable Long id) {
        resumeUploadService.reanalyze(id);
        return Result.success(null);
    }
}
