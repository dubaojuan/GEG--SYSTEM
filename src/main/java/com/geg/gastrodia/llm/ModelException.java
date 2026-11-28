package com.geg.gastrodia.llm;

/**
 * 模型层异常：统一转成「判定失败，请人工处理」，界面不出现堆栈信息。
 */
public class ModelException extends Exception {
    public ModelException(String message) {
        super(message);
    }

    public ModelException(String message, Throwable cause) {
        super(message, cause);
    }
}
