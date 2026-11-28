package com.geg.gastrodia.repository;

import com.geg.gastrodia.model.GradingRecord;
import jakarta.annotation.PostConstruct;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.util.List;

/**
 * 判定记录持久化（SQLite）。表结构在数据设计基础上建立。
 */
@Repository
public class RecordRepository {

    private final JdbcTemplate jdbc;

    public RecordRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    private static final RowMapper<GradingRecord> MAPPER = (rs, rowNum) -> {
        GradingRecord r = new GradingRecord();
        r.setId(rs.getString("id"));
        r.setBatchNo(rs.getString("batch_no"));
        r.setImage(rs.getString("image"));
        r.setMaskPath(rs.getString("mask_path"));
        r.setMaskOverlayPath(rs.getString("mask_overlay_path"));
        r.setDefects(rs.getString("defects"));
        r.setWeight(rs.getDouble("weight"));
        r.setLength(rs.getDouble("length"));
        r.setOrigin(rs.getString("origin"));
        r.setHarvestDate(rs.getString("harvest_date"));
        r.setCitedCodes(rs.getString("cited_codes"));
        r.setReferenceGrade(rs.getString("reference_grade"));
        r.setDefectRatio(rs.getDouble("defect_ratio"));
        r.setColorProfile(rs.getString("color_profile"));
        r.setConfidence(rs.getDouble("confidence"));
        r.setBasis(rs.getString("basis"));
        r.setDefectDescription(rs.getString("defect_description"));
        r.setSuggestion(rs.getString("suggestion"));
        r.setRawResponse(rs.getString("raw_response"));
        r.setFinalGrade(rs.getString("final_grade"));
        r.setReviewStatus(rs.getString("review_status"));
        r.setReviewReason(rs.getString("review_reason"));
        r.setQaLog(rs.getString("qa_log"));
        r.setItemsJson(rs.getString("items_json"));
        try { r.setWeightEstimated(rs.getBoolean("weight_estimated")); } catch (Exception ignored) {}
        try { r.setLengthEstimated(rs.getBoolean("length_estimated")); } catch (Exception ignored) {}
        r.setOverviewPath(rs.getString("overview_path"));
        try { r.setTuberCount(rs.getInt("tuber_count")); } catch (Exception ignored) {}
        r.setCreatedAt(rs.getString("created_at"));
        return r;
    };

    @PostConstruct
    public void initTable() {
        jdbc.execute("""
            CREATE TABLE IF NOT EXISTS grading_records (
                id TEXT PRIMARY KEY,
                batch_no TEXT,
                image TEXT,
                mask_path TEXT,
                mask_overlay_path TEXT,
                defects TEXT,
                weight REAL,
                length REAL,
                origin TEXT,
                harvest_date TEXT,
                cited_codes TEXT,
                reference_grade TEXT,
                defect_ratio REAL,
                color_profile TEXT,
                confidence REAL,
                basis TEXT,
                defect_description TEXT,
                suggestion TEXT,
                raw_response TEXT,
                final_grade TEXT,
                review_status TEXT,
                review_reason TEXT,
                qa_log TEXT,
                items_json TEXT,
                weight_estimated INTEGER DEFAULT 0,
                length_estimated INTEGER DEFAULT 0,
                overview_path TEXT,
                tuber_count INTEGER DEFAULT 1,
                created_at TEXT
            )
            """);
        // 兼容旧库：若存在旧的 top_image 列但无 image 列，则补列并迁移数据
        Boolean hasTopImage = jdbc.queryForObject(
                "SELECT COUNT(*) > 0 FROM pragma_table_info('grading_records') WHERE name='top_image'",
                Boolean.class);
        Boolean hasImage = jdbc.queryForObject(
                "SELECT COUNT(*) > 0 FROM pragma_table_info('grading_records') WHERE name='image'",
                Boolean.class);
        if (Boolean.TRUE.equals(hasTopImage) && Boolean.FALSE.equals(hasImage)) {
            jdbc.execute("ALTER TABLE grading_records ADD COLUMN image TEXT");
            jdbc.execute("UPDATE grading_records SET image = COALESCE(top_image, side_image)");
        }
        // 兼容旧库：补 defects 列
        Boolean hasDefects = jdbc.queryForObject(
                "SELECT COUNT(*) > 0 FROM pragma_table_info('grading_records') WHERE name='defects'",
                Boolean.class);
        if (Boolean.FALSE.equals(hasDefects)) {
            jdbc.execute("ALTER TABLE grading_records ADD COLUMN defects TEXT");
        }
        // 兼容旧库：补多天麻相关列
        String[] newCols = {
            "items_json TEXT", "weight_estimated INTEGER DEFAULT 0",
            "length_estimated INTEGER DEFAULT 0", "overview_path TEXT",
            "tuber_count INTEGER DEFAULT 1"
        };
        String[] colNames = {"items_json", "weight_estimated", "length_estimated", "overview_path", "tuber_count"};
        for (int i = 0; i < newCols.length; i++) {
            Boolean exists = jdbc.queryForObject(
                    "SELECT COUNT(*) > 0 FROM pragma_table_info('grading_records') WHERE name=?",
                    Boolean.class, colNames[i]);
            if (Boolean.FALSE.equals(exists)) {
                jdbc.execute("ALTER TABLE grading_records ADD COLUMN " + newCols[i]);
            }
        }
        jdbc.execute("CREATE INDEX IF NOT EXISTS idx_gr_created ON grading_records(created_at)");
        jdbc.execute("CREATE INDEX IF NOT EXISTS idx_gr_batch ON grading_records(batch_no)");
    }

