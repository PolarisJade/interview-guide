package god.ig.modules.resume.listener;

import god.ig.common.async.recovery.ResumeAnalysisRecoveryProperties;
import god.ig.common.model.AsyncTaskStatus;
import god.ig.modules.resume.model.ResumeEntity;
import god.ig.modules.resume.repository.ResumeRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 简历分析卡住任务恢复调度器（P1-07）。语义与 VectorizeRecoveryScheduler 一致。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ResumeAnalysisRecoveryScheduler {

    private final ResumeRepository resumeRepository;
    private final AnalyzeStreamProducer producer;
    private final ResumeAnalysisRecoveryProperties properties;


    @Scheduled(fixedDelayString = "${app.async.recovery.resume-analyze.interval-ms:60000}", //每60秒执行一次方法
    initialDelayString = "${app.async.recovery.resume-analyze.interval-ms:60000}")          //启动后延迟60秒进行第一次执行
    public void recoverStuckTasks() {
        if (!properties.isEnabled()) {
            return;
        }

        LocalDateTime now = LocalDateTime.now();
        List<ResumeEntity> stalePending = resumeRepository.findStaleByAnalyzeStatus(
                AsyncTaskStatus.PENDING, now.minus(properties.getPendingThreshold()),
                PageRequest.of(0, properties.getBatchSize())
        );
        for (ResumeEntity resume : stalePending) {
            recover(resume.getId(), true);
        }
        List<ResumeEntity> staleProcessing = resumeRepository.findStaleByAnalyzeStatus(
                AsyncTaskStatus.PROCESSING, now.minus(properties.getProcessingThreshold()),
                PageRequest.of(0, properties.getBatchSize())
        );
        for (ResumeEntity resume : staleProcessing) {
            int reset = resumeRepository.resetStaleAnalyzeProcessing(
                    resume.getId(), LocalDateTime.now().minus(properties.getProcessingThreshold()), LocalDateTime.now()
            );
            if (reset == 1) {
                recover(resume.getId(), false);
            }
        }
    }

    private void recover(Long resumeId, boolean alreadyPending) {
        LocalDateTime now = LocalDateTime.now();

        // 【第 1 步】如果它本来是 PENDING，先"原子占用"它
        if (alreadyPending) {
            int touched = resumeRepository.touchQueuedAnalyzeForRecovery(resumeId, LocalDateTime.now().minus(properties.getPendingThreshold()), now);
            if (touched != 1) {
                return;      // 没抢到，别的实例已经处理了，放弃
            }
        }

        // 【第 2 步】恢复计数 +1
        resumeRepository.incrementAnalyzeRecoveryCount(resumeId);

        // 【第 3 步】重新查一遍，拿到最新的 recoveryCount
        ResumeEntity resume = resumeRepository.findById(resumeId).orElse(null);
        if (resume == null) {
            return;
        }

        // 【第 4 步】判断是否达到恢复上限
        if (resume.getAnalyzeRecoveryCount() >= properties.getMaxRecoveryCount()) {
            resumeRepository.failAnalyzeIfPending(resumeId,
                    "自动恢复次数达到上限（" + resume.getAnalyzeRecoveryCount() + "）. 请手动重试",
                    LocalDateTime.now());
            log.warn("简历分析任务自动恢复达到上限，转 FAILED：resumeId={}, recoveryCount={}", resumeId, resume.getAnalyzeRecoveryCount());
            return;     // 超过上限，标记失败，不再补投
        }

        // 【第 5 步】重新投递
        boolean sent = producer.sendAnalyzeTask(resumeId);
        log.info("简历分析卡住任务已补投: resumeId={}, sent={}, recoveryCount={}", resumeId, sent, resume.getAnalyzeRecoveryCount());
    }
}
