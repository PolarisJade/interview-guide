package god.ig.modules.interview.skill;

import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.function.Predicate;

/**
 *
 * 面试方向 Skill 管理：分类分配、References 注入、自定义 Skill 构建。
 * 与 SkillsTool 互补：SkillsTool 负责 LLM 按需加载 persona（SKILL.md body），
 * 本类负责后端解析分类配置（skill.meta.yml）并批量注入 references 到 Prompt。
 */
@Slf4j
@Service
public class InterviewSkillService {

    public static final String CUSTOM_SKILL_ID = "custom";

    private static final int MIN_JD_LENGTH = 50;
    private static final int MAX_CATEGORY_LABEL_LENGTH = 50;
    private static final int MAX_CATEGORY_KEY_LENGTH = 50;

    private static final int MAX_EVALUATION_REFERENCE_SECTION_CHARS = 6000;


    /**
     * 构建自定义skill
     * 从 JD 解析结果构建自定义 SkillDTO。
     * 遍历 customCategories，尝试在 categoryRefIndex 中匹配参考文件。
     */
    public SkillDTO buildCustomSkill(List<CategoryDTO> customCategories, String jdText) {
        /*customCategories.stream()
                .filter(cat -> cat.key() != null && cat.label() != null)
                .map(cat -> {
                    String safeKey = sanitizeCategoryKey(cat.key());
                })*/
        return null;
    }

    public SkillDTO getSkill(String skillId) {
        /*InterviewSkillProperties.SkillDefinition preset = presetRegistry.get(skillId);
        if (preset != null) {
            return toSkillDTO(skillId, preset);
        }
        throw new BusinessException(ErrorCode.BAD_REQUEST, "未找到面试主题: " + skillId);*/
        return null;
    }

    /**
     * 安全版本的评估参考基线：skillId 为空或加载失败时返回空字符串，不抛异常。
     */
    public String buildEvaluationReferenceSectionSafe(String skillId) {
        if (skillId == null || skillId.isBlank()) {
            return "";
        }
        try {
            return buildEvaluationReferenceSection(skillId);
        } catch (Exception e) {
            log.warn("加载评估参考基线失败，降级为无参考: skillId={}, error={}", skillId, e.getMessage());
            return "";
        }
    }

    /**
     * 评估阶段参考基线：不限制题量分配，覆盖该 skill 下所有配置了 reference 的分类。
     */
    public String buildEvaluationReferenceSection(String skillId) {
        SkillDTO skill = getSkill(skillId);
        return buildReferenceSectionInternal(
                skill,
                _ -> true,
                MAX_EVALUATION_REFERENCE_SECTION_CHARS
        );
    }

    private String buildReferenceSectionInternal(SkillDTO skill,
                                                 Predicate<SkillCategoryDTO> categoryFilter,
                                                 int maxChars) {
        // TODO
        return null;
    }


    /**
     * 清洗 category key：截断长度，非法字符替换为下划线，转大写。
     * 首字符必须为字母，否则添加 "CAT_" 前缀。
     */
    private String sanitizeCategoryKey(String key) {
        if (key == null || key.isBlank()) {
            return "UNKNOWN";
        }
        String trimmed = key.trim();
        if (trimmed.length() > MAX_CATEGORY_KEY_LENGTH) {
            trimmed = trimmed.substring(0, MAX_CATEGORY_KEY_LENGTH);
        }
        String upper = trimmed.toUpperCase().replaceAll("[^A-Z0-9_]", "_");
        if (upper.isEmpty()) {
            return "UNKNOWN";
        }
        // 确保首字符为字母（匹配 category key 命名规范）
        if (!Character.isLetter(upper.charAt(0))) {
            upper = "CAT_" + upper;
        }
        return upper;
    }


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
