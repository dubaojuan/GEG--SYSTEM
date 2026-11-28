package com.geg.gastrodia.model;

/**
 * 品级枚举。按每公斤个数（个/kg）分五档，含病虫害者单列一类。
 * 特级 10~12、一级 13~18、二级 19~30、三级 31~40、四级 41~80；
 * 个/kg 越小个体越大、等级越高。
 */
public enum Grade {
    PREMIUM("特级"),
    ONE("一级"),
    TWO("二级"),
    THREE("三级"),
    FOUR("四级"),
    PEST("病虫害");

    private final String label;

    Grade(String label) {
        this.label = label;
    }

    public String getLabel() {
        return label;
    }

    /** 等级优劣，数值越大越好（病虫害单列且最差） */
    public int rank() {
        return switch (this) {
            case PREMIUM -> 6;
            case ONE -> 5;
            case TWO -> 4;
            case THREE -> 3;
            case FOUR -> 2;
            case PEST -> 1;
        };
    }

    /** 根据中文标签或编码解析，失败返回 null */
    public static Grade from(String text) {
        if (text == null) return null;
        String t = text.trim();
        for (Grade g : values()) {
            if (g.name().equalsIgnoreCase(t) || g.label.equals(t)
                    || g.label.equals(t + "级")) {
                return g;
            }
        }
        return null;
    }

    /** 合法取值集合（用于输出校验） */
    public static String[] validValues() {
        return new String[]{"特级", "一级", "二级", "三级", "四级", "病虫害"};
    }

    /**
     * 按单重判级（唯一判级入口）：个/kg = 1000 / 单重(g)，
     * 特级 10~12、一级 13~18、二级 19~30、三级 31~40、四级 41~80。
     */
    public static String labelByWeight(double weightG) {
        if (weightG >= 1000.0 / 12) return PREMIUM.label;
        if (weightG >= 1000.0 / 18) return ONE.label;
        if (weightG >= 1000.0 / 30) return TWO.label;
        if (weightG >= 1000.0 / 40) return THREE.label;
        return FOUR.label;
    }

    /** 每公斤个数，用于界面展示 */
    public static double perKg(double weightG) {
        if (weightG <= 0) return 0;
        return Math.round(1000.0 / weightG * 10) / 10.0;
    }
}
