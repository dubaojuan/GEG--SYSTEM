package com.geg.gastrodia.controller;

import com.geg.gastrodia.model.GradingRecord;
import com.geg.gastrodia.service.GradingService;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * 报表导出：按当前筛选条件导出 CSV（UTF-8 BOM，Excel 可直接打开中文）。
 */
@RestController
@RequestMapping("/api")
public class ExportController {

    private final GradingService service;

    public ExportController(GradingService service) {
        this.service = service;
    }

    @GetMapping("/export")
    public void export(@RequestParam(required = false) String batch,
                       @RequestParam(required = false) String from,
                       @RequestParam(required = false) String to,
                       @RequestParam(required = false) String grade,
                       HttpServletResponse response) throws IOException {
        List<GradingRecord> records = service.query(batch, from, to, grade);

        response.setContentType("text/csv;charset=UTF-8");
        String filename = URLEncoder.encode("鲜天麻分级记录", StandardCharsets.UTF_8).replace("+", "%20")
                + "_" + java.time.LocalDate.now() + ".csv";
        response.setHeader(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename*=UTF-8''" + filename);

        StringBuilder sb = new StringBuilder();
        sb.append('\uFEFF'); // BOM
        sb.append("记录编号,批次号,单重(g),长径(mm),产地,采挖日期,参考等级,最终等级,瑕疵占比(%),置信度,引用条文,复核状态,复核或改判原因,创建时间\n");
        for (GradingRecord r : records) {
            sb.append(csv(r.getId())).append(',').append(csv(r.getBatchNo())).append(',')
                    .append(r.getWeight()).append(',').append(r.getLength()).append(',')
                    .append(csv(r.getOrigin())).append(',').append(csv(r.getHarvestDate())).append(',')
                    .append(csv(r.getReferenceGrade())).append(',').append(csv(r.getFinalGrade())).append(',')
                    .append(String.format("%.1f", r.getDefectRatio() * 100)).append(',')
                    .append(String.format("%.2f", r.getConfidence())).append(',')
                    .append(csv(r.getCitedCodes())).append(',').append(csv(r.getReviewStatus())).append(',')
                    .append(csv(r.getReviewReason())).append(',').append(csv(r.getCreatedAt())).append('\n');
        }
        response.getWriter().write(sb.toString());
    }

    private static String csv(String s) {
        if (s == null) return "";
        String v = s.replace("\"", "\"\"");
        return "\"" + v + "\"";
    }
}
