package god.ig.modules.resume.model;

import jakarta.persistence.*;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 简历评测结果实体
 * Resume Analysis Entity
 */
@Data
@Entity
@Table(name = "resume_analyses")
public class ResumeAnalysisEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    //关联的简历
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "resume_id", nullable = false)
    private ResumeEntity resume;

    //总分（0~100）
    private Integer overallScore;

    //各维度评分
    private Integer contentScore;           //内容评分（0~25）
    private Integer structureScore;         //结构评分（0~25）
    private Integer skillMatchScore;        //技能匹配评分（0~25）
    private Integer expressionScore;        //表达评分（0~25）
    private Integer projectScore;           //项目评分（0~25）

    //简历摘要
    @Column(columnDefinition = "TEXT")
    private String summary;

    //优点列表
    @Column(columnDefinition = "TEXT")
    private String strengthsJson;

    //改进建议列表
    @Column(columnDefinition = "TEXT")
    private String suggestionsJson;

    //评测时间
    @Column(nullable = false)
    private LocalDateTime analyzedAt;

    @PrePersist
    protected void onCreate() {
        analyzedAt = LocalDateTime.now();
    }
}
