package com.geg.gastrodia.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.nio.file.Path;

/**
 * 系统自定义配置，对应 application.properties 中 app.* 前缀。
 */
@ConfigurationProperties(prefix = "app")
public class AppProperties {

    /** 上传图片与掩码存放目录 */
    private String uploadDir = "./uploads";

    /** 条文知识库文件位置 */
    private String knowledgeFile = "classpath:knowledge/clauses.json";

    /** 低置信阈值 */
    private double lowConfidenceThreshold = 0.6;

    /** 分级引擎：simulated（模拟演示） / real（GroundingDINO+SAM 真实分割 + Qwen 解释，默认模拟） */
    private String engine = "simulated";

    /** Python 推理服务地址 */
    private String pythonServiceUrl = "http://127.0.0.1:8000";

    /** Python 推理服务连接/读取超时（毫秒） */
    private int pythonTimeoutMs = 120000;

    public String getEngine() { return engine; }
    public void setEngine(String engine) { this.engine = engine; }
    public boolean isRealEngine() { return "real".equalsIgnoreCase(engine); }

    public String getPythonServiceUrl() { return pythonServiceUrl; }
    public void setPythonServiceUrl(String pythonServiceUrl) { this.pythonServiceUrl = pythonServiceUrl; }

    public int getPythonTimeoutMs() { return pythonTimeoutMs; }
    public void setPythonTimeoutMs(int pythonTimeoutMs) { this.pythonTimeoutMs = pythonTimeoutMs; }

    public Path getUploadPath() {
        return Path.of(uploadDir).toAbsolutePath().normalize();
    }

    public String getUploadDir() {
        return uploadDir;
    }

    public void setUploadDir(String uploadDir) {
        this.uploadDir = uploadDir;
    }

    public String getKnowledgeFile() {
        return knowledgeFile;
    }

    public void setKnowledgeFile(String knowledgeFile) {
        this.knowledgeFile = knowledgeFile;
    }

    public double getLowConfidenceThreshold() {
        return lowConfidenceThreshold;
    }

    public void setLowConfidenceThreshold(double lowConfidenceThreshold) {
        this.lowConfidenceThreshold = lowConfidenceThreshold;
    }
}
