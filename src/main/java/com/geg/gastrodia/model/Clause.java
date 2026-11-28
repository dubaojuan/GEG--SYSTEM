package com.geg.gastrodia.model;

/**
 * 条文知识库条目：按「等级—判定要素—条文原文—来源」拆分，一条只说一件事。
 */
public class Clause {
    /** 稳定编号，如 G3-02 */
    private String code;
    /** 关联等级（一级/二级/三级），可为空表示通用条文 */
    private String grade;
    /** 判定要素，如 单重、长径、色泽、饱满度、瑕疵 */
    private String element;
    /** 条文原文 */
    private String text;
    /** 来源，如《中国药典》2020版 / 中药材商品规格等级 天麻 */
    private String source;
    /** 检索关键词（空格分隔） */
    private String keywords;

    public Clause() {
    }

    public Clause(String code, String grade, String element, String text, String source, String keywords) {
        this.code = code;
        this.grade = grade;
        this.element = element;
        this.text = text;
        this.source = source;
        this.keywords = keywords;
    }

    public String getCode() { return code; }
    public void setCode(String code) { this.code = code; }
    public String getGrade() { return grade; }
    public void setGrade(String grade) { this.grade = grade; }
    public String getElement() { return element; }
    public void setElement(String element) { this.element = element; }
    public String getText() { return text; }
    public void setText(String text) { this.text = text; }
    public String getSource() { return source; }
    public void setSource(String source) { this.source = source; }
    public String getKeywords() { return keywords; }
    public void setKeywords(String keywords) { this.keywords = keywords; }
}
