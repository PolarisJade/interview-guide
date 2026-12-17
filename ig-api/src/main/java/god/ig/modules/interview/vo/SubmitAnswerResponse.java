package god.ig.modules.interview.vo;

/**
 * 提交答案响应
 */
public record SubmitAnswerResponse(
    boolean hasNextQuestion,
    InterviewQuestionVO nextQuestion,
    int currentIndex,
    int totalQuestions
) {}