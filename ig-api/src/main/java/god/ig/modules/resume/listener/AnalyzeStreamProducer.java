package god.ig.modules.resume.listener;

import god.ig.common.async.AbstractStreamProducer;
import god.ig.common.constant.AsyncTaskStreamConstants;
import god.ig.infrastructure.redis.RedisService;
import god.ig.modules.resume.repository.ResumeRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.Map;

/**
 * 简历分析任务生产者
 * 负责发送分析任务到 Redis Stream
 */
@Slf4j
@Component
public class AnalyzeStreamProducer extends AbstractStreamProducer<AnalyzeStreamProducer.AnalyzeTaskPayload> {

    private final ResumeRepository resumeRepository;

    public AnalyzeStreamProducer(
            RedisService redisService,
            ResumeRepository resumeRepository
    ) {
        super(redisService);
        this.resumeRepository = resumeRepository;
    }

    public record AnalyzeTaskPayload(Long resumeId){}

    /**
     * 发送分析任务到 Redis Stream
     *
     * @param resumeId 简历ID
     */
    public boolean sendAnalyzeTask(Long resumeId) {
        return sendTask(new AnalyzeTaskPayload(resumeId));
    }

    @Override
    protected String taskDisplayName() {
        return "分析";
    }

    @Override
    protected String streamKey() {
        return AsyncTaskStreamConstants.ResumeAnalyze.RESUME_ANALYZE_STREAM_KEY;
    }

    @Override
    protected Map<String, String> buildMessage(AnalyzeTaskPayload payload) {
        return Map.of(AsyncTaskStreamConstants.ResumeAnalyze.FIELD_RESUME_ID, payload.resumeId().toString(),
                AsyncTaskStreamConstants.CommonFields.FIELD_RETRY_COUNT, "0");
    }

    /**
     * 标识当前任务的 resumeId
     * @param payload 任务负载
     * @return 任务标识
     */
    @Override
    protected String payloadIdentifier(AnalyzeTaskPayload payload) {
        return "resumeId=" + payload.resumeId();
    }

    /**
     * 发送失败时的处理逻辑
     * @param payload 任务负载
     * @param error 错误信息
     */
    @Override
    protected void onSendFailed(AnalyzeTaskPayload payload, String error) {
        // 条件更新：不覆盖已被其他路径改写的终态
        int updated = resumeRepository.failAnalyzeIfPending(payload.resumeId, truncateError(error), LocalDateTime.now());
        if (updated == 0) {
            log.warn("简历 {} 状态已非 PENDING，未执行失败标记", payload.resumeId());
        } else {
            log.warn("简历 {} 投递失败，已标记 FAILED", payload.resumeId());
        }
    }
}
