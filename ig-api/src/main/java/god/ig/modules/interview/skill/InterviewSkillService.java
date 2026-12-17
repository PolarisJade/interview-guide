package god.ig.modules.interview.skill;

import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 *
 * 面试方向 Skill 管理：分类分配、References 注入、自定义 Skill 构建。
 * 与 SkillsTool 互补：SkillsTool 负责 LLM 按需加载 persona（SKILL.md body），
 * 本类负责后端解析分类配置（skill.meta.yml）并批量注入 references 到 Prompt。
 */
@Slf4j
@Service
public class InterviewSkillService {


    public record CategoryDTO(
            String key,
            String label,
            String priority,
            String ref,
            Boolean shared
    ) {}

    public record SkillDTO(
            String id,
            String name,
            String description,
            List<SkillCategoryDTO> categories,
            boolean isPreset,
            String sourceJd,
            String persona,
            DisplayDTO display
    ) {}

    public record DisplayDTO(
            String icon,
            String gradient,
            String iconBg,
            String iconColor
    ) {}

    /**
     * 预设 Skill 分类（可携带 references 绑定信息）
     */
    public record SkillCategoryDTO(
            String key,
            String label,
            String priority,
            String ref,
            boolean shared
    ) {}


}
