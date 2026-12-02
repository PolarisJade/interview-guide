package god.ig.modules.resume.listener;

import god.ig.common.async.AbstractStreamConsumer;
import god.ig.common.constant.AsyncTaskStreamConstants;
import god.ig.common.exception.BusinessException;
import god.ig.common.exception.ErrorCode;
import god.ig.common.log.ErrorLogSanitizer;
import god.ig.common.model.AsyncTaskStatus;
import god.ig.infrastructure.redis.RedisService;
import god.ig.modules.interview.model.ResumeAnalysisResponse;
import god.ig.modules.resume.model.ResumeEntity;
import god.ig.modules.resume.repository.ResumeRepository;
import god.ig.modules.resume.service.ResumeGradingService;
import god.ig.modules.resume.service.ResumeParseService;
import god.ig.modules.resume.service.ResumePersistenceService;
import lombok.Data;
import lombok.extern.slf4j.Slf4j;
import org.redisson.api.stream.StreamMessageId;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.Map;
import java.util.UUID;

/**
 * 简历分析 Stream 消费者
 * 负责从 Redis Stream 消费消息并执行 AI 分析
 */
@Slf4j
@Component
public class AnalyzeStreamConsumer extends AbstractStreamConsumer<AnalyzeStreamConsumer.AnalyzePayload> {

    private final ResumeGradingService gradingService;
    private final ResumePersistenceService persistenceService;
    private final ResumeRepository resumeRepository;
    private final ResumeParseService resumeParseService;

    public AnalyzeStreamConsumer(
            ResumeGradingService gradingService,
            ResumePersistenceService persistenceService,
            ResumeRepository resumeRepository,
            ResumeParseService resumeParseService,
            RedisService redisService) {
        super(redisService);
        this.gradingService = gradingService;
        this.persistenceService = persistenceService;
        this.resumeRepository = resumeRepository;
        this.resumeParseService = resumeParseService;
    }

    @Override
    protected String consumerPrefix() {
        return AsyncTaskStreamConstants.ResumeAnalyze.RESUME_ANALYZE_CONSUMER_PREFIX;
    }

    @Override
    protected String taskDisplayName() {
        return "简历分析";
    }

    @Override
    protected String threadName() {
        return "analyze-consumer";
    }

    @Override
    protected String streamKey() {
        return AsyncTaskStreamConstants.ResumeAnalyze.RESUME_ANALYZE_STREAM_KEY;
    }

    @Override
    protected String groupName() {
        return AsyncTaskStreamConstants.ResumeAnalyze.RESUME_ANALYZE_GROUP_NAME;
    }

    @Override
    protected AnalyzePayload parsePayload(StreamMessageId messageId, Map<String, String> data) {
        String resumeIdStr = data.get(AsyncTaskStreamConstants.ResumeAnalyze.FIELD_RESUME_ID);
        if (resumeIdStr == null) {
            log.warn("消息格式错误，跳过：messageId={}", messageId);
            return null;
        }
        // 兼容旧格式消息：其中的 content 字段直接忽略，正文以数据库实体为事实来源
        return new AnalyzePayload(Long.parseLong(resumeIdStr));
    }

    @Override
    protected String payloadIdentifier(AnalyzePayload payload) {
        return "resumeId=" + payload.getResumeId();
    }

    @Override
    protected void markProcessing(AnalyzePayload payload) {
        // 在基类中需要该方法进行处理，但在本类中是条件领取，需要重写基类中的 tryMarkProcessing 因此不会用到该方法。
    }

    /**
     * 条件领取：只有 PENDING → PROCESSING 成功的消费者才执行任务（多实例防重复）。
     */
    @Override
    protected boolean tryMarkProcessing (AnalyzePayload payload) {
        String attemptId = UUID.randomUUID().toString();   // 生成一个随机的 attemptId
        boolean claimed = resumeRepository.tryMarkAnalyzeProcessing(payload.getResumeId(), attemptId, LocalDateTime.now()) == 1;
        // 如果有消费者领取成功，attemptId保存到数据库中，则 payload 中也保存 attemptId
        if (claimed) {
            payload.setAttemptId(attemptId);
        }
        return claimed;
    }

