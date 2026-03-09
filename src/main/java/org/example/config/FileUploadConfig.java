package org.example.config;

import lombok.Getter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Configuration;

@Getter
@Configuration
@ConfigurationProperties(prefix = "file.upload") // 去配置文件yml中读取以file.upload开头的配置
// 设置文件上传的相关配置
public class FileUploadConfig {

    private String path;
    private String allowedExtensions;

    // Setter for path
    public void setPath(String path) {
        this.path = path;
    }

    // Setter for allowedExtensions
    public void setAllowedExtensions(String allowedExtensions) {
        this.allowedExtensions = allowedExtensions;
    }
}
