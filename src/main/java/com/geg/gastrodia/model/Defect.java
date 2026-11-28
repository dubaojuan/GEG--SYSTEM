package com.geg.gastrodia.model;

/**
 * 缺陷标注：一个可编辑的缺陷点。
 * 坐标使用归一化 0~1，便于图片缩放/放大时标注位置保持一致。
 * source=AUTO 表示视觉流水线自动检测，MANUAL 表示人工新增；
 * active=false 表示被人工取消（误检），不再计入瑕疵占比与叠加图。
 */
public class Defect {
    private int id;                 // 缺陷编号（显示用 1、2、3…）
    private double cx;              // 中心 x（归一化 0~1）
    private double cy;              // 中心 y（归一化 0~1）
    private double rx;              // 横向半径（归一化，相对图宽）
    private double ry;              // 纵向半径（归一化，相对图高）
    private String source = "AUTO"; // AUTO / MANUAL
    private boolean active = true;  // 是否计入判定
    private String reason = "";     // 人工取消/新增的原因说明
    // 多天麻场景：全局缺陷编号与所属天麻编号（单天麻时为空，前端回退到 id/cx/cy）
    private Integer gid;            // 全局缺陷编号（总览图上的编号）
    private Double gx;              // 标注点 x（归一化，通常等于 cx）
    private Double gy;              // 标注点 y（归一化，通常等于 cy）
    private Integer tuber;          // 所属天麻序号（1..n）

    public Defect() {}

    public Defect(int id, double cx, double cy, double rx, double ry, String source) {
        this.id = id;
        this.cx = cx;
        this.cy = cy;
        this.rx = rx;
        this.ry = ry;
        this.source = source;
    }

    public int getId() { return id; }
    public void setId(int id) { this.id = id; }
    public double getCx() { return cx; }
    public void setCx(double cx) { this.cx = cx; }
    public double getCy() { return cy; }
    public void setCy(double cy) { this.cy = cy; }
    public double getRx() { return rx; }
    public void setRx(double rx) { this.rx = rx; }
    public double getRy() { return ry; }
    public void setRy(double ry) { this.ry = ry; }
    public String getSource() { return source; }
    public void setSource(String source) { this.source = source; }
    public boolean isActive() { return active; }
    public void setActive(boolean active) { this.active = active; }
    public String getReason() { return reason; }
    public void setReason(String reason) { this.reason = reason; }
    public Integer getGid() { return gid; }
    public void setGid(Integer gid) { this.gid = gid; }
    public Double getGx() { return gx; }
    public void setGx(Double gx) { this.gx = gx; }
    public Double getGy() { return gy; }
    public void setGy(Double gy) { this.gy = gy; }
    public Integer getTuber() { return tuber; }
    public void setTuber(Integer tuber) { this.tuber = tuber; }
}
