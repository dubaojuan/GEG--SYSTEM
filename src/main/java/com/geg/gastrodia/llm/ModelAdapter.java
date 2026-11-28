package com.geg.gastrodia.llm;

import java.util.List;
import java.util.Map;

/**
 * 统一模型适配接口（薄适配层）。业务模块只依赖此接口，不直接接触模型。
 * 未来更换开源模型版本或接入真实 Qwen2.5-VL 时，只需替换实现类。
 *
 * <p>输入为结构化提示材料，输出为约定字段的 Map。模型加载失败、显存不足、
 * 返回非法 JSON 等由实现类统一转成「判定失败」信号，不向界面暴露堆栈。</p>
 */
public interface ModelAdapter {

    /**
     * 调用模型生成结构化结果。
     *
     * @param systemPrompt 角色与任务说明 + 输出格式要求
     * @param userContext  样品结构化信息 + 条文清单（键值对）
     * @return 解析后的字段 Map（grade/confidence/basis/cited_codes/suggestion/defect_description）
     * @throws ModelException 模型不可用或返回无法解析
     */
    Map<String, Object> generate(String systemPrompt, Map<String, Object> userContext) throws ModelException;

    /** 问答追问：带同一份证据与条文再次作答，回复限定在证据范围内 */
    String answer(String question, Map<String, Object> evidence) throws ModelException;

    /** 适配器名称（用于日志与界面标注） */
    String name();
}