    @Override
    protected void processBusiness(AnalyzePayload payload) {
        // 根据id查找数据库中的简历
        Long resumeId = payload.getResumeId();
        ResumeEntity resume = resumeRepository.findById(resumeId).orElse(null);
        if (resume == null) {
            log.warn("简历已删除，跳过分析任务：resumeId={}", resumeId);
            return;
        }

        // 获取简历文本
        String resumeText = resume.getResumeText();
        // 简历文本为空时，需要从minIO存储中获取简历文本
        if (isBlank(resumeText)) {
            // 从MinIO中恢复文本并以独立短事务回填后再分析
            resumeText = resumeParseService.downloadAndParseContent(resume.getStorageKey(), resume.getOriginalFilename());

            // 下载 + 解析完成
            heartbeat(payload);

            if (isBlank(resumeText)) {
                throw new BusinessException(ErrorCode.RESUME_PARSE_FAILED, "无法获取简历文本内容");
            }
            persistenceService.updateResumeText(resumeId, resumeText);
        }

        ResumeAnalysisResponse analysis = gradingService.analyzeResume(resumeText);

        // LLM 分析完成心跳（单次外部调用，无循环：分析超时必须小于PROCESSING 阈值）
        heartbeat(payload);
        ResumeEntity latestResume = resumeRepository.findById(resumeId).orElse(null);
        if (latestResume == null) {
            log.warn("简历在分析期间被删除，跳过保存结果：resumeId={}", resumeId);
            return;
        }

        persistenceService.saveAnalysisIfOwned(resumeId, payload.getAttemptId(), analysis);
    }

    private void heartbeat(AnalyzePayload payload) {
        int updated = resumeRepository.heartbeatAnalyzeProcessing(payload.getResumeId(), payload.getAttemptId(), LocalDateTime.now());
        if (updated != 1) {
            throw new BusinessException(ErrorCode.INTERNAL_ERROR, "简历分析任务执行权已失效");
        }
    }

    @Override
    protected void markCompleted(AnalyzePayload payload) {
        int saved = resumeRepository.completeAnalyzeIfProcessing(
                payload.getResumeId(), payload.getAttemptId(), LocalDateTime.now());
        if (saved != 1) {
            log.error("标记 COMPLETED 失败: resumeId={}", payload.getResumeId());
        }
    }

    @Override
    protected void retryMessage(AnalyzePayload payload, int retryCount) {
        Long resumeId = payload.getResumeId();
        // 条件领取的配套重置：PROCESSING -> PENDING 成功才重新投递，否则只记录并 ACK 丢弃
        int reset = resumeRepository.resetAnalyzeToPending(resumeId, payload.getAttemptId(), LocalDateTime.now());
        if (reset != 1) {
            log.warn("重试重置失败（任务状态不匹配）ACK 丢弃：resumeId={}， retryCount={}", resumeId, retryCount);
            return;
        }

        try {
            Map<String, String> message = Map.of(
                    AsyncTaskStreamConstants.ResumeAnalyze.FIELD_RESUME_ID, resumeId.toString(),
                    AsyncTaskStreamConstants.CommonFields.FIELD_RETRY_COUNT, String.valueOf(retryCount)
            );

            redisService().streamAdd(
                    AsyncTaskStreamConstants.ResumeAnalyze.RESUME_ANALYZE_STREAM_KEY,
                    message,
                    AsyncTaskStreamConstants.CommonConsumer.STREAM_MAX_LEN
            );
            log.info("简历分析任务已重新入队：resumeId={}， retryCount={}", resumeId, retryCount);
        } catch (Exception e) {
            log.error("重试入队失败：resumeId={}, error={}", resumeId, ErrorLogSanitizer.summarize(e), ErrorLogSanitizer.forLogging(e));
            //重投失败标FAILED，避免停在PENDING 被恢复调度器反复补投
            resumeRepository.failAnalyzeIfPending(resumeId, "重试入队失败", LocalDateTime.now());
        }
    }

    @Override
    protected void markFailed(AnalyzePayload payload, String error) {
        int saved = resumeRepository.failAnalyzeIfProcessing(
                payload.getResumeId(), payload.getAttemptId(), truncateError(error), LocalDateTime.now());
        if (saved != 1) {
            log.error("标记 FAILED 失败: resumeId={}", payload.getResumeId());
        }
    }

    private boolean isBlank(String value) {
        return value == null || value.trim().isEmpty();
    }

    @Override
    protected boolean shouldSkip(AnalyzePayload payload) {
        return resumeRepository.findById(payload.getResumeId())
                .map(resume -> resume.getAnalyzeStatus() == AsyncTaskStatus.COMPLETED)
                .orElse(true);
    }

    @Data
    public static final class AnalyzePayload {
        private final Long resumeId;
        private String attemptId;       // 表示领取任务时的唯一标识

        AnalyzePayload(Long resumeId) {
            this.resumeId = resumeId;
        }
    }


}