    public void insert(GradingRecord r) {
        jdbc.update("""
            INSERT INTO grading_records
              (id,batch_no,image,mask_path,mask_overlay_path,defects,weight,length,
               origin,harvest_date,cited_codes,reference_grade,defect_ratio,color_profile,
               confidence,basis,defect_description,suggestion,raw_response,final_grade,
               review_status,review_reason,qa_log,items_json,weight_estimated,
               length_estimated,overview_path,tuber_count,created_at)
            VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)
            """,
                r.getId(), r.getBatchNo(), r.getImage(),
                r.getMaskPath(), r.getMaskOverlayPath(), r.getDefects(), r.getWeight(), r.getLength(),
                r.getOrigin(), r.getHarvestDate(), r.getCitedCodes(), r.getReferenceGrade(),
                r.getDefectRatio(), r.getColorProfile(), r.getConfidence(), r.getBasis(),
                r.getDefectDescription(), r.getSuggestion(), r.getRawResponse(), r.getFinalGrade(),
                r.getReviewStatus(), r.getReviewReason(), r.getQaLog(), r.getItemsJson(),
                r.isWeightEstimated() ? 1 : 0, r.isLengthEstimated() ? 1 : 0,
                r.getOverviewPath(), Math.max(1, r.getTuberCount()), r.getCreatedAt());
    }

    public void update(GradingRecord r) {
        jdbc.update("""
            UPDATE grading_records SET
                final_grade=?, review_status=?, review_reason=?, qa_log=?, items_json=?
            WHERE id=?
            """, r.getFinalGrade(), r.getReviewStatus(), r.getReviewReason(), r.getQaLog(),
                r.getItemsJson(), r.getId());
    }

    /** 标注编辑后更新：缺陷列表、瑕疵占比、叠加图、缺陷描述、判定依据 */
    public void updateDefects(GradingRecord r) {
        jdbc.update("""
            UPDATE grading_records SET
                defects=?, defect_ratio=?, mask_overlay_path=?, defect_description=?, basis=?,
                items_json=?
            WHERE id=?
            """, r.getDefects(), r.getDefectRatio(), r.getMaskOverlayPath(),
                r.getDefectDescription(), r.getBasis(), r.getItemsJson(), r.getId());
    }

    public GradingRecord findById(String id) {
        List<GradingRecord> list = jdbc.query("SELECT * FROM grading_records WHERE id=?", MAPPER, id);
        return list.isEmpty() ? null : list.get(0);
    }

    /** 按批次/日期/等级组合筛选；参数为空字符串或 null 表示不过滤 */
    public List<GradingRecord> query(String batchNo, String dateFrom, String dateTo, String grade) {
        StringBuilder sql = new StringBuilder("SELECT * FROM grading_records WHERE 1=1");
        List<Object> args = new java.util.ArrayList<>();
        if (notBlank(batchNo)) { sql.append(" AND batch_no LIKE ?"); args.add("%" + batchNo + "%"); }
        if (notBlank(dateFrom)) { sql.append(" AND substr(created_at,1,10) >= ?"); args.add(dateFrom); }
        if (notBlank(dateTo)) { sql.append(" AND substr(created_at,1,10) <= ?"); args.add(dateTo); }
        if (notBlank(grade)) { sql.append(" AND (final_grade=? OR reference_grade=?)"); args.add(grade); args.add(grade); }
        sql.append(" ORDER BY created_at DESC");
        return jdbc.query(sql.toString(), MAPPER, args.toArray());
    }

    public List<GradingRecord> findAll() {
        return jdbc.query("SELECT * FROM grading_records ORDER BY created_at DESC", MAPPER);
    }

    private static boolean notBlank(String s) {
        return s != null && !s.isBlank();
    }
}
