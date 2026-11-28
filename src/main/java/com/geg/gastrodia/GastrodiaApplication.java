package com.geg.gastrodia;

import com.geg.gastrodia.config.AppProperties;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;

/**
 * 鲜天麻智能分级系统 —— 启动类
 *
 * <p>课程实训演示原型（Java Web 版）。视觉分割与多模态大模型在本演示中以
 * 可插拔的模拟实现提供，无需显卡与模型权重，开箱即跑。</p>
 */
@SpringBootApplication
@EnableConfigurationProperties(AppProperties.class)
public class GastrodiaApplication {

    public static void main(String[] args) {
        SpringApplication.run(GastrodiaApplication.class, args);
    }
}
