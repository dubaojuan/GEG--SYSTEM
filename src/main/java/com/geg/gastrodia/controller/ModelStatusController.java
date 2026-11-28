package com.geg.gastrodia.controller;

import com.geg.gastrodia.config.AppProperties;
import com.geg.gastrodia.dto.ApiResponse;
import com.geg.gastrodia.service.RealModelService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;

/** 模型引擎状态：让界面与运维确认当前用的是真实模型还是模拟演示 */
@RestController
@RequestMapping("/api/model")
public class ModelStatusController {

    private final AppProperties props;
    private final RealModelService realModel;

    public ModelStatusController(AppProperties props, RealModelService realModel) {
        this.props = props;
        this.realModel = realModel;
    }

    @GetMapping("/status")
    public ApiResponse<Map<String, Object>> status() {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("engine", props.getEngine());
        data.put("realEnabled", props.isRealEngine());
        if (props.isRealEngine()) {
            Map<String, Object> py = realModel.health();
            data.put("pythonService", py.getOrDefault("ok", false));
            data.put("pythonDetail", py);
            data.put("active", Boolean.TRUE.equals(py.get("ok")));
        } else {
            data.put("active", false);
            data.put("note", "当前为模拟演示引擎。设置 app.engine=real 启用 GroundingDINO+SAM 真实分割 + Qwen。");
        }
        return ApiResponse.ok(data);
    }
}
