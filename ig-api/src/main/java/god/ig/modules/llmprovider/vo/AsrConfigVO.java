package god.ig.modules.llmprovider.vo;

import lombok.Builder;
import lombok.Data;

@Data
@Builder
public class AsrConfigVO {
  private String url;
  private String model;
  private String maskedApiKey;
  private String language;
  private String format;
  private int sampleRate;   // 采样率
  private boolean enableTurnDetection;
  private String turnDetectionType;
  private float turnDetectionThreshold;
  private int turnDetectionSilenceDurationMs;
}