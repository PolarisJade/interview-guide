package god.ig.modules.interview;

import god.ig.common.result.Result;
import god.ig.modules.interview.dto.CreateInterviewRequest;
import god.ig.modules.interview.dto.SubmitAnswerRequest;
import god.ig.modules.interview.service.*;
import god.ig.modules.interview.vo.*;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

@Slf4j
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/interview")
public class InterviewController {

    private final InterviewSessionService interviewSessionService;
    private final InterviewPersistenceService persistenceService;
    private final InterviewHistoryService historyService;

    /**
     * 创建面试会话
     */
    @PostMapping("/sessions")
    public Result<InterviewSessionVO> createSession(@RequestBody CreateInterviewRequest request) {
        log.info("创建面试会话，题目数量: {}", request.questionCount());
        InterviewSessionVO session = interviewSessionService.createSession(request);
        return Result.success(session);
    }

    /**
     * 获取当前问题
     */
    @GetMapping("/sessions/{sessionId}/question")
    public Result<Map<String, Object>> getCurrentQuestion(@PathVariable String sessionId) {
        return Result.success(interviewSessionService.getCurrentQuestionResponse(sessionId));
    }

    /**
     * 提交答案
     */
    @PostMapping("/sessions/{sessionId}/answers")
    public Result<SubmitAnswerResponse> submitAnswer(
            @PathVariable String sessionId,
            @RequestBody Map<String, Object> body
    ) {
        Integer questionIndex = (Integer) body.get("questionIndex");
        String answer = (String) body.get("answer");
        log.info("提交答案: 会话{}, 问题{}", sessionId, questionIndex);
        SubmitAnswerRequest request = new SubmitAnswerRequest(sessionId, questionIndex, answer);
        SubmitAnswerResponse response = interviewSessionService.submitAnswer(request);
        return Result.success(response);
    }

    /**
     * 生成面试报告
     */
    @GetMapping("/sessions/{sessionId}/report")
    public Result<InterviewReportVO> getReport(@PathVariable String sessionId) {
        log.info("生成面试报告: {}", sessionId);
        InterviewReportVO report = interviewSessionService.generateReport(sessionId);
        return Result.success(report);
    }

    /**
     * 获取会话信息
     */
    @GetMapping("/sessions/{sessionId}")
    public Result<InterviewSessionVO> getSession(@PathVariable String sessionId) {
        InterviewSessionVO session = interviewSessionService.getSession(sessionId);
        return Result.success(session);
    }

    /**
     * 列出所有面试会话（用于面试记录页）
     */
    @GetMapping("/sessions")
    public Result<List<SessionListItemVO>> listSessions() {
        List<SessionListItemVO> items = persistenceService.findAll().stream()
                .map(SessionListItemVO::from)
                .toList();
        return Result.success(items);
    }

    /**
     * 获取面试会话详情
     * GET /api/interview/sessions/{sessionId}/details
     */
    @GetMapping("/sessions/{sessionId}/details")
    public Result<InterviewDetailVO> getInterviewDetail(@PathVariable String sessionId) {
        InterviewDetailVO detail = historyService.getInterviewDetail(sessionId);
        return Result.success(detail);
    }

    /**
     * 导出面试报告为PDF
     */
    @GetMapping("/sessions/{sessionId}/export")
    public ResponseEntity<byte[]> exportInterviewPdf(@PathVariable String sessionId) {
        try {
            byte[] pdfBytes = historyService.exportInterviewPdf(sessionId);
            String filename = URLEncoder.encode("模拟面试报告_" + sessionId + ".pdf",
                    StandardCharsets.UTF_8);

            return ResponseEntity.ok()
                    .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename*=UTF-8''" + filename)
                    .contentType(MediaType.APPLICATION_PDF)
                    .body(pdfBytes);
        } catch (Exception e) {
            log.error("导出PDF失败", e);
            return ResponseEntity.internalServerError().build();
        }
    }

    /**
     * 删除面试会话
     */
    @DeleteMapping("/sessions/{sessionId}")
    public Result<Void> deleteInterview(@PathVariable String sessionId) {
        log.info("删除面试会话: {}", sessionId);
        persistenceService.deleteSessionBySessionId(sessionId);
        return Result.success();
    }

    /**
     * 提前交卷
     */
    @PostMapping("/sessions/{sessionId}/complete")
    public Result<Void> completeInterview(@PathVariable String sessionId) {
        log.info("提前交卷: {}", sessionId);
        interviewSessionService.completeInterview(sessionId);
        return Result.success();
    }

    /**
     * 暂存答案（不进入下一题）
     */
    @PutMapping("/sessions/{sessionId}/answers")
    public Result<Void> saveAnswer(
            @PathVariable String sessionId,
            @RequestBody Map<String, Object> body) {
        Integer questionIndex = (Integer) body.get("questionIndex");
        String answer = (String) body.get("answer");
        log.info("暂存答案: 会话{}, 问题{}", sessionId, questionIndex);
        SubmitAnswerRequest request = new SubmitAnswerRequest(sessionId, questionIndex, answer);
        interviewSessionService.saveAnswer(request);
        return Result.success(null);
    }

    /**
     * 查找未完成的面试会话
     * GET /api/interview/sessions/unfinished/{resumeId}
     */
    @GetMapping("/api/interview/sessions/unfinished/{resumeId}")
    public Result<InterviewSessionVO> findUnfinishedSession(@PathVariable Long resumeId) {
        return Result.success(interviewSessionService.findUnfinishedSessionOrThrow(resumeId));
    }
}
