package example.newssearch;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(NewsSearchProperties.class)
class NewsSearchConfiguration {
    @Bean
    HealthIndicator newsIndexHealthIndicator(NewsOpenSearch openSearch, NewsSearchProperties properties) {
        return () -> {
            try {
                openSearch.checkIndex();
                boolean scanComplete = !properties.indexingEnabled() || openSearch.keywordScanCompleted();
                return (scanComplete ? Health.up() : Health.down())
                        .withDetail("keywordScanComplete", scanComplete).build();
            } catch (RestClientException e) {
                return Health.down().build();
            }
        };
    }

    static RestClient client(String url, int connectTimeoutMs, int readTimeoutMs) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(connectTimeoutMs);
        factory.setReadTimeout(readTimeoutMs);
        return RestClient.builder().baseUrl(url).requestFactory(factory).build();
    }
}
