package com.geg.gastrodia.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.geg.gastrodia.config.AppProperties;
import com.geg.gastrodia.model.Clause;
import com.geg.gastrodia.model.Defect;
import org.springframework.stereotype.Service;

import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 真实模型服务：通过 HTTP 调用本地 Python 推理服务（GroundingDINO+SAM 真实分割 + Qwen 解释）。
 * 服务不可用时抛出 {@link ModelUnavailableException}，由调用方降级到模拟模式，保证系统不崩。
 */
@Service
public class RealModelService {

    private final AppProperties props;
    private final ObjectMapper mapper = new ObjectMapper();
    private final java.net.http.HttpClient http;

    public RealModelService(AppProperties props) {
        this.props = props;
        this.http = java.net.http.HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(Math.min(props.getPythonTimeoutMs(), 10000)))
                .build();
    }

    /** 服务不可用（未启动/超时/返回错误） */
    public static class ModelUnavailableException extends RuntimeException {
        public ModelUnavailableException(String msg, Throwable cause) { super(msg, cause); }
        public ModelUnavailableException(String msg) { super(msg); }
    }

    /** 单个天麻的分析结果 */
    public static class Item {
        public int index;
        public double defectRatio;
        public double defectPercent;
        public String referenceGrade;
        public int defectCount;
        public List<Defect> defects = new ArrayList<>();
        public String overlayRelPath;       // 该天麻叠加图（相对 uploads）
        public double estWeight;            // 像素估重（克）
        public double estLength;            // 像素估长径（毫米）
        public String estNote;
        public double perKg;                // 每公斤个数（个/kg）
        public boolean pest;                // 是否检出疑似病虫害
        public boolean discolor;            // 是否整体变色/变质（颜色实测判定）
        public String colorProfile;         // 颜色实测描述
        public String colorLevel;           // normal/slight/severe
        public String gradeRule;            // 判级依据说明
        public boolean partial;             // 只入镜一角/面积过小，不参与主记录判定
        // 解释层
        public String grade;
        public double confidence;
        public List<String> basis = new ArrayList<>();
        public String defectDescription;
        public String suggestion;
        public String explainMode;
    }

    /** 一次真实分析的完整结果 */
    public static class Analysis {
        public double defectRatio;          // 0~1
        public double defectPercent;        // 0~100
        public String referenceGrade;       // 一级/二级/三级/等外
        public int defectCount;
        public List<Defect> defects = new ArrayList<>();
        public String maskOverlayRelPath;   // 相对 uploads 的叠加图路径
        public boolean bodyDegraded;        // 本体区域是否为退化估计
        public int tuberCount = 1;
        public String overviewRelPath;      // 多天麻总览图（相对 uploads）
        public List<Item> items = new ArrayList<>();
        public double estWeight;            // 主天麻估算值
        public double estLength;
        public double perKg;                // 主记录个/kg
        public boolean pest;                // 主记录是否含病虫害
        public boolean discolor;            // 主记录是否整体变色/变质
        public String colorProfile;         // 主记录颜色实测描述
        public String colorLevel;           // normal/slight/severe
        public String gradeRule;            // 主记录判级依据

        // 解释层
        public String grade;
        public double confidence;
        public List<String> basis = new ArrayList<>();
        public List<String> citedCodes = new ArrayList<>();
        public String defectDescription;
        public String suggestion;
        public String rawResponse;
        public String explainMode;          // qwen2.5-vl / template
    }

    /** 调用 Python /analyze，返回真实分割 + 解释结果（支持多天麻） */
    public Analysis analyze(String imageRel, double weight, double length,
                            String origin, String harvestDate, List<Clause> clauses) {
        Path upload = props.getUploadPath();
        Path imagePath = upload.resolve(imageRel).normalize();
        Path masksDir = upload.resolve("masks");
        String overlayDir = masksDir.toString();
        String prefix = java.util.UUID.randomUUID().toString();
        String overlayRel = "masks/" + prefix + "_overview.png";

        try {
            // 组装请求体
            Map<String, Object> ctx = new LinkedHashMap<>();
            ctx.put("weight", weight);
            ctx.put("length", length);
            ctx.put("origin", origin == null ? "" : origin);
            ctx.put("harvestDate", harvestDate == null ? "" : harvestDate);
            List<Map<String, String>> clauseList = new ArrayList<>();
            for (Clause c : clauses) {
                Map<String, String> cm = new LinkedHashMap<>();
                cm.put("code", c.getCode());
                cm.put("text", c.getText());
                cm.put("source", c.getSource());
                clauseList.add(cm);
            }
            ctx.put("clauses", clauseList);

            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("image_path", imagePath.toString());
            payload.put("overlay_dir", overlayDir);
            payload.put("prefix", prefix);
            payload.put("ctx", ctx);

            String url = props.getPythonServiceUrl().replaceAll("/+$", "") + "/analyze";
            java.net.http.HttpRequest req = java.net.http.HttpRequest.newBuilder()
                    .uri(java.net.URI.create(url))
                    .timeout(Duration.ofMillis(props.getPythonTimeoutMs()))
                    .header("Content-Type", "application/json")
                    .POST(java.net.http.HttpRequest.BodyPublishers.ofString(mapper.writeValueAsString(payload)))
                    .build();

            java.net.http.HttpResponse<String> resp = http.send(
                    req, java.net.http.HttpResponse.BodyHandlers.ofString());
            if (resp.statusCode() != 200) {
                throw new ModelUnavailableException("Python 服务返回 HTTP " + resp.statusCode()
                        + ": " + abbreviate(resp.body()));
            }
            return parseAnalysis(resp.body(), overlayRel);
        } catch (ModelUnavailableException e) {
            throw e;
        } catch (Exception e) {
            throw new ModelUnavailableException("无法连接本地模型服务（"
                    + props.getPythonServiceUrl() + "）：" + e.getMessage(), e);
        }
    }

    private Analysis parseAnalysis(String json, String overlayRel) throws Exception {
        JsonNode root = mapper.readTree(json);
        JsonNode seg = root.path("segment");
        JsonNode exp = root.path("explanation");

        Analysis a = new Analysis();
        a.defectRatio = seg.path("defect_ratio").asDouble(0);
        a.defectPercent = seg.path("defect_percent").asDouble(0);
        a.referenceGrade = seg.path("reference_grade").asText("二级");
        a.defectCount = seg.path("defect_count").asInt(0);
        a.bodyDegraded = seg.path("body_degraded").asBoolean(false);
        a.maskOverlayRelPath = overlayRel;
        a.tuberCount = Math.max(1, seg.path("count").asInt(1));
        a.estWeight = seg.path("est_weight").asDouble(0);
        a.estLength = seg.path("est_length").asDouble(0);
        a.perKg = seg.path("per_kg").asDouble(0);
        a.pest = seg.path("pest").asBoolean(false);
        a.discolor = seg.path("discolor").asBoolean(false);
        a.colorProfile = seg.path("color_profile").asText("");
        a.colorLevel = seg.path("color_stats").path("level").asText("");
        a.gradeRule = seg.path("grade_rule").asText("");
        String overviewFile = seg.path("overview_file").asText("");
        a.overviewRelPath = overviewFile.isEmpty() ? overlayRel : "masks/" + overviewFile;

        JsonNode defectsNode = seg.path("defects");
        if (defectsNode.isArray()) {
            for (JsonNode d : defectsNode) {
                Defect defect = new Defect();
                defect.setId(d.path("id").asInt(1));
                defect.setCx(d.path("cx").asDouble(0));
                defect.setCy(d.path("cy").asDouble(0));
                defect.setRx(d.path("rx").asDouble(0.03));
                defect.setRy(d.path("ry").asDouble(0.04));
                defect.setSource("AUTO");
                defect.setActive(true);
                parseDefectExtras(defect, d);
                String reason = d.path("reason").asText("");
                defect.setReason(reason.isEmpty()
                        ? "GroundingDINO+SAM 开放词汇检出" : reason);
                a.defects.add(defect);
            }
        }

        a.grade = exp.path("grade").asText(a.referenceGrade);
        a.confidence = exp.path("confidence").asDouble(0.9);
        a.basis = stringList(exp.path("basis"));
        a.citedCodes = stringList(exp.path("cited_codes"));
        a.defectDescription = exp.path("defect_description").asText("");
        a.suggestion = exp.path("suggestion").asText("");
        a.rawResponse = exp.path("raw_response").asText(json);
        a.explainMode = exp.path("mode").asText("unknown");

        // 逐个天麻解析
        JsonNode itemsNode = seg.path("items");
        if (itemsNode.isArray()) {
            for (JsonNode it : itemsNode) {
                Item item = new Item();
                item.index = it.path("index").asInt(1);
                item.defectRatio = it.path("defect_ratio").asDouble(0);
                item.defectPercent = it.path("defect_percent").asDouble(0);
                item.referenceGrade = it.path("reference_grade").asText("二级");
                item.defectCount = it.path("defect_count").asInt(0);
                item.estWeight = it.path("est_weight").asDouble(0);
                item.estLength = it.path("est_length").asDouble(0);
                item.estNote = it.path("est_note").asText("");
                item.perKg = it.path("per_kg").asDouble(0);
                item.pest = it.path("pest").asBoolean(false);
                item.discolor = it.path("discolor").asBoolean(false);
                item.colorProfile = it.path("color_profile").asText("");
                item.colorLevel = it.path("color_stats").path("level").asText("");
                item.gradeRule = it.path("grade_rule").asText("");
                item.partial = it.path("partial").asBoolean(false);
                String of = it.path("overlay_file").asText("");
                item.overlayRelPath = of.isEmpty() ? overlayRel : "masks/" + of;
                JsonNode dnode = it.path("defects");
                if (dnode.isArray()) {
                    for (JsonNode d : dnode) {
                        Defect defect = new Defect();
                        defect.setId(d.path("id").asInt(1));
                        defect.setCx(d.path("cx").asDouble(0));
                        defect.setCy(d.path("cy").asDouble(0));
                        defect.setRx(d.path("rx").asDouble(0.03));
                        defect.setRy(d.path("ry").asDouble(0.04));
                        defect.setSource("AUTO");
                        defect.setActive(true);
                        parseDefectExtras(defect, d);
                        defect.setReason(d.path("reason").asText("GroundingDINO+SAM 开放词汇检出"));
                        item.defects.add(defect);
                    }
                }
                JsonNode iexp = it.path("explanation");
                item.grade = iexp.path("grade").asText(item.referenceGrade);
                item.confidence = iexp.path("confidence").asDouble(0.9);
                item.basis = stringList(iexp.path("basis"));
                item.defectDescription = iexp.path("defect_description").asText("");
                item.suggestion = iexp.path("suggestion").asText("");
                item.explainMode = iexp.path("mode").asText("");
                a.items.add(item);
            }
        }
        return a;
    }

    /** 追问：真实 Qwen 回答，失败时返回 null 让调用方降级 */
    public String ask(String question, Map<String, Object> evidence) {
        try {
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("question", question);
            payload.put("ctx", evidence);
            String url = props.getPythonServiceUrl().replaceAll("/+$", "") + "/ask";
            java.net.http.HttpRequest req = java.net.http.HttpRequest.newBuilder()
                    .uri(java.net.URI.create(url))
                    .timeout(Duration.ofMillis(props.getPythonTimeoutMs()))
                    .header("Content-Type", "application/json")
                    .POST(java.net.http.HttpRequest.BodyPublishers.ofString(mapper.writeValueAsString(payload)))
                    .build();
            java.net.http.HttpResponse<String> resp = http.send(
                    req, java.net.http.HttpResponse.BodyHandlers.ofString());
            if (resp.statusCode() != 200) return null;
            JsonNode root = mapper.readTree(resp.body());
            return root.path("answer").asText(null);
        } catch (Exception e) {
            return null;
        }
    }

    /** 探测服务健康状态 */
    public Map<String, Object> health() {
        try {
            String url = props.getPythonServiceUrl().replaceAll("/+$", "") + "/health";
            java.net.http.HttpRequest req = java.net.http.HttpRequest.newBuilder()
                    .uri(java.net.URI.create(url))
                    .timeout(Duration.ofSeconds(5))
                    .GET().build();
            java.net.http.HttpResponse<String> resp = http.send(
                    req, java.net.http.HttpResponse.BodyHandlers.ofString());
            return mapper.readValue(resp.body(), Map.class);
        } catch (Exception e) {
            return Map.of("ok", false, "error", e.getMessage());
        }
    }

    /** 解析多天麻缺陷的扩展字段（全局编号/标注坐标/所属天麻） */
    private void parseDefectExtras(Defect defect, JsonNode d) {
        if (d.hasNonNull("gid")) defect.setGid(d.path("gid").asInt());
        if (d.hasNonNull("gx")) defect.setGx(d.path("gx").asDouble());
        if (d.hasNonNull("gy")) defect.setGy(d.path("gy").asDouble());
        if (d.hasNonNull("tuber")) defect.setTuber(d.path("tuber").asInt());
    }

    private List<String> stringList(JsonNode node) {
        List<String> r = new ArrayList<>();
        if (node != null && node.isArray()) {
            node.forEach(x -> r.add(x.asText()));
        }
        return r;
    }

    private static String abbreviate(String s) {
        if (s == null) return "";
        return s.length() > 200 ? s.substring(0, 200) : s;
    }
}
