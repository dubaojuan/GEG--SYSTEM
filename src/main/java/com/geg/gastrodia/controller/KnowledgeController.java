package com.geg.gastrodia.controller;

import com.geg.gastrodia.dto.ApiResponse;
import com.geg.gastrodia.model.Clause;
import com.geg.gastrodia.service.KnowledgeBaseService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 条文知识库查询接口（供前端逐条展示引用原文）。
 */
@RestController
@RequestMapping("/api")
public class KnowledgeController {

    private final KnowledgeBaseService kb;

    public KnowledgeController(KnowledgeBaseService kb) {
        this.kb = kb;
    }

    @GetMapping("/clauses")
    public ApiResponse<List<Clause>> clauses() {
        return ApiResponse.ok(kb.getAll());
    }
}
