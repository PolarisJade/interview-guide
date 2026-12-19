package god.ig.modules.interview;

import god.ig.common.result.Result;
import god.ig.modules.interview.dto.CreateInterviewRequest;
import god.ig.modules.interview.dto.SubmitAnswerRequest;
import god.ig.modules.interview.service.AnswerEvaluationService;
import god.ig.modules.interview.service.InterviewQuestionService;
import god.ig.modules.interview.service.InterviewSessionService;
import god.ig.modules.interview.vo.InterviewQuestionVO;
import god.ig.modules.interview.vo.InterviewReportVO;
import god.ig.modules.interview.vo.InterviewSessionVO;
import god.ig.modules.interview.vo.SubmitAnswerResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@Slf4j
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/interview")
public class InterviewController {

    private final InterviewQuestionService interviewQuestionService;
    private final InterviewSessionService interviewSessionService;

    @GetMapping("/question-test/{resumeId}")
    public Result<List<InterviewQuestionVO>> questionTest(@PathVariable Long resumeId) {
        return Result.success(interviewQuestionService.generateQuestions(resumeId));
    }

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

    private final AnswerEvaluationService answerEvaluationService;

    @PostMapping("/sessions/{sessionId}/evaluation-test")
    public Result<InterviewReportVO> evaluationTest(@PathVariable String sessionId) {
        return Result.success(answerEvaluationService.evaluateInterview(sessionId));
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
}
