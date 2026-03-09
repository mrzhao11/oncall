package org.example.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

import java.time.Duration;

/**
 * DashScope API 配置（替换已弃用的 OkHttp3ClientHttpRequestFactory）
 */
@Configuration
public class DashScopeConfig {

    @Value("${spring.ai.dashscope.chat.options.timeout:180000}")
    private long timeout;

    /**
     * 配置 RestClient.Builder，设置超时时间
     * 使用 SimpleClientHttpRequestFactory 以避免使用已弃用的 OkHttp3ClientHttpRequestFactory。
     */
    @Bean
    public RestClient.Builder restClientBuilder() {
        // 将 timeout 限制到 int 范围
        int to = (int) Math.min(timeout, Integer.MAX_VALUE);

        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(to);
        factory.setReadTimeout(to);
        // 注意：SimpleClientHttpRequestFactory 无法单独设置 writeTimeout/callTimeout。
        // 若需要更丰富的超时控制或连接池，改用 HttpComponentsClientHttpRequestFactory + Apache HttpClient。

        return RestClient.builder()
                .requestFactory(factory);
    }
}
