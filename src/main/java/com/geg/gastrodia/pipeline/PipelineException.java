package com.geg.gastrodia.pipeline;

/**
 * 流水线中断异常：任一环节失败即中断判定并提示，不带着残缺数据继续。
 */
public class PipelineException extends RuntimeException {
    private final String stage;

    public PipelineException(String stage, String message) {
        super(message);
        this.stage = stage;
    }

    public String getStage() {
        return stage;
    }
}
