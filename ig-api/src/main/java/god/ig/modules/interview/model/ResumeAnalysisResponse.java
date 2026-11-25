package god.ig.modules.interview.model;

import java.util.List;

/**
 * 简历分析响应VO
 */
public record ResumeAnalysisResponse(
        //总分（0~100）
        int overallScore,

        //各维度评分
        ScoreDetail scoreDetail,

        //简历摘要
        String summary,

        //优点列表
        List<String> strengths,

        //改进建议列表
        List<Suggestion> suggestions,

        //原始简历文本
        String originalText


) {
    /**
     * 各维度评分详情
     */
    public record ScoreDetail(
            int contentScore,               //内容评分（0~25）
            int structureScore,             //结构评分（0~25）
            int skillMatchScore,            //技能匹配评分（0~25）
            int expressionScore,            //表达评分（0~25）
            int projectScore                //项目评分（0~25）
    ) {}

    /**
     * 改进建议
     */
    public record Suggestion(
            String category,               //类别
            String priority,               //优先级
            String issue,                  //问题
            String recommendation           //建议
    ){}
}
