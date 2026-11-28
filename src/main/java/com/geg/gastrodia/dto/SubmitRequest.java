package com.geg.gastrodia.dto;

/**
 * 判定提交表单（后端二次校验，前端也校验）。
 */
public class SubmitRequest {
    private String batchNo;
    private String weight;        // 字符串接收便于后端校验提示
    private String length;
    private String origin;
    private String harvestDate;
    /** 已上传图片的服务端文件名（由 /api/upload 返回） */
    private String image;

    public String getBatchNo() { return batchNo; }
    public void setBatchNo(String batchNo) { this.batchNo = batchNo; }
    public String getWeight() { return weight; }
    public void setWeight(String weight) { this.weight = weight; }
    public String getLength() { return length; }
    public void setLength(String length) { this.length = length; }
    public String getOrigin() { return origin; }
    public void setOrigin(String origin) { this.origin = origin; }
    public String getHarvestDate() { return harvestDate; }
    public void setHarvestDate(String harvestDate) { this.harvestDate = harvestDate; }
    public String getImage() { return image; }
    public void setImage(String image) { this.image = image; }
}
