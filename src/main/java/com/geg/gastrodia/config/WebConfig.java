package com.geg.gastrodia.config;

import com.geg.gastrodia.util.ImageStorage;
import jakarta.annotation.PostConstruct;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * Web 配置：把 uploads 目录映射为静态资源，供前端查看原图与掩码叠加图。
 */
@Configuration
public class WebConfig implements WebMvcConfigurer {

    private final AppProperties props;

    public WebConfig(AppProperties props) {
        this.props = props;
    }

    @PostConstruct
    public void initDirs() {
        // 启动时确保上传目录、数据目录存在
        ImageStorage.ensureDirs(props.getUploadPath());
        try {
            java.nio.file.Files.createDirectories(java.nio.file.Path.of("./data").toAbsolutePath().normalize());
        } catch (Exception ignored) {
        }
    }

    @Override
    public void addResourceHandlers(ResourceHandlerRegistry registry) {
        String location = props.getUploadPath().toUri().toString();
        registry.addResourceHandler("/uploads/**")
                .addResourceLocations(location);
    }
}
