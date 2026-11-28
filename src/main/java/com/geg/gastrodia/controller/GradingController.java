package com.geg.gastrodia.controller;

import com.geg.gastrodia.dto.ApiResponse;
import com.geg.gastrodia.dto.SubmitRequest;
import com.geg.gastrodia.model.Defect;
import com.geg.gastrodia.model.GradingRecord;
import com.geg.gastrodia.service.DefectAnnotationService;
import com.geg.gastrodia.service.GradingService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;
import java.util.Map;

/**
 * 判定与记录 REST API。
 */
@RestController
@RequestMapping("/api")
public class GradingController {

    private final GradingService service;
    private final DefectAnnotationService annotationService;

    public GradingController(GradingService service, DefectAnnotationService annotationService) {
        this.service = service;
        this.annotationService = annotationService;
    }

    /** 上传一张样品照片 */
    @PostMapping("/upload")
    public ApiResponse<Map<String, String>> upload(@RequestParam("image") MultipartFile image) {
        return service.upload(image);
    }

    /** 提交判定 */
    @PostMapping("/submit")
    public ApiResponse<GradingRecord> submit(@RequestBody SubmitRequest req) {
        return service.submit(req);
    }

    /** 查询历史（支持批次/日期/等级筛选） */
    @GetMapping("/records")
    public ApiResponse<List<GradingRecord>> query(
            @RequestParam(required = false) String batch,
            @RequestParam(required = false) String from,
            @RequestParam(required = false) String to,
            @RequestParam(required = false) String grade) {
        return ApiResponse.ok(service.query(batch, from, to, grade));
    }

    /** 记录详情 */
    @GetMapping("/records/{id}")
    public ApiResponse<GradingRecord> detail(@PathVariable String id) {
        GradingRecord r = service.detail(id);
        return r == null ? ApiResponse.fail("记录不存在") : ApiResponse.ok(r);
    }

    /** 采纳结论 */
    @PostMapping("/records/{id}/adopt")
    public ApiResponse<GradingRecord> adopt(@PathVariable String id) {
        return service.adopt(id);
    }

    /** 人工改判 */
    @PostMapping("/records/{id}/override")
    public ApiResponse<GradingRecord> override(@PathVariable String id,
                                               @RequestBody Map<String, String> body) {
        return service.override(id, body.get("finalGrade"), body.get("reason"));
    }

    /** 多天麻：逐项采纳 */
    @PostMapping("/records/{id}/items/{index}/adopt")
    public ApiResponse<GradingRecord> adoptItem(@PathVariable String id, @PathVariable int index) {
        return service.adoptItem(id, index);
    }

    /** 多天麻：逐项改判 */
    @PostMapping("/records/{id}/items/{index}/override")
    public ApiResponse<GradingRecord> overrideItem(@PathVariable String id, @PathVariable int index,
                                                   @RequestBody Map<String, String> body) {
        return service.overrideItem(id, index, body.get("finalGrade"), body.get("reason"));
    }

    /** 多天麻：一键采纳全部 */
    @PostMapping("/records/{id}/items/adopt-all")
    public ApiResponse<GradingRecord> adoptAllItems(@PathVariable String id) {
        return service.adoptAllItems(id);
    }

    /** 追问复核 */
    @PostMapping("/records/{id}/ask")
    public ApiResponse<Map<String, String>> ask(@PathVariable String id,
                                                @RequestBody Map<String, String> body) {
        return service.ask(id, body.get("question"));
    }

    /** 查询缺陷标注列表 */
    @GetMapping("/records/{id}/defects")
    public ApiResponse<List<Defect>> defects(@PathVariable String id) {
        return ApiResponse.ok(annotationService.list(id));
    }

    /** 取消/恢复某缺陷标注（active 省略则切换） */
    @PostMapping("/records/{id}/defects/{num}/toggle")
    public ApiResponse<GradingRecord> toggleDefect(@PathVariable String id,
                                                   @PathVariable int num,
                                                   @RequestBody(required = false) Map<String, String> body) {
        Boolean active = null;
        String reason = null;
        if (body != null) {
            if (body.containsKey("active")) active = Boolean.parseBoolean(body.get("active"));
            reason = body.get("reason");
        }
        DefectAnnotationService.Result r = annotationService.toggle(id, num, active, reason);
        return r.success ? ApiResponse.ok(r.message, r.record) : ApiResponse.fail(r.message);
    }

    /** 人工新增缺陷标注（cx/cy 归一化 0~1） */
    @PostMapping("/records/{id}/defects")
    public ApiResponse<GradingRecord> addDefect(@PathVariable String id,
                                                @RequestBody Map<String, Object> body) {
        double cx, cy;
        try {
            cx = ((Number) body.get("cx")).doubleValue();
            cy = ((Number) body.get("cy")).doubleValue();
        } catch (Exception e) {
            return ApiResponse.fail("标注坐标格式不正确");
        }
        String reason = body.get("reason") == null ? null : String.valueOf(body.get("reason"));
        DefectAnnotationService.Result r = annotationService.add(id, cx, cy, reason);
        return r.success ? ApiResponse.ok(r.message, r.record) : ApiResponse.fail(r.message);
    }

    /** 删除某缺陷标注 */
    @DeleteMapping("/records/{id}/defects/{num}")
    public ApiResponse<GradingRecord> removeDefect(@PathVariable String id, @PathVariable int num) {
        DefectAnnotationService.Result r = annotationService.remove(id, num);
        return r.success ? ApiResponse.ok(r.message, r.record) : ApiResponse.fail(r.message);
    }
}
